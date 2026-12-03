package com.haitham.kidsvoice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * A simple 2D cartoon girl drawn in code (no image assets, no AI-generated art).
 * Mouth opening follows the loudness of the audio being played; eyes blink; expression follows the conversation state.
 * This is a placeholder look for phase 1; the final character comes in the design phase.
 */
class AvatarView(context: Context) : View(context) {
    @Volatile var state: ChatState = ChatState.Idle
    var levelSource: () -> Float = { 0f }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var mouth = 0f
    private var nextBlink = SystemClock.uptimeMillis() + 2500
    private var blinkStart = 0L
    private val skin = Color.rgb(250, 207, 176)
    private val hair = Color.rgb(92, 52, 32)
    private val shirt = Color.rgb(247, 190, 60)

    private fun fill(c: Int) { p.style = Paint.Style.FILL; p.color = c; p.shader = null }
    private fun stroke(c: Int, w: Float) { p.style = Paint.Style.STROKE; p.color = c; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.shader = null }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        val st = state

        // background
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(255, 232, 240), Color.rgb(220, 236, 255), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null

        val cx = w / 2f; val s = minOf(w, h) / 100f
        val bob = if (st == ChatState.Idle) 0f else sin(now / 700.0 * PI).toFloat() * 0.8f * s
        val cy = h * 0.46f + bob

        // hair back + ponytail buns
        fill(hair); c.drawOval(RectF(cx - 40 * s, cy - 42 * s, cx + 40 * s, cy + 40 * s), p)
        c.drawCircle(cx - 38 * s, cy - 36 * s, 11 * s, p); c.drawCircle(cx + 38 * s, cy - 36 * s, 11 * s, p)
        fill(Color.rgb(240, 90, 130)); c.drawCircle(cx - 38 * s, cy - 30 * s, 4 * s, p); c.drawCircle(cx + 38 * s, cy - 30 * s, 4 * s, p)

        // body
        fill(shirt); c.drawRoundRect(RectF(cx - 36 * s, cy + 38 * s, cx + 36 * s, cy + 80 * s), 14 * s, 14 * s, p)
        fill(skin); c.drawRect(cx - 7 * s, cy + 30 * s, cx + 7 * s, cy + 42 * s, p)

        // face
        fill(skin); c.drawOval(RectF(cx - 33 * s, cy - 34 * s, cx + 33 * s, cy + 36 * s), p)
        // fringe
        fill(hair)
        val fr = Path().apply {
            moveTo(cx - 34 * s, cy - 6 * s)
            quadTo(cx - 30 * s, cy - 44 * s, cx, cy - 42 * s)
            quadTo(cx + 30 * s, cy - 44 * s, cx + 34 * s, cy - 6 * s)
            quadTo(cx + 18 * s, cy - 26 * s, cx + 2 * s, cy - 22 * s)
            quadTo(cx - 18 * s, cy - 24 * s, cx - 34 * s, cy - 6 * s)
            close()
        }
        c.drawPath(fr, p)

        // blink
        if (now >= nextBlink) { blinkStart = now; nextBlink = now + 2200 + (now % 2000) }
        val bt = now - blinkStart
        val blink = if (bt in 0..140) (1f - kotlin.math.abs(bt - 70) / 70f) else 0f
        val eyeOpen = (1f - blink) * (if (st == ChatState.Listening) 1.12f else 1f)

        // look direction
        val lookX = if (st == ChatState.Thinking || st == ChatState.Processing) -2.5f * s else 0f
        val lookY = if (st == ChatState.Thinking || st == ChatState.Processing) -2.5f * s else 0f

        for (side in intArrayOf(-1, 1)) {
            val ex = cx + side * 13 * s; val ey = cy - 2 * s
            fill(Color.WHITE); c.drawOval(RectF(ex - 7.5f * s, ey - 8 * s * eyeOpen, ex + 7.5f * s, ey + 8 * s * eyeOpen), p)
            if (eyeOpen > 0.15f) {
                fill(Color.rgb(90, 55, 30)); c.drawCircle(ex + lookX, ey + lookY, 5 * s * minOf(1f, eyeOpen + 0.2f), p)
                fill(Color.BLACK); c.drawCircle(ex + lookX, ey + lookY, 2.4f * s, p)
                fill(Color.WHITE); c.drawCircle(ex + lookX + 1.8f * s, ey + lookY - 2f * s, 1.5f * s, p)
            }
            stroke(Color.rgb(60, 35, 20), 1.2f * s)
            c.drawArc(RectF(ex - 7.5f * s, ey - 8 * s * eyeOpen, ex + 7.5f * s, ey + 8 * s * eyeOpen), 180f, 180f, false, p)
            // eyebrow
            val raise = when (st) { ChatState.Listening -> 4f; ChatState.Thinking -> 3f; ChatState.Speaking -> 1.5f; else -> 0f }
            stroke(hair, 2f * s)
            val by = ey - 12 * s - raise * s
            val outerY = by + 1.6f * s; val innerY = by - 0.6f * s   // inner end higher = friendly look
            val yl = if (side < 0) outerY else innerY; val yr = if (side < 0) innerY else outerY
            val br = Path().apply { moveTo(ex - 6 * s, yl); quadTo(ex, by - 2.8f * s, ex + 6 * s, yr) }
            p.style = Paint.Style.STROKE; c.drawPath(br, p)
            // cheek
            fill(Color.argb(110, 255, 110, 130)); c.drawCircle(ex + side * 3 * s, cy + 14 * s, 5.5f * s, p)
        }
        // nose
        stroke(Color.rgb(215, 160, 130), 1.2f * s); c.drawArc(RectF(cx - 2.5f * s, cy + 6 * s, cx + 2.5f * s, cy + 11 * s), 20f, 140f, false, p)

        // mouth: openness from the audio level while speaking
        val target = if (st == ChatState.Speaking) levelSource().coerceIn(0f, 1f) else 0f
        mouth += (target - mouth) * 0.45f
        val my = cy + 20 * s
        if (mouth > 0.06f) {
            val open = (3f + 11f * mouth) * s
            fill(Color.rgb(150, 40, 60)); c.drawOval(RectF(cx - 7 * s, my - open / 2, cx + 7 * s, my + open / 2), p)
            fill(Color.rgb(235, 120, 130)); c.drawOval(RectF(cx - 4 * s, my + open * 0.1f, cx + 4 * s, my + open / 2.2f), p)
        } else {
            stroke(Color.rgb(170, 60, 80), 1.8f * s)
            val smile = if (st == ChatState.Listening) 7f else 5f
            c.drawArc(RectF(cx - 8 * s, my - smile * s, cx + 8 * s, my + smile * s), 20f, 140f, false, p)
        }

        postInvalidateOnAnimation()
    }
}
