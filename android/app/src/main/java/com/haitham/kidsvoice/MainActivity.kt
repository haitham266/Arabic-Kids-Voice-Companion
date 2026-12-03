package com.haitham.kidsvoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Kid screen: the character and one big talk button. Nothing technical.
 * Everything technical (models, voice tuning, transcript, diagnostics, errors) is in the parent area:
 * long-press the small top corner for 2 seconds, then answer a simple sum.
 */
class MainActivity : Activity(), EngineListener {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var models: Models
    private var engine: VoiceEngine? = null
    private var busyLoading = false
    private var lastCrash: String? = null
    private var curPitch = 1f
    private var curGain = 1f
    private lateinit var gainTv: TextView
    private var curSpeed = 1f

    // kid layer
    private lateinit var avatar: AvatarView
    private lateinit var kidMsg: TextView
    private lateinit var kidBar: ProgressBar
    private lateinit var talkBtn: Button
    // parent layer
    private lateinit var parentLayer: ScrollView
    private lateinit var status: TextView
    private lateinit var modelInfo: TextView
    private lateinit var transcript: TextView
    private lateinit var diag: TextView
    private lateinit var voiceBtn: Button
    private lateinit var pitchTv: TextView
    private lateinit var speedTv: TextView
    private lateinit var pitchBar: SeekBar
    private lateinit var speedBar: SeekBar

