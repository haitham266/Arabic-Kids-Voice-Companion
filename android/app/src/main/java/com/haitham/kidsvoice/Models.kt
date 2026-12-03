package com.haitham.kidsvoice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where the model files live and how to get them once.
 * After the files exist, the app never touches the network (see docs/MODELS.md for sources and licenses).
 * The files can also be copied by hand into [root] (adb push / file manager), no download needed.
 */
class Models(context: Context) {
    val root: File = File(context.getExternalFilesDir(null), "models").also { it.mkdirs() }

    val vad = File(root, "silero_vad.onnx")
    val asrDir = File(root, ASR_DIR)
    val ttsDir = File(root, TTS_DIR)
    val llmSmart = File(root, LLM_SMART)
    val llmLite = File(root, LLM_LITE)

    /** The biggest LLM that is present. */
    fun llmFile(): File? = listOf(llmSmart, llmLite).firstOrNull { it.isFile && it.length() > 100_000_000 }

    fun missing(): List<String> = buildList {
        if (!vad.isFile) add("VAD (Silero)")
        if (!File(asrDir, "encoder_model.ort").isFile) add("ASR (Moonshine Arabic)")
        if (!File(ttsDir, "voice.bin").isFile) add("TTS (Supertonic-3)")
        if (llmFile() == null) add("LLM (Qwen3 GGUF)")
    }

    suspend fun download(includeSmartLlm: Boolean, onProgress: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (!vad.isFile) fetch(VAD_URL, vad, "VAD", onProgress)
        if (!File(asrDir, "encoder_model.ort").isFile) fetchAndUnpack(ASR_URL, "ASR", onProgress)
        if (!File(ttsDir, "voice.bin").isFile) fetchAndUnpack(TTS_URL, "TTS", onProgress)
        if (llmFile() == null) {
            if (includeSmartLlm) fetch(LLM_SMART_URL, llmSmart, "LLM 1.7B", onProgress)
            else fetch(LLM_LITE_URL, llmLite, "LLM 0.6B", onProgress)
        }
        onProgress("done")
    }

    private fun fetchAndUnpack(url: String, label: String, onProgress: (String) -> Unit) {
        val archive = File(root, "$label.tar.bz2")
        fetch(url, archive, label, onProgress)
        onProgress("$label: unpacking")
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 1 shl 16))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val out = File(root, e.name)
                require(out.canonicalPath.startsWith(root.canonicalPath)) { "bad path in archive" }
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                }
            }
        }
        archive.delete()
    }

    private fun fetch(url: String, dest: File, label: String, onProgress: (String) -> Unit) {
        val part = File(dest.path + ".part")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
        check(c.responseCode == 200) { "$label: HTTP ${c.responseCode}" }
        val total = c.contentLengthLong
        var done = 0L; var lastReport = 0L
        c.inputStream.use { ins ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (done - lastReport > 2_000_000) {
                        lastReport = done
                        onProgress("$label: ${done / 1_000_000} / ${if (total > 0) total / 1_000_000 else "?"} MB")
                    }
                }
            }
        }
        check(part.renameTo(dest)) { "$label: rename failed" }
    }

    companion object {
        const val ASR_DIR = "sherpa-onnx-moonshine-base-ar-quantized-2026-02-27"
        const val TTS_DIR = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
        const val LLM_SMART = "Qwen3-1.7B-Q4_K_M.gguf"
        const val LLM_LITE = "Qwen3-0.6B-Q4_K_M.gguf"
        private const val GH = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
        const val VAD_URL = "$GH/asr-models/silero_vad.onnx"
        const val ASR_URL = "$GH/asr-models/$ASR_DIR.tar.bz2"
        const val TTS_URL = "$GH/tts-models/$TTS_DIR.tar.bz2"
        const val LLM_SMART_URL = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/$LLM_SMART"
        const val LLM_LITE_URL = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/$LLM_LITE"
    }
}
