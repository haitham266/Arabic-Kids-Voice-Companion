package com.haitham.kidsvoice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Phase 1 screen: engineering prototype. Start/stop, state indicator, transcript, diagnostics.
 * The final character UI comes in phase 4.
 */
class MainActivity : Activity(), EngineListener {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var models: Models
    private var engine: VoiceEngine? = null

    private lateinit var status: TextView
    private lateinit var mic: TextView
    private lateinit var modelInfo: TextView
    private lateinit var transcript: TextView
    private lateinit var diag: TextView
    private lateinit var startBtn: Button
    private lateinit var voiceBtn: Button
    private var busyLoading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        models = Models(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun tv(size: Float, bold: Boolean = false) = TextView(this).apply { textSize = size; textDirection = View.TEXT_DIRECTION_RTL; if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
        root.addView(tv(22f, true).apply { text = "لولو (نموذج المرحلة الأولى)" })
        status = tv(20f, true).apply { text = "متوقفة"; setPadding(0, 16, 0, 8) }; root.addView(status)
        mic = tv(15f).apply { text = "الميكروفون: مغلق"; setTextColor(Color.GRAY) }; root.addView(mic)
        startBtn = Button(this).apply { text = "ابدأ المحادثة"; setOnClickListener { toggle() } }; root.addView(startBtn)
        voiceBtn = Button(this).apply { text = "جرّب الصوت رقم 0"; setOnClickListener { nextVoice() } }; root.addView(voiceBtn)
        modelInfo = tv(14f).apply { setPadding(0, 16, 0, 8) }; root.addView(modelInfo)
        root.addView(Button(this).apply { text = "تحميل النماذج مرة واحدة (Gemma 3 1B، حوالي 1.1 جيجا)"; setOnClickListener { download(false) } })
        root.addView(Button(this).apply { text = "بديل للمقارنة: Qwen3 1.7B (حوالي 1.1 جيجا)"; setOnClickListener { download(true) } })
        transcript = tv(16f).apply { setPadding(0, 16, 0, 16) }; root.addView(transcript)
        root.addView(tv(15f, true).apply { text = "شاشة التشخيص (قياسات حقيقية من جهازك)" })
        diag = tv(13f).apply { typeface = android.graphics.Typeface.MONOSPACE; textDirection = View.TEXT_DIRECTION_LTR }; root.addView(diag)
        setContentView(ScrollView(this).apply { addView(root) })
        refreshModelInfo()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    private fun refreshModelInfo() {
        val miss = models.missing()
        modelInfo.text = if (miss.isEmpty()) "النماذج جاهزة (${models.llmFile()?.name}). مجلدها: ${models.root}"
        else "نواقص: ${miss.joinToString()}\nالمجلد: ${models.root}\n(تقدر تنسخ الملفات يدوياً، أو تحمّلها مرة واحدة بالزر. بعدها التطبيق يشتغل بدون إنترنت.)"
    }

    private fun download(smart: Boolean) {
        if (busyLoading) return
        busyLoading = true
        ui.launch {
            try { models.download(smart) { p -> runOnUiThread { modelInfo.text = p } } }
            catch (e: Throwable) { modelInfo.text = "فشل التحميل: ${e.message}" }
            busyLoading = false; refreshModelInfo()
        }
    }

    private fun ensureEngine(): VoiceEngine = engine ?: VoiceEngine(applicationContext, models, CoroutineScope(SupervisorJob() + Dispatchers.Default), this).also { engine = it }

    private fun toggle() {
        val e = engine
        if (e != null && e.state != ChatState.Idle && e.state != ChatState.Error) { e.stopSession(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        if (busyLoading) return
        busyLoading = true; status.text = "أحمّل النماذج..."
        ui.launch {
            try {
                val eng = ensureEngine()
                eng.load()
                eng.startSession()
            } catch (t: Throwable) { status.text = "خطأ: ${t.message}"; android.util.Log.e("KidsVoice", "start", t) }
            busyLoading = false
        }
    }

    private fun nextVoice() {
        if (busyLoading) return
        busyLoading = true
        ui.launch {
            try {
                val eng = ensureEngine(); eng.load()
                eng.speakerId = (eng.speakerId + 1) % 5
                voiceBtn.text = "جرّب الصوت رقم ${eng.speakerId}"
                eng.sayTest("مرحبا يا حبيبتي! أنا لولو. كيف كان يومك في المدرسة؟")
            } catch (t: Throwable) { status.text = "خطأ: ${t.message}" }
            busyLoading = false
        }
    }

    override fun onStop() { super.onStop(); engine?.stopSession() } // mic never stays on in the background

    override fun onDestroy() { super.onDestroy(); engine?.release(); ui.cancel() }

    // ---- EngineListener (called from background threads)
    override fun onState(s: ChatState) = runOnUiThread {
        val (label, color) = when (s) {
            ChatState.Idle -> "متوقفة" to Color.GRAY
            ChatState.Listening -> "أسمعك..." to Color.rgb(0, 140, 60)
            ChatState.Processing -> "أفهم كلامك..." to Color.rgb(200, 120, 0)
            ChatState.Thinking -> "أفكر..." to Color.rgb(200, 120, 0)
            ChatState.Speaking -> "أتكلم..." to Color.rgb(30, 90, 200)
            ChatState.Interrupted -> "تمت المقاطعة" to Color.rgb(160, 0, 160)
            ChatState.Error -> "خطأ" to Color.RED
        }
        status.text = label; status.setTextColor(color)
        val on = s != ChatState.Idle && s != ChatState.Error
        mic.text = if (on) "● الميكروفون يعمل" else "الميكروفون: مغلق"; mic.setTextColor(if (on) Color.RED else Color.GRAY)
        startBtn.text = if (on) "أوقف المحادثة" else "ابدأ المحادثة"
    }
    override fun onUserText(t: String) = runOnUiThread { transcript.append("\nأنتِ: $t\nلولو: ") }
    override fun onAssistantDelta(t: String, newTurn: Boolean) = runOnUiThread { transcript.append(t) }
    override fun onLog(line: String) = runOnUiThread { diag.append("")  }
    override fun onMetrics(m: Metrics) = runOnUiThread {
        diag.text = buildString {
            appendLine("model load total : ${m.loadMs} ms")
            appendLine("ASR              : ${m.asrMs} ms for ${m.asrAudioMs} ms of speech")
            appendLine("LLM first token  : ${m.llmFirstTokenMs} ms")
            appendLine("LLM speed        : ${"%.1f".format(m.llmTokensPerSec)} tok/s (${m.llmTokens} tokens)")
            appendLine("TTS first audio  : ${m.ttsFirstChunkMs} ms")
            appendLine("end-to-first-aud : ${m.endToFirstAudioMs} ms (after you stopped talking)")
            appendLine("interrupt stop   : ${m.interruptStopMs} ms")
            appendLine("RAM (PSS)        : ${m.ramPssMb} MB")
            appendLine("battery          : ${m.batteryPct}% ${m.batteryTempC} C, thermal=${m.thermal}")
            appendLine("CPU/GPU load     : not measured (no reliable API)")
        }
    }
}
