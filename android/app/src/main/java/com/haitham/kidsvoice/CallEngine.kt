package com.haitham.kidsvoice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.sqrt

enum class ChatState { Idle, Connecting, Listening, Thinking, Speaking }

/**
 * One continuous voice call with an Azure OpenAI realtime deployment (GA protocol, WebSocket).
 * The server detects when the child starts and stops talking, so there is no talk button.
 * The connection is reopened by itself after a drop or when the service ends a long session.
 * Public methods must be called on the main thread; callbacks arrive on the main thread.
 */
class CallEngine(
    private val context: Context,
    private val settings: Settings,
    private val onState: (ChatState) -> Unit,
    private val onReply: (String) -> Unit,
    private val onFailure: (String) -> Unit,
) : VoiceSession {
    private companion object { const val RATE = 24000; const val MAX_RETRIES = 8 }

    private class Chunk(val generation: Int, val item: String, val pcm: ShortArray)

    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile override var active = false; private set
    @Volatile var state = ChatState.Idle; private set
    @Volatile private var socket: WebSocket? = null
    @Volatile private var configured = false
    /** Bumped on every interruption so that audio still queued from the old reply is dropped. */
    @Volatile private var generation = 0
    private var retries = 0
    @Volatile override var lastSpeechAt = 0L; private set

    private val queue = LinkedBlockingQueue<Chunk>()
    private var micThread: Thread? = null
    private var playThread: Thread? = null
    private var track: AudioTrack? = null
    private val trackLock = Any()
    // guarded by trackLock
    private var framesWritten = 0L
    private var item = ""
    private var itemStart = 0L
    private val levels = ArrayDeque<Pair<Long, Float>>()

    override fun start() {
        if (active) return
        active = true; retries = 0; lastSpeechAt = System.currentTimeMillis()
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
        val outputs = audio.availableCommunicationDevices
        val headset = outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        if (!headset) outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { audio.setCommunicationDevice(it) }
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = !audio.isWiredHeadsetOn && !audio.isBluetoothScoOn
        }
        track = buildTrack()
        playThread = thread(name = "lulu-play") { playLoop() }
        micThread = thread(name = "lulu-mic") { micLoop() }
        connect()
    }

    override fun stop() {
        if (!active) return
        active = false; configured = false; generation++
        main.removeCallbacksAndMessages(null)
        socket?.close(1000, null); socket = null
        micThread?.join(1000); playThread?.join(1000)
        queue.clear()
        synchronized(trackLock) { track?.release(); track = null; levels.clear() }
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
        setState(ChatState.Idle)
    }

    /** Loudness (0..1) of what is being heard right now, for the character's mouth. */
    override fun currentLevel(): Float = synchronized(trackLock) {
        val head = head()
        while (levels.isNotEmpty() && levels.first().first <= head) levels.removeFirst()
        levels.firstOrNull()?.second ?: 0f
    }

    private fun head(): Long = track?.playbackHeadPosition?.toLong()?.and(0xFFFFFFFFL) ?: 0L

    private fun setState(s: ChatState) {
        if (state == s) return
        state = s; onState(s)
    }

    // ---------------- connection
    private fun connect() {
        if (!active) return
        val host = settings.host() ?: return fail("العنوان غير صحيح")
        setState(ChatState.Connecting)
        configured = false
        val request = runCatching {
            Request.Builder()
                .url("wss://$host/openai/v1/realtime?model=" + java.net.URLEncoder.encode(settings.deployment, "UTF-8"))
                .header("api-key", settings.apiKey)
                .build()
        }.getOrElse { return fail("المفتاح أو العنوان فيه رموز غير صحيحة") }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { main.post { if (active && webSocket === socket) handle(webSocket, text) } }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); main.post { dropped(webSocket, "انتهت الجلسة ($code)") } }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                main.post {
                    if (webSocket !== socket || !active) return@post
                    if (code == 401 || code == 403 || code == 404) fail("رفض Azure الاتصال ($code). راجع العنوان والمفتاح واسم النشر.")
                    else dropped(webSocket, t.message ?: "انقطع الاتصال")
                }
            }
        })
    }

    private fun dropped(ws: WebSocket, why: String) {
        if (!active || ws !== socket) return
        socket = null; configured = false
        interruptPlayback(null)
        if (++retries > MAX_RETRIES) return fail(why)
        setState(ChatState.Connecting)
        main.postDelayed({ connect() }, minOf(15000L, 500L shl (retries - 1)))
    }

    private fun fail(why: String) { stop(); onFailure(why) }

    private fun sessionUpdate(): JSONObject {
        val format = JSONObject().put("type", "audio/pcm").put("rate", RATE)
        val vad = JSONObject().put("type", "server_vad").put("threshold", 0.6).put("prefix_padding_ms", 300)
            .put("silence_duration_ms", 800) // children pause in the middle of a sentence
            .put("create_response", true).put("interrupt_response", true)
        return JSONObject().put("type", "session.update").put("session", JSONObject()
            .put("type", "realtime")
            .put("instructions", Persona.instructions(settings.childName))
            .put("output_modalities", JSONArray().put("audio"))
            .put("audio", JSONObject()
                .put("input", JSONObject().put("format", format).put("turn_detection", vad))
                .put("output", JSONObject().put("format", format).put("voice", settings.voice))))
    }

    private fun handle(ws: WebSocket, text: String) {
        val e = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (e.optString("type")) {
            "session.created" -> ws.send(sessionUpdate().toString())
            "session.updated" -> if (!configured) {
                configured = true; retries = 0
                setState(ChatState.Listening)
                ws.send(JSONObject().put("type", "response.create").toString()) // she says hello first
            }
            "input_audio_buffer.speech_started" -> {
                lastSpeechAt = System.currentTimeMillis()
                interruptPlayback(ws)
                setState(ChatState.Listening)
            }
            "input_audio_buffer.speech_stopped" -> setState(ChatState.Thinking)
            "response.output_audio.delta", "response.audio.delta" -> {
                val bytes = Base64.decode(e.optString("delta"), Base64.DEFAULT)
                val pcm = ShortArray(bytes.size / 2)
                java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
                queue.put(Chunk(generation, e.optString("item_id"), pcm))
            }
            "response.output_audio_transcript.done", "response.audio_transcript.done" -> onReply(e.optString("transcript"))
            "response.done" -> if (state == ChatState.Thinking) setState(ChatState.Listening)
            "error" -> {
                val err = e.optJSONObject("error")
                val message = err?.optString("message").orEmpty()
                if (!configured) fail("خطأ من Azure: $message")
                else android.util.Log.w("Lulu", "server error: ${err?.optString("code")}")
            }
        }
    }

    /** The child started talking: stop the reply and tell the server how much of it was actually heard. */
    private fun interruptPlayback(ws: WebSocket?) {
        generation++
        queue.clear()
        synchronized(trackLock) {
            val t = track ?: return
            val head = head()
            if (ws != null && item.isNotEmpty() && head < framesWritten) {
                val heardMs = (head - itemStart).coerceAtLeast(0) * 1000 / RATE
                ws.send(JSONObject().put("type", "conversation.item.truncate").put("item_id", item)
                    .put("content_index", 0).put("audio_end_ms", heardMs).toString())
            }
            t.pause(); t.flush()
            framesWritten = 0; itemStart = 0; item = ""; levels.clear()
        }
    }

    // ---------------- audio
    private fun buildTrack(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION) // lets the phone's echo canceller hear it
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, RATE / 2))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
            .also { t -> if (Build.VERSION.SDK_INT >= 31) runCatching { t.setStartThresholdInFrames(RATE / 20) }; runCatching { t.playbackParams = PlaybackParams().setSpeed(1f).setPitch(settings.pitch.coerceIn(0.8f, 1.6f)) } }
    }

    private fun playLoop() {
        val slice = RATE / 50
        while (active) {
            val c = queue.poll(50, TimeUnit.MILLISECONDS)
            if (c == null) {
                val finished = synchronized(trackLock) { head() >= framesWritten }
                if (finished) main.post { if (active && state == ChatState.Speaking && queue.isEmpty()) setState(ChatState.Listening) }
                continue
            }
            var off = 0
            while (active && off < c.pcm.size && c.generation == generation) {
                val n = minOf(slice, c.pcm.size - off)
                var written = 0
                synchronized(trackLock) {
                    val t = track ?: return@synchronized
                    if (c.generation != generation) return@synchronized
                    if (c.item != item) { item = c.item; itemStart = framesWritten }
                    t.play()
                    written = t.write(c.pcm, off, n, AudioTrack.WRITE_NON_BLOCKING).coerceAtLeast(0)
                    if (written > 0) {
                        var sum = 0.0
                        for (i in off until off + written) { val v = c.pcm[i] / 32768.0; sum += v * v }
                        framesWritten += written
                        levels.addLast(framesWritten to (sqrt(sum / written).toFloat() * 4f).coerceIn(0f, 1f))
                    }
                }
                off += written
                if (written > 0) main.post { if (active && c.generation == generation) setState(ChatState.Speaking) }
                if (written < n) Thread.sleep(10)
            }
        }
    }

    @SuppressLint("MissingPermission") // MainActivity asks for the microphone before starting a call
    private fun micLoop() {
        val samples = RATE / 10
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, samples * 8))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); main.post { if (active) fail("المايك ما اشتغل") }; return }
        val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true } else null
        val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true } else null
        val buf = ByteArray(samples * 2)
        try {
            rec.startRecording()
            while (active) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { Thread.sleep(20); continue }
                val ws = socket
                if (ws == null || !configured || ws.queueSize() > 1_000_000) continue // drop rather than lag behind
                ws.send(JSONObject().put("type", "input_audio_buffer.append").put("audio", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)).toString())
            }
        } finally {
            runCatching { rec.stop() }; aec?.release(); ns?.release(); rec.release()
        }
    }
}
