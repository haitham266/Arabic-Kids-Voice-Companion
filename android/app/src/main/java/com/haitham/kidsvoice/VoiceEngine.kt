package com.haitham.kidsvoice

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import kotlin.math.max

enum class ChatState { Idle, Listening, Processing, Thinking, Speaking, Interrupted, Error }

data class Metrics(
    val asrMs: Long = 0, val asrAudioMs: Long = 0,
    val llmFirstTokenMs: Long = 0, val llmTokensPerSec: Float = 0f, val llmTokens: Int = 0,
    val ttsFirstChunkMs: Long = 0,
    val endToFirstAudioMs: Long = 0,
    val interruptStopMs: Long = 0,
    val ramPssMb: Int = 0, val batteryTempC: Float = 0f, val batteryPct: Int = 0, val thermal: String = "?",
    val loadMs: Long = 0,
)

interface EngineListener {
    fun onState(s: ChatState)
    fun onUserText(t: String)
    fun onAssistantDelta(t: String, newTurn: Boolean)
    fun onMetrics(m: Metrics)
    fun onLog(line: String)
}

/**
 * Conversation engine: mic -> (platform AEC/NS) -> Silero VAD -> Moonshine Arabic ASR -> Qwen3 (llama.cpp)
 * -> sentence splitter -> Supertonic TTS -> AudioTrack. Everything is local.
 * Barge-in: if speech is detected while the character is talking/thinking, playback stops and generation is cancelled.
 */