    private fun tv(size: Float, bold: Boolean = false) = TextView(this).apply {
        textSize = size; textDirection = View.TEXT_DIRECTION_RTL
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun prefs() = getSharedPreferences("voice", Context.MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        models = Models(this)
        CrashMark.init(this)
        lastCrash = CrashMark.read()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            CrashMark.mark("kotlin crash: " + e.javaClass.simpleName + ": " + (e.message ?: ""))
            CrashMark.append(android.util.Log.getStackTraceString(e))
            prevHandler?.uncaughtException(t, e)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        curGain = prefs().getFloat("gain", 1f); curPitch = prefs().getFloat("pitch", 1.2f); curSpeed = prefs().getFloat("speed", 1f) // friendly default: slightly raised pitch, chosen by us so kids never see a slider
        val dp = resources.displayMetrics.density

        // ---------------- kid layer
        val kid = FrameLayout(this)
        avatar = AvatarView(this).apply { levelSource = { engine?.currentLevel() ?: 0f } }
        kid.addView(avatar, FrameLayout.LayoutParams(-1, -1))
        kidMsg = tv(22f, true).apply { gravity = Gravity.CENTER; setTextColor(Color.rgb(90, 60, 110)); text = "" }
        kid.addView(kidMsg, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (56 * dp).toInt(); marginStart = (24 * dp).toInt(); marginEnd = (24 * dp).toInt() })
        kidBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        kid.addView(kidBar, FrameLayout.LayoutParams(-1, (14 * dp).toInt(), Gravity.TOP).apply { topMargin = (112 * dp).toInt(); marginStart = (40 * dp).toInt(); marginEnd = (40 * dp).toInt() })
        talkBtn = Button(this).apply {
            textSize = 22f; setTextColor(Color.WHITE); setOnClickListener { toggle() }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(255, 105, 150)) }
        }
        kid.addView(talkBtn, FrameLayout.LayoutParams((150 * dp).toInt(), (150 * dp).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (40 * dp).toInt() })
        // hidden parent corner
        val corner = View(this).apply { setOnLongClickListener { gate(); true } }
        kid.addView(corner, FrameLayout.LayoutParams((90 * dp).toInt(), (90 * dp).toInt(), Gravity.TOP or Gravity.START))

        // ---------------- parent layer
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        root.addView(Button(this).apply { text = "رجوع لشاشة الطفلة"; setOnClickListener { parentLayer.visibility = View.GONE } })
        root.addView(tv(20f, true).apply { text = "منطقة الأهل / المهندس" })
        status = tv(16f, true).apply { text = "متوقفة" }; root.addView(status)
        modelInfo = tv(14f).apply { setPadding(0, 12, 0, 8) }; root.addView(modelInfo)
        root.addView(Button(this).apply { text = "تحميل النماذج (مرة واحدة، حوالي 1 جيجا، على الواي فاي)"; setOnClickListener { download(false) } })
        root.addView(Button(this).apply { text = "بديل للمقارنة: Qwen3 1.7B"; textSize = 12f; setOnClickListener { download(true) } })
        voiceBtn = Button(this).apply { text = "جرّب الصوت رقم ${prefs().getInt("sid", 0)}"; setOnClickListener { nextVoice() } }; root.addView(voiceBtn)
        pitchTv = tv(14f); speedTv = tv(14f)
        fun seek(init: Int, max: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
            this.max = max; progress = init
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        pitchBar = seek(((curPitch - 0.8f) * 100).toInt(), 80) { applyVoice(0.8f + it / 100f, null) }
        speedBar = seek(((curSpeed - 0.8f) * 100).toInt(), 50) { applyVoice(null, 0.8f + it / 100f) }
        root.addView(tv(14f, true).apply { text = "ضبط الصوت (الأصوات الأصلية بالغة، هذا رفع نبرة وليس صوت طفلة حقيقية)" })
        root.addView(pitchTv); root.addView(pitchBar); root.addView(speedTv); root.addView(speedBar)
        gainTv = tv(14f)
        val gainBar = seek(((curGain - 0.5f) * 100).toInt(), 350) { curGain = 0.5f + it / 100f; applyVoice(null, null) }
        root.addView(gainTv); root.addView(gainBar)
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("عادي" to 1.0f, "لطيف" to 1.15f, "طفولي خفيف" to 1.3f, "طفولي أعلى" to 1.45f).forEach { (n, p) ->
            presets.addView(Button(this).apply { text = n; textSize = 12f; setOnClickListener { pitchBar.progress = ((p - 0.8f) * 100).toInt(); applyVoice(p, null); testVoice() } },
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(presets)
        applyVoice(curPitch, curSpeed)
        transcript = tv(15f).apply { setPadding(0, 16, 0, 16) }; root.addView(transcript)
        lastCrash?.let { transcript.text = "للأهل فقط: آخر تشغيل انتهى فجأة عند الخطوة:\n$it\n(أرسل لقطة لهذه الشاشة مع أي بلاغ)" }
        root.addView(tv(15f, true).apply { text = "شاشة التشخيص (قياسات حقيقية من جهازك)" })
        diag = tv(13f).apply { typeface = Typeface.MONOSPACE; textDirection = View.TEXT_DIRECTION_LTR }; root.addView(diag)
        parentLayer = ScrollView(this).apply { addView(root); setBackgroundColor(Color.WHITE); visibility = View.GONE }

        setContentView(FrameLayout(this).apply { addView(kid); addView(parentLayer) })
        refreshModelInfo()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        updateKidUi(ChatState.Idle)
        autoPrepare()
    }

    // ---------------- parent gate
    private fun gate() {
        val a = Random.nextInt(3, 9); val b = Random.nextInt(3, 9)
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        AlertDialog.Builder(this).setTitle("للأهل فقط: كم ناتج $a + $b ؟").setView(input)
            .setPositiveButton("فتح") { _, _ -> if (input.text.toString().trim() == (a + b).toString()) parentLayer.visibility = View.VISIBLE }
            .setNegativeButton("إلغاء", null).show()
    }

    // ---------------- first-run preparation (kid-friendly, no technical text)
    private fun unmetered(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Models are downloaded automatically only on Wi-Fi (unmetered), so no surprise mobile-data cost. */
    private fun autoPrepare() {
        if (models.missing().isEmpty()) return
        if (unmetered()) download(false)
        else kidMsg.text = "لولو تحتاج واي فاي أول مرة عشان تتجهز.\nقولي لماما أو بابا يشغلون الواي فاي."
    }

    private fun refreshModelInfo() {
        val miss = models.missing()
        modelInfo.text = if (miss.isEmpty()) "النماذج جاهزة (${models.llmFile()?.name}). المجلد: ${models.root}"
        else "الناقص: ${miss.joinToString()}\nالمجلد: ${models.root}\n(يتحمل تلقائياً على الواي فاي؛ أو انسخ الملفات يدوياً.)"
    }

    private val sizeMb = mapOf("VAD" to (0L to 1L), "ASR" to (1L to 119L), "TTS" to (120L to 129L), "LLM" to (249L to 806L))

    private fun download(alt: Boolean) {
        if (busyLoading) return
        busyLoading = true
        kidBar.visibility = View.VISIBLE; kidBar.progress = 0
        kidMsg.text = "لولو تتجهز... انتظري شوي"
        ui.launch {
            try {
                models.download(alt) { p ->
                    runOnUiThread {
                        modelInfo.text = "جاري التحميل: $p"
                        val m = Regex("^(\\w+)[^:]*: (\\d+) / (\\d+|\\?) MB").find(p)
                        if (m != null) {
                            val (off, size) = sizeMb[m.groupValues[1]] ?: (0L to 1L)
                            kidBar.progress = ((off + m.groupValues[2].toLong().coerceAtMost(size)) * 100 / 1055).toInt().coerceIn(0, 99)
                        }
                    }
                }
                kidMsg.text = "لولو جاهزة! اضغطي على الزر وكلميني"
                kidBar.visibility = View.GONE
            } catch (e: Throwable) {
                kidMsg.text = "لولو ما قدرت تتجهز الحين.\nقولي لماما أو بابا يجربون مرة ثانية."
                modelInfo.text = "فشل التحميل: ${e.message}\nاضغط زر التحميل مرة ثانية، يكمل من حيث وقف."
                kidBar.visibility = View.GONE
            }
            busyLoading = false; refreshModelInfo()
        }
    }

    private fun ensureEngine(): VoiceEngine = engine ?: VoiceEngine(applicationContext, models, CoroutineScope(SupervisorJob() + Dispatchers.Default), this).also {
        engine = it; it.pitch = curPitch; it.gain = curGain; it.speechSpeed = curSpeed; it.speakerId = prefs().getInt("sid", 0)
    }

    private fun toggle() {
        CrashMark.mark("tap: talk button")
        val e = engine
        if (e != null && e.state != ChatState.Idle && e.state != ChatState.Error) { e.stopSession(); updateKidUi(ChatState.Idle); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            kidMsg.text = "لحظة، نسأل بابا أو ماما إذن المايك..."
            status.text = "ننتظر إذن المايكروفون"
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        if (busyLoading) { kidMsg.text = "لولو لسه تتجهز... انتظري شوي"; return }
        if (models.missing().isNotEmpty()) { autoPrepare(); return }
        busyLoading = true; kidMsg.text = "لولو تصحصح..."
        ui.launch {
            try { val eng = ensureEngine(); eng.load(); kidMsg.text = ""; eng.startSession() }
            catch (t: Throwable) {
                kidMsg.text = "لولو تعبانة شوي. جرّبي مرة ثانية، أو قولي لماما أو بابا."
                status.text = "خطأ: ${t.message}"; android.util.Log.e("KidsVoice", "start", t)
            }
            busyLoading = false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 1) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            kidMsg.text = "يلا! اضغطي الزر مرة ثانية وكلميني"
            status.text = "تم منح إذن المايكروفون"
            toggle()
        } else {
            kidMsg.text = "لولو ما تقدر تسمعك بدون إذن المايك. قولي لماما أو بابا يساعدونها."
            status.text = "إذن المايكروفون مرفوض. فعّليه من: إعدادات الجهاز > التطبيقات > لولو > الأذونات > المايكروفون، ثم ارجعي للتطبيق."
        }
    }

    private fun applyVoice(p: Float?, s: Float?) {
        if (p != null) curPitch = p
        if (s != null) curSpeed = s
        pitchTv.text = "النبرة: x${"%.2f".format(curPitch)}"; speedTv.text = "السرعة: x${"%.2f".format(curSpeed)}"
        gainTv.text = "علو الصوت (فوق التلقائي): x${"%.2f".format(curGain)}"
        engine?.pitch = curPitch; engine?.speechSpeed = curSpeed; engine?.gain = curGain
        prefs().edit().putFloat("gain", curGain).putFloat("pitch", curPitch).putFloat("speed", curSpeed).apply()
    }

    private fun testVoice() {
        if (busyLoading) return
        busyLoading = true
        ui.launch {
            try { val eng = ensureEngine(); eng.load(); eng.sayTest("مرحبا يا حبيبتي! أنا لولو. يلا نلعب لعبة حلوة!") }
            catch (t: Throwable) { status.text = "خطأ: ${t.message}" }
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
                prefs().edit().putInt("sid", eng.speakerId).apply()
                voiceBtn.text = "جرّب الصوت رقم ${eng.speakerId}"
                eng.sayTest("مرحبا يا حبيبتي! أنا لولو. كيف كان يومك في المدرسة؟")
            } catch (t: Throwable) { status.text = "خطأ: ${t.message}" }
            busyLoading = false
        }
    }

    override fun onStop() { super.onStop(); engine?.stopSession(); CrashMark.clear() } // mic never stays on in the background; clean exit clears the crash marker
    override fun onDestroy() { super.onDestroy(); engine?.release(); ui.cancel() }

    private fun updateKidUi(s: ChatState) {
        val on = s != ChatState.Idle && s != ChatState.Error
        talkBtn.text = if (on) "وقّف" else "كلميني"
        (talkBtn.background as GradientDrawable).setColor(if (on) Color.rgb(120, 120, 140) else Color.rgb(255, 105, 150))
        if (busyLoading) return
        kidMsg.text = when (s) {
            ChatState.Listening -> "أنا أسمعك..."
            ChatState.Processing, ChatState.Thinking -> "أفكر..."
            ChatState.Speaking -> ""
            else -> if (models.missing().isEmpty() && !on) "اضغطي على الزر وكلميني" else kidMsg.text
        }
    }

    // ---- EngineListener (background threads)
    override fun onState(s: ChatState) = runOnUiThread {
        avatar.state = s
        status.text = when (s) { ChatState.Idle -> "متوقفة"; ChatState.Listening -> "Listening"; ChatState.Processing -> "Processing"
            ChatState.Thinking -> "Thinking"; ChatState.Speaking -> "Speaking"; ChatState.Interrupted -> "Interrupted"; ChatState.Error -> "Error" }
        updateKidUi(s)
    }
    override fun onUserText(t: String) = runOnUiThread { transcript.append("\nهي: $t\nلولو: ") }
    override fun onAssistantDelta(t: String, newTurn: Boolean) = runOnUiThread { transcript.append(t) }
    override fun onLog(line: String) {}
    override fun onMetrics(m: Metrics) = runOnUiThread {
        diag.text = buildString {
            appendLine("model load total : ${m.loadMs} ms")
            appendLine("ASR              : ${m.asrMs} ms for ${m.asrAudioMs} ms of speech")
            appendLine("LLM first token  : ${m.llmFirstTokenMs} ms")
            appendLine("LLM speed        : ${"%.1f".format(m.llmTokensPerSec)} tok/s (${m.llmTokens} tokens)")
            appendLine("TTS first audio  : ${m.ttsFirstChunkMs} ms")
            appendLine("end-to-first-aud : ${m.endToFirstAudioMs} ms (after speech ended)")
            appendLine("interrupt stop   : ${m.interruptStopMs} ms")
            appendLine("RAM (PSS)        : ${m.ramPssMb} MB")
            appendLine("battery          : ${m.batteryPct}% ${m.batteryTempC} C, thermal=${m.thermal}")
            appendLine("CPU/GPU load     : not measured (no reliable API)")
        }
    }
}
