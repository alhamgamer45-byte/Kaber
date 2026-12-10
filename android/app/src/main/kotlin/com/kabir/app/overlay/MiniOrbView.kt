package com.kabir.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.kabir.app.engine.OrbState
import kotlin.math.sin

/** Native view for the floating bubble. Redraws slowly when idle to save battery. */
class MiniOrbView(context: Context) : View(context) {
    var state: OrbState = OrbState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E60B1222") }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399") }
    private val oval = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        core.shader = RadialGradient(
            w * 0.43f, h * 0.43f, w * 0.3f,
            intArrayOf(Color.WHITE, Color.parseColor("#22D3EE"), Color.parseColor("#2563EB")),
            floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val speed = if (state == OrbState.THINKING) 0.36f else 0.06f
        val t = SystemClock.uptimeMillis() * speed
        val breathe = 1f + 0.06f * sin(SystemClock.uptimeMillis() / 700f)
        canvas.drawCircle(cx, cy, width * 0.48f, back)
        canvas.drawCircle(cx, cy, width * 0.22f * breathe, core)
        ring.strokeWidth = width * 0.025f
        for (i in 0..1) {
            val r = width * (0.32f + i * 0.08f)
            oval.set(cx - r, cy - r, cx + r, cy + r)
            ring.color = Color.parseColor(if (i == 0) "#22D3EE" else "#3B82F6")
            val start = (if (i == 0) t else -t * 0.7f) % 360f
            canvas.drawArc(oval, start, 110f, false, ring)
            canvas.drawArc(oval, start + 180f, 60f, false, ring)
        }
        if (state == OrbState.LISTENING) canvas.drawCircle(width * 0.82f, height * 0.18f, width * 0.09f, dot)
        postInvalidateDelayed(if (state == OrbState.IDLE) 66L else 16L)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