class VoiceEngine(
    private val ctx: Context,
    private val models: Models,
    private val scope: CoroutineScope,
    private val listener: EngineListener,
) {
    @Volatile var state = ChatState.Idle; private set
    @Volatile var speakerId = 0
    @Volatile var speechSpeed = 1.0f
    /** Parent-set loudness multiplier on top of the automatic level (1.0 = normal). */
    @Volatile var gain = 1.0f
    /** Playback pitch (1.0 = unchanged). Raised pitch makes the adult preset voice sound smaller; it is not a real child voice. */
    @Volatile var pitch = 1.0f
    var metrics = Metrics(); private set

    private var vad: Vad? = null
    private var asr: OfflineRecognizer? = null
    private var tts: OfflineTts? = null
    private var llm: InferenceEngine? = null
    private var track: AudioTrack? = null
    private var rec: AudioRecord? = null
    private var micThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var turnJob: Job? = null
    @Volatile private var bargeInSeen = false
    private var loaded = false
    private val levelFrames = ArrayList<Float>()
    private var levelBase = -1L
    private var levelFrameSize = 960

    /** Loudness (0..1) of the audio that is playing right now, used by the avatar mouth. */
    fun currentLevel(): Float {
        val tr = track ?: return 0f
        synchronized(levelFrames) {
            if (levelBase < 0 || levelFrames.isEmpty()) return 0f
            val head = tr.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val idx = ((head - levelBase) / levelFrameSize).toInt()
            return if (idx in 0 until levelFrames.size) levelFrames[idx] else 0f
        }
    }
    private fun recordLevels(chunk: FloatArray, tr: AudioTrack) {
        synchronized(levelFrames) {
            if (levelFrames.isEmpty()) levelBase = tr.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            levelFrameSize = max(1, tr.sampleRate / 50)
            var i = 0
            while (i < chunk.size) {
                val e = minOf(chunk.size, i + levelFrameSize); var sum = 0.0
                for (k in i until e) sum += chunk[k] * chunk[k]
                levelFrames.add(kotlin.math.sqrt(sum / (e - i)).toFloat().times(4f).coerceIn(0f, 1f)); i = e
            }
        }
    }

    private fun setState(s: ChatState) { state = s; listener.onState(s) }
    private fun log(s: String) { Log.i(TAG, s); listener.onLog(s) }

    /** Loads all models. Takes a while the first time; safe to call twice. */
    suspend fun load() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        CrashMark.mark("engine: loading models")
        val t0 = SystemClock.elapsedRealtime()
        val miss = models.missing()
        require(miss.isEmpty()) { "نواقص: " + miss.joinToString() }

        var t = SystemClock.elapsedRealtime()
        CrashMark.mark("engine: loading VAD")
        vad = Vad(config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = models.vad.path, threshold = 0.5f, minSilenceDuration = 0.7f,
                minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 20f),
            sampleRate = 16000, numThreads = 1))
        log("VAD loaded ${SystemClock.elapsedRealtime() - t} ms")

        t = SystemClock.elapsedRealtime()
        CrashMark.mark("engine: loading ASR")
        val ad = models.asrDir.path
        asr = OfflineRecognizer(config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    encoder = "$ad/encoder_model.ort", mergedDecoder = "$ad/decoder_model_merged.ort"),
                tokens = "$ad/tokens.txt", numThreads = 2)))
        log("ASR loaded ${SystemClock.elapsedRealtime() - t} ms")

        t = SystemClock.elapsedRealtime()
        CrashMark.mark("engine: loading TTS")
        val td = models.ttsDir.path
        tts = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(
            supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = "$td/duration_predictor.int8.onnx", textEncoder = "$td/text_encoder.int8.onnx",
                vectorEstimator = "$td/vector_estimator.int8.onnx", vocoder = "$td/vocoder.int8.onnx",
                ttsJson = "$td/tts.json", unicodeIndexer = "$td/unicode_indexer.bin", voiceStyle = "$td/voice.bin"),
            numThreads = 3)))
        log("TTS loaded ${SystemClock.elapsedRealtime() - t} ms, voices=${tts!!.numSpeakers()}, sr=${tts!!.sampleRate()}")

        t = SystemClock.elapsedRealtime()
        CrashMark.mark("engine: loading LLM")
        val eng = AiChat.getInferenceEngine(ctx)
        withTimeout(20_000) { eng.state.first { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.ModelReady } }
        if (eng.state.value is InferenceEngine.State.Initialized) {
            val path = models.llmFile()!!.path
            // The native loader can block forever on a bad file and cannot be cancelled, so it runs
            // in its own coroutine and we stop WAITING for it after 150 s (then the user sees a friendly error).
            val job = kotlinx.coroutines.CompletableDeferred<Unit>()
            Thread {
                try { kotlinx.coroutines.runBlocking { eng.loadModel(path); CrashMark.mark("engine: LLM system prompt"); eng.setSystemPrompt(Persona.SYSTEM_PROMPT) }; job.complete(Unit) }
                catch (e: Throwable) { job.completeExceptionally(e) }
            }.also { it.isDaemon = true; it.name = "llm-load" }.start()
            try { withTimeout(150_000) { job.await() } }
            catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                CrashMark.mark("engine: LLM load TIMEOUT 150s")
                throw IllegalStateException("LLM load timeout (file may be corrupt: delete the models folder and download again)")
            }
        }
        CrashMark.mark("engine: all models loaded")
        llm = eng
        log("LLM (${models.llmFile()!!.name}) loaded + system prompt ${SystemClock.elapsedRealtime() - t} ms")

        track = buildTrack(tts!!.sampleRate())
        loaded = true
        metrics = metrics.copy(loadMs = SystemClock.elapsedRealtime() - t0)
        listener.onMetrics(metrics)
    }

    private fun buildTrack(sr: Int): AudioTrack {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(max(min, sr / 2 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    /** Test the voice without the rest of the pipeline. */
    suspend fun sayTest(text: String) = withContext(Dispatchers.Default) {
        CrashMark.mark("test voice button")
        if (!loaded) return@withContext
        setState(ChatState.Speaking)
        try { speak(text, SystemClock.elapsedRealtime()) } finally { if (state == ChatState.Speaking) setState(ChatState.Idle) }
    }

    fun startSession() {
        check(loaded) { "models not loaded" }
        if (running) return
        running = true
        vad!!.reset()
        setState(ChatState.Listening)
        micThread = thread(name = "mic-loop", priority = Thread.MAX_PRIORITY) { micLoop() }
    }

    /** Stops the microphone completely. */
    fun stopSession() {
        running = false
        turnJob?.cancel()
        micThread?.join(1500)
        micThread = null
        stopPlayback()
        if (loaded) setState(ChatState.Idle)
    }

    fun release() {
        stopSession()
        scope.cancel()
        runCatching { llm?.cleanUp() }
        asr?.release(); tts?.release(); vad?.release()
        track?.release()
    }

    // ---------------------------------------------------------------- microphone loop
    private fun micLoop() {
        val sr = 16000
        val min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, sr * 2))
        rec = r
        val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId)?.also { it.enabled = true } else null
        val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.also { it.enabled = true } else null
        log("mic: AEC=${aec != null} NS=${ns != null} (platform effects, quality depends on the phone)")
        r.startRecording()
        val s16 = ShortArray(512); val f = FloatArray(512)
        var speechRun = 0
        var lastMetrics = 0L
        try {
            while (running) {
                var got = 0
                while (got < 512 && running) { val n = r.read(s16, got, 512 - got); if (n <= 0) break; got += n }
                if (got < 512) continue
                for (i in 0 until 512) f[i] = s16[i] / 32768f
                val v = vad!!
                v.acceptWaveform(f)
                val st = state
                val busy = st == ChatState.Speaking || st == ChatState.Thinking || st == ChatState.Processing
                if (busy && v.isSpeechDetected()) speechRun++ else speechRun = 0
                if (busy && speechRun >= BARGE_IN_CHUNKS) { speechRun = 0; interrupt() }
                while (!v.empty()) {
                    val seg = v.front().samples; v.pop()
                    val cur = state
                    if (cur == ChatState.Speaking && !bargeInSeen) continue // likely our own voice, ignore
                    bargeInSeen = false
                    if (seg.size < 16000 * 0.3) continue
                    startTurn(seg)
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastMetrics > 2000) { lastMetrics = now; refreshSystemMetrics() }
            }
        } finally {
            runCatching { r.stop() }; aec?.release(); ns?.release(); r.release(); rec = null
        }
    }

    private fun interrupt() {
        val t = SystemClock.elapsedRealtime()
        bargeInSeen = true
        setState(ChatState.Interrupted)
        turnJob?.cancel()
        stopPlayback()
        metrics = metrics.copy(interruptStopMs = SystemClock.elapsedRealtime() - t)
        listener.onMetrics(metrics)
        setState(ChatState.Listening)
    }

    private var sentPeakIn = 0f
    private var sentPeakOut = 0f
    private var autoGain = 0f

    /** Raises quiet speech toward ~85% of full scale (max x8), then soft-limits so it never hard-clips. Edits [c] in place. */
    private fun applyGain(c: FloatArray) {
        var pk = 0f
        for (x in c) { val a = kotlin.math.abs(x); if (a > pk) pk = a }
        if (pk > sentPeakIn) sentPeakIn = pk
        if (sentPeakIn > 0.0005f) {
            val target = (0.85f / sentPeakIn).coerceIn(1f, 8f)
            autoGain = if (autoGain == 0f) target else minOf(autoGain, target)
        } else if (autoGain == 0f) autoGain = 1f
        val g = autoGain * gain
        var po = 0f
        for (i in c.indices) {
            val y = c[i] * g; val a = kotlin.math.abs(y)
            val o = if (a <= 0.8f) y else Math.signum(y) * (0.8f + 0.2f * kotlin.math.tanh((a - 0.8f) / 0.2f).toFloat())
            c[i] = o; val ao = kotlin.math.abs(o); if (ao > po) po = ao
        }
        if (po > sentPeakOut) sentPeakOut = po
    }

    private fun stopPlayback() {
        track?.let { runCatching { it.pause(); it.flush() } }
        synchronized(levelFrames) { levelFrames.clear(); levelBase = -1 }
    }

    // ---------------------------------------------------------------- one conversation turn
    private fun startTurn(samples: FloatArray) {
        turnJob?.cancel()
        turnJob = scope.launch(Dispatchers.Default) {
            try {
                // hard cap: a wedged native call must never leave the kid stuck on "thinking" forever
                withTimeoutOrNull(120_000) { runTurn(samples) } ?: run {
                    CrashMark.mark("turn: timeout after 120 s, recovering")
                    setState(ChatState.Listening)
                }
            }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { log("ERROR: ${e.message}"); CrashMark.mark("turn: kotlin error " + e.javaClass.simpleName); setState(ChatState.Error) ; setState(ChatState.Listening) }
        }
    }

    private suspend fun runTurn(samples: FloatArray) {
        val t0 = SystemClock.elapsedRealtime()
        setState(ChatState.Processing)
        CrashMark.mark("turn: ASR start")
        val rec = asr!!
        val text: String
        val ta = SystemClock.elapsedRealtime()
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            rec.decode(stream)
            text = rec.getResult(stream).text.trim()
        } finally { stream.release() }
        metrics = metrics.copy(asrMs = SystemClock.elapsedRealtime() - ta, asrAudioMs = samples.size * 1000L / 16000)
        listener.onMetrics(metrics)
        CrashMark.mark("turn: ASR done, " + text.length + " chars")
        if (text.length < 2) { setState(ChatState.Listening); return }
        listener.onUserText(text)

        setState(ChatState.Thinking)
        CrashMark.mark("turn: LLM start")
        val eng = llm!!
        withTimeout(5000) { eng.state.first { it is InferenceEngine.State.ModelReady } }

        val queue = Channel<String>(Channel.UNLIMITED)
        var firstAudio = -1L
        coroutineScope {
            val speaker = launch(Dispatchers.Default) {
                for (s in queue) {
                    val clean = cleanForSpeech(s)
                    if (clean.length < 2) continue
                    val fa = speak(clean, t0)
                    if (firstAudio < 0 && fa > 0) firstAudio = fa
                }
            }
            val filter = ThinkFilter()
            val split = SentenceSplitter { queue.trySend(it) }
            val tl = SystemClock.elapsedRealtime()
            var first = -1L; var tokens = 0; var lastTok = tl
            var newTurn = true
            try {
                eng.sendUserPrompt(if (models.llmFile()?.name?.contains("Qwen3") == true) text + Persona.NO_THINK else text, 160).collect { tok ->
                    tokens++
                    val now = SystemClock.elapsedRealtime()
                    if (first < 0) { first = now - tl; CrashMark.mark("turn: LLM first token") }
                    lastTok = now
                    val visible = filter.push(tok)
                    if (visible.isNotEmpty()) { listener.onAssistantDelta(visible, newTurn); newTurn = false; split.push(visible) }
                }
                split.flush()
                CrashMark.mark("turn: LLM done, " + tokens + " tokens")
            } finally {
                queue.close()
                val dur = max(1L, lastTok - (tl + max(first, 0))) / 1000f
                metrics = metrics.copy(llmFirstTokenMs = max(first, 0), llmTokens = tokens,
                    llmTokensPerSec = if (tokens > 1) (tokens - 1) / dur else 0f)
                listener.onMetrics(metrics)
            }
            speaker.join()
        }
        CrashMark.mark("turn: finished")
        synchronized(levelFrames) { levelFrames.clear(); levelBase = -1 }
        if (coroutineContext.isActive && !bargeInSeen) setState(ChatState.Listening)
    }

    /** Synthesizes and plays one sentence. Returns elapsed ms since [turnStart] of the first audio, or -1. */
    private suspend fun speak(text: String, turnStart: Long): Long {
        val t = tts!!; val tr = track!!
        CrashMark.mark("tts: synth start, " + text.length + " chars")
        val gen = GenerationConfig(sid = speakerId.coerceIn(0, max(0, t.numSpeakers() - 1)), speed = speechSpeed,
            numSteps = 5, extra = mapOf("lang" to "ar"))
        val ts = SystemClock.elapsedRealtime()
        var firstAt = -1L
        val job = coroutineContext
        sentPeakIn = 0f; sentPeakOut = 0f; autoGain = 0f
        runCatching { tr.setVolume(1f) }
        tr.play()
        runCatching { tr.playbackParams = android.media.PlaybackParams().setSpeed(1f).setPitch(pitch.coerceIn(0.5f, 2.0f)) }
        try {
            // IMPORTANT: an explicit object, never a lambda. sherpa-onnx's JNI looks up the
            // callback by the exact specialized signature "invoke([F)Ljava/lang/Integer;", which
            // Kotlin generates only for an explicit override - a plain lambda has just the erased
            // bridge method, the native lookup fails, and the process aborts (SIGABRT, uncatchable).
            val cb = object : (FloatArray) -> Int {
                override fun invoke(chunk: FloatArray): Int {
                    if (!job.isActive) return 0
                    if (firstAt < 0) {
                        firstAt = SystemClock.elapsedRealtime()
                        CrashMark.mark("tts: first audio chunk")
                        metrics = metrics.copy(ttsFirstChunkMs = firstAt - ts, endToFirstAudioMs = firstAt - turnStart)
                        listener.onMetrics(metrics)
                        if (state != ChatState.Interrupted) setState(ChatState.Speaking)
                    }
                    applyGain(chunk)
                    recordLevels(chunk, tr)
                    var off = 0
                    while (off < chunk.size) {
                        if (!job.isActive) return 0
                        val n = minOf(2048, chunk.size - off)
                        val w = tr.write(chunk, off, n, AudioTrack.WRITE_BLOCKING)
                        if (w < 0) return 0
                        off += w
                    }
                    return 1
                }
            }
            t.generateWithConfigAndCallback(text, gen, cb)
            // let the buffered tail finish unless cancelled
            val tailMs = 300L
            val end = SystemClock.elapsedRealtime() + tailMs
            while (job.isActive && SystemClock.elapsedRealtime() < end) kotlinx.coroutines.delay(20)
        } finally {
            if (!job.isActive) stopPlayback()
        }
        CrashMark.mark("tts: sentence done")
        log("audio: usage=MEDIA route=" + (track?.routedDevice?.type ?: -1) + " peak in=" + "%.3f".format(sentPeakIn) + " out=" + "%.3f".format(sentPeakOut) + " autoGain=" + "%.1f".format(autoGain) + " userGain=" + "%.2f".format(gain))
        return if (firstAt > 0) firstAt - turnStart else -1
    }

    private fun refreshSystemMetrics() {
        val mi = Debug.MemoryInfo(); Debug.getMemoryInfo(mi)
        val b: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val lvl = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val th = if (Build.VERSION.SDK_INT >= 29) when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "none"; PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"; PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            else -> "critical" } else "?"
        metrics = metrics.copy(ramPssMb = mi.totalPss / 1024, batteryTempC = temp, batteryPct = lvl, thermal = th)
        listener.onMetrics(metrics)
    }

    companion object {
        private const val TAG = "KidsVoice"
        /** 20 x 32 ms = 640 ms of continuous speech while the character talks = the child is interrupting. */
        const val BARGE_IN_CHUNKS = 20
        private val STRIP = Regex("[\\*#_`~•\\u2600-\\u27BF\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\[\\]<>|]")
        fun cleanForSpeech(s: String) = s.replace(STRIP, " ").replace(Regex("\\s+"), " ").trim()
    }
}

