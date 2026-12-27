package com.haitham.kidsvoice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar
import kotlin.random.Random

/**
 * Child screen: the character and one call button. The call stays open and needs no other presses.
 * Parent area: long-press the top corner, then answer a sum.
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var call: CallEngine
    private lateinit var echo: EchoEngine
    /** The free repeat game unless the parent chose the smart call. */
    private val engine: VoiceSession get() = if (settings.smart) call else echo
    private lateinit var avatar: AvatarView
    private lateinit var message: TextView
    private lateinit var callButton: Button
    private lateinit var page: FrameLayout
    private var parentLayer: View? = null
    private var replies = ""
    private var lastError = ""

    private val pink = Color.rgb(194, 38, 96)
    private val ink = Color.rgb(46, 24, 80)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        val dp = resources.displayMetrics.density
        call = CallEngine(applicationContext, settings, ::showState,
            onReply = { replies = (replies + "\nلولو: " + it).takeLast(3000) },
            onFailure = { lastError = it; message.text = "لولو ما قدرت تتصل. قولي لماما أو بابا." })
        echo = EchoEngine(::showState, onFailure = { lastError = it; message.text = "لولو ما قدرت تسمعك. قولي لماما أو بابا." })

        avatar = AvatarView(this).apply { levelSource = { engine.currentLevel() } }
        message = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER; setTextColor(ink); setTypeface(typeface, Typeface.BOLD); textDirection = View.TEXT_DIRECTION_RTL }
        callButton = Button(this).apply {
            textSize = 24f; setTextColor(Color.WHITE); isAllCaps = false
            background = GradientDrawable().apply { cornerRadius = 40 * dp; setColor(pink) }
            setOnClickListener { if (engine.active) engine.stop() else begin() }
        }
        val corner = View(this).apply { setOnLongClickListener { gate(); true }; contentDescription = "للأهل" }
        val lock = TextView(this).apply { text = "🔒"; textSize = 22f; gravity = Gravity.CENTER }

        page = FrameLayout(this)
        page.addView(avatar, FrameLayout.LayoutParams(-1, -1))
        page.addView(message, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (90 * dp).toInt(); marginStart = (24 * dp).toInt(); marginEnd = (24 * dp).toInt() })
        page.addView(callButton, FrameLayout.LayoutParams(-1, (80 * dp).toInt(), Gravity.BOTTOM).apply { setMargins((32 * dp).toInt(), 0, (32 * dp).toInt(), (48 * dp).toInt()) })
        page.addView(lock, FrameLayout.LayoutParams((64 * dp).toInt(), (64 * dp).toInt(), Gravity.TOP or Gravity.LEFT).apply { topMargin = (24 * dp).toInt() })
        page.addView(corner, FrameLayout.LayoutParams((90 * dp).toInt(), (90 * dp).toInt(), Gravity.TOP or Gravity.LEFT))
        setContentView(page)
        showCharacter()
        showState(ChatState.Idle)
    }

    private fun showCharacter() {
        avatar.character = settings.character
        avatar.photo = if (settings.photoFile.exists())
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(settings.photoFile)) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 900))
                } else BitmapFactory.decodeFile(settings.photoFile.path, BitmapFactory.Options().apply { inSampleSize = 4 })
            }.getOrNull()
        else null
    }

    private fun showState(s: ChatState) {
        avatar.state = s
        callButton.text = when {
            s != ChatState.Idle -> "خلاص"
            settings.smart -> "اتصلي بلولو"
            else -> "كلمي لولو"
        }
        (callButton.background as GradientDrawable).setColor(if (s == ChatState.Idle) pink else Color.rgb(201, 42, 62))
        message.text = when (s) {
            ChatState.Idle -> "لولو تستناك"
            ChatState.Connecting -> "لولو تتصل..."
            ChatState.Listening -> "أنا أسمعك"
            ChatState.Thinking -> "أفكر..."
            ChatState.Speaking -> ""
        }
        if (s == ChatState.Idle) { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); main.removeCallbacks(tick) }
    }

    private fun allowedNow(): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (settings.bedtimeHour < 24 && (hour >= settings.bedtimeHour || hour < 6)) { message.text = "لولو نايمة الآن. نتكلم بكرة"; return false }
        if (settings.dailyMinutes > 0 && settings.usedSeconds >= settings.dailyMinutes * 60) { message.text = "خلص وقت اليوم. نتكلم بكرة"; return false }
        return true
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!engine.active) return
            settings.usedSeconds = settings.usedSeconds + 1
            val quiet = System.currentTimeMillis() - maxOf(engine.lastSpeechAt, 0L)
            if (!allowedNow()) { val why = message.text; engine.stop(); message.text = why; return }
            if (settings.smart && quiet > 5 * 60_000) { engine.stop(); message.text = "لولو ترتاح. كلميها متى تشتي"; return }
            main.postDelayed(this, 1000)
        }
    }

    private fun begin() {
        if (settings.smart && !settings.ready()) { message.text = "لولو لسه ما تجهزت. قولي لماما أو بابا."; return }
        if (!allowedNow()) return
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine.start()
        main.postDelayed(tick, 1000)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 1) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else message.text = "لولو ما تقدر تسمعك بدون إذن المايك"
    }

    // ---------------- parent area
    private fun gate() {
        val a = Random.nextInt(12, 30); val b = Random.nextInt(3, 9)
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        AlertDialog.Builder(this).setTitle("للأهل فقط: كم ناتج $a × $b ؟").setView(input)
            .setPositiveButton("فتح") { _, _ -> if (input.text.toString().trim() == (a * b).toString()) openSettings() }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun label(t: String) = TextView(this).apply { text = t; textSize = 15f; setTextColor(ink); setPadding(0, 28, 0, 4); textDirection = View.TEXT_DIRECTION_RTL }

    private fun openSettings() {
        engine.stop()
        callButton.visibility = View.GONE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 64, 40, 64); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun field(title: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
            root.addView(label(title))
            return EditText(this).apply { inputType = type; setText(value); textDirection = View.TEXT_DIRECTION_LTR }.also { root.addView(it) }
        }
        fun choice(title: String, names: List<String>, selected: Int): RadioGroup {
            root.addView(label(title))
            val g = RadioGroup(this)
            names.forEachIndexed { i, n -> g.addView(RadioButton(this).apply { text = n; id = 1000 + i }) }
            g.check(1000 + selected.coerceIn(0, names.size - 1)); root.addView(g); return g
        }

        val mode = choice("الوضع", listOf("تكرار الصوت (مجاني، بدون إنترنت)", "مكالمة ذكية (Azure، مدفوعة)"), if (settings.smart) 1 else 0)
        if (Build.VERSION.SDK_INT < 23) mode.getChildAt(1).visibility = View.GONE
        val characters = choice("الشخصية", listOf("لولو", "الكرتونية", "صورة من جوالك"), settings.character)
        root.addView(Button(this).apply {
            text = "اختيار الصورة"
            setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 2) }
        })
        root.addView(Button(this).apply { text = "حذف الصورة"; setOnClickListener { settings.photoFile.delete(); showCharacter() } })

        val name = field("اسم الطفلة", settings.childName)
        val voices = listOf("shimmer", "coral", "sage", "marin", "alloy")
        val voice = choice("الصوت", voices, voices.indexOf(settings.voice))
        val pitches = listOf(1.0f, 1.15f, 1.2f, 1.3f)
        val pitch = choice("النبرة (رفع نبرة صوت بالغ، ليس صوت طفلة حقيقي)", listOf("عادية", "لطيفة", "طفولية", "طفولية أعلى"),
            pitches.indexOfFirst { it >= settings.pitch - 0.01f })

        val minutes = field("الحد اليومي بالدقائق (0 = بدون حد)", settings.dailyMinutes.toString(), InputType.TYPE_CLASS_NUMBER)
        val bedtime = field("وقت النوم (ساعة من 7 إلى 23، أو 24 = بدون)", settings.bedtimeHour.toString(), InputType.TYPE_CLASS_NUMBER)
        root.addView(label("اليوم: ${settings.usedSeconds / 60} دقيقة"))

        val endpoint = field("عنوان Azure (Endpoint)", settings.endpoint, InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT)
        val deployment = field("اسم النشر (Deployment)", settings.deployment)
        val key = field(if (settings.apiKey.isEmpty()) "المفتاح (API key)" else "المفتاح محفوظ. اكتب فقط إذا تشتي تغيره", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        if (Build.VERSION.SDK_INT < 23) for (v in listOf(endpoint, deployment, key)) { v.visibility = View.GONE; root.getChildAt(root.indexOfChild(v) - 1).visibility = View.GONE }

        root.addView(Button(this).apply {
            text = "حفظ ورجوع"
            setOnClickListener {
                settings.smart = mode.checkedRadioButtonId == 1001
                settings.character = characters.checkedRadioButtonId - 1000
                settings.childName = name.text.toString()
                settings.voice = voices[voice.checkedRadioButtonId - 1000]
                settings.pitch = pitches[pitch.checkedRadioButtonId - 1000]
                settings.dailyMinutes = (minutes.text.toString().toIntOrNull() ?: 0).coerceIn(0, 1440)
                settings.bedtimeHour = (bedtime.text.toString().toIntOrNull() ?: 24).coerceIn(7, 24)
                settings.endpoint = endpoint.text.toString()
                settings.deployment = deployment.text.toString()
                if (key.text.isNotBlank()) settings.apiKey = key.text.toString()
                closeSettings()
            }
        })
        if (lastError.isNotEmpty()) root.addView(label("آخر خطأ: $lastError"))
        if (replies.isNotEmpty()) root.addView(label("ما قالته لولو (منذ فتح التطبيق):$replies"))

        parentLayer = ScrollView(this).apply { setBackgroundColor(Color.WHITE); fitsSystemWindows = true; isClickable = true; addView(root) }.also { page.addView(it, FrameLayout.LayoutParams(-1, -1)) }
    }

    private fun closeSettings() {
        parentLayer?.let { page.removeView(it) }; parentLayer = null
        callButton.visibility = View.VISIBLE
        showCharacter()
        showState(ChatState.Idle)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 2 || resultCode != RESULT_OK) return
        runCatching { contentResolver.openInputStream(uri)!!.use { input -> settings.photoFile.outputStream().use { input.copyTo(it) } } }
        showCharacter()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (parentLayer != null) closeSettings() else super.onBackPressed() }

    override fun onStop() { super.onStop(); engine.stop() } // the microphone never stays on in the background
}
