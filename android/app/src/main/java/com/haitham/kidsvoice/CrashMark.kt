package com.haitham.kidsvoice

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Breadcrumb trail of the last thing the engine did. Written synchronously so it
 * survives a native (C++) crash, which no Kotlin try/catch can see. Cleared on a
 * clean exit. If a marker survives to the next launch, the previous run ended
 * unexpectedly at that stage, and the parent area shows it.
 */
object CrashMark {
    private var file: File? = null

    fun init(ctx: Context) {
        file = File(ctx.noBackupFilesDir, "crashmark.txt")
    }

    @Synchronized
    fun mark(stage: String) {
        val f = file ?: return
        try {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            f.writeText("$ts  $stage")
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun append(extra: String) {
        val f = file ?: return
        try { f.appendText("\n" + extra) } catch (_: Throwable) { }
    }

    fun read(): String? = try { file?.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() } } catch (_: Throwable) { null }

    fun clear() { try { file?.delete() } catch (_: Throwable) { } }
}