/** Drops Qwen3's <think>...</think> block if the model still emits one. */
class ThinkFilter {
    private var mode = 0 // 0 undecided, 1 inside think, 2 pass-through
    private val buf = StringBuilder()
    fun push(t: String): String = when (mode) {
        2 -> t
        0 -> {
            buf.append(t)
            val s = buf.toString().trimStart()
            when {
                "<think>".startsWith(s) -> ""
                s.startsWith("<think>") -> { mode = 1; buf.setLength(0); buf.append(s.removePrefix("<think>")); drain() }
                else -> { mode = 2; buf.setLength(0); s }
            }
        }
        else -> { buf.append(t); drain() }
    }
    private fun drain(): String {
        val i = buf.indexOf("</think>")
        return if (i >= 0) { mode = 2; val r = buf.substring(i + 8).trimStart(); buf.setLength(0); r } else ""
    }
}

/** Cuts the token stream into speakable pieces so speech can start before the reply is finished. */
class SentenceSplitter(private val emit: (String) -> Unit) {
    private val sb = StringBuilder()
    fun push(t: String) {
        for (ch in t) {
            sb.append(ch)
            val len = sb.toString().trim().length
            val hard = ch == '.' || ch == '!' || ch == '?' || ch == '؟' || ch == '\n' || ch == '!'
            val soft = ch == '،' || ch == ',' || ch == ':' || ch == '؛'
            if ((hard && len >= 4) || (soft && len >= 28)) flush()
        }
    }
    fun flush() { val s = sb.toString().trim(); sb.setLength(0); if (s.isNotEmpty()) emit(s) }
}
