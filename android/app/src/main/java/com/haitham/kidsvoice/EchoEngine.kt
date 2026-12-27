package com.haitham.kidsvoice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The free game: listens, waits for the child to finish, then says the same words back in a funny higher voice.
 * No internet, no account. The audio stays in memory only and is never saved or sent.
 */
class EchoEngine(
    private val onState: (ChatState) -> Unit,
    private val onFailure: (String) -> Unit,
) : VoiceSession {
    private companion object {
        const val RATE = 16000
        const val FRAME = RATE / 50          // 20 ms
        const val START_FRAMES = 5           // 100 ms of sound starts a sentence
        const val END_FRAMES = 40            // 800 ms of quiet ends it
        const val MAX_FRAMES = 50 * 10       // 10 s
        const val PITCH = 1.5f
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile override var active = false; private set
    @Volatile override var lastSpeechAt = 0L; private set
    @Volatile private var level = 0f
    private var worker: Thread? = null

    override fun start() {
        if (active) return
        active = true; lastSpeechAt = System.currentTimeMillis()
        onState(ChatState.Listening)
        worker = thread(name = "lulu-echo") { run() }
    }

    override fun stop() {
        if (!active) return
        active = false; level = 0f
        worker?.join(1000); worker = null
        main.removeCallbacksAndMessages(null)
        onState(ChatState.Idle)
    }

    override fun currentLevel() = level

    private fun report(s: ChatState) { main.post { if (active) onState(s) } }
    private fun failed(why: String) { main.post { if (active) { stop(); onFailure(why) } } }

    private fun rms(a: ShortArray, from: Int, n: Int): Float {
        var sum = 0.0
        for (i in from until from + n) { val v = a[i] / 32768.0; sum += v * v }
        return sqrt(sum / n).toFloat()
    }

    @SuppressLint("MissingPermission") // MainActivity asks for the microphone before starting
    private fun run() {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); failed("المايك ما اشتغل"); return }
        val frame = ShortArray(FRAME)
        val before = ArrayDeque<ShortArray>() // keeps the first syllable
        val sentence = ArrayList<ShortArray>()
        var noise = 0.01f
        var loud = 0; var quiet = 0; var speaking = false
        try {
            rec.startRecording()
            while (active) {
                if (rec.read(frame, 0, FRAME) < FRAME) { Thread.sleep(10); continue }
                val v = rms(frame, 0, FRAME)
                val isLoud = v > maxOf(0.02f, noise * 3f)
                if (!speaking) {
                    if (!isLoud) noise = noise * 0.95f + v * 0.05f
                    before.addLast(frame.copyOf()); if (before.size > 15) before.removeFirst()
                    loud = if (isLoud) loud + 1 else 0
                    if (loud >= START_FRAMES) { speaking = true; quiet = 0; sentence.addAll(before); before.clear() }
                    continue
                }
                sentence.add(frame.copyOf())
                quiet = if (isLoud) 0 else quiet + 1
                if (quiet < END_FRAMES && sentence.size < MAX_FRAMES) continue
                lastSpeechAt = System.currentTimeMillis()
                rec.stop() // she must not hear herself
                report(ChatState.Speaking)
                play(sentence.subList(0, maxOf(1, sentence.size - maxOf(0, quiet - 10))))
                sentence.clear(); speaking = false; loud = 0
                if (!active) break
                rec.startRecording()
                report(ChatState.Listening)
            }
        } catch (e: Exception) {
            failed("الصوت توقف: ${e.message}")
        } finally {
            runCatching { rec.stop() }; rec.release()
        }
    }

    private fun play(frames: List<ShortArray>) {
        val pcm = ShortArray(frames.size * FRAME)
        frames.forEachIndexed { i, f -> f.copyInto(pcm, i * FRAME) }
        var peak = 1
        for (s in pcm) peak = maxOf(peak, abs(s.toInt()))
        val gain = (26000f / peak).coerceIn(1f, 8f)
        for (i in pcm.indices) pcm[i] = (pcm[i] * gain).toInt().coerceIn(-32768, 32767).toShort()

        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        // this constructor exists since Android 5
        val track = AudioTrack(attributes, format, pcm.size * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE)
        try {
            track.write(pcm, 0, pcm.size)
            if (Build.VERSION.SDK_INT >= 23) track.playbackParams = PlaybackParams().setSpeed(1.1f).setPitch(PITCH)
            else track.playbackRate = (RATE * 1.4f).toInt() // older phones: faster and higher together
            track.play()
            val deadline = System.currentTimeMillis() + pcm.size * 1000L / RATE + 1000 // playback is never slower than this
            while (active && System.currentTimeMillis() < deadline) {
                val head = track.playbackHeadPosition
                if (head >= pcm.size) break
                level = (rms(pcm, head.coerceIn(0, pcm.size - FRAME), FRAME) * 4f).coerceIn(0f, 1f)
                Thread.sleep(20)
            }
        } finally {
            level = 0f
            track.release()
        }
    }
}
