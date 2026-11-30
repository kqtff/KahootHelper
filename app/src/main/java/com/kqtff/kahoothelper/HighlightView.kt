package com.kqtff.kahoothelper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View

/**
 * Full-screen, non-touchable overlay. Draws a green frame around the answer
 * (if there is one) and a message panel. `target` is in screen pixels.
 */
@SuppressLint("ViewConstructor")
class HighlightView(
    context: Context,
    private val target: Rect?,
    private val message: String,
    private val isError: Boolean,
) : View(context) {

    private val density = resources.displayMetrics.density
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6 * density
        color = Color.parseColor("#00E676")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(60, 0, 230, 118)
    }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isError) Color.parseColor("#B00020") else Color.parseColor("#E6222222")
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17 * density
    }
    private val loc = IntArray(2)

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        val ox = loc[0].toFloat()
        val oy = loc[1].toFloat()

        // Frame around the answer.
        target?.let {
            val pad = 14 * density
            val r = RectF(it.left - ox - pad, it.top - oy - pad, it.right - ox + pad, it.bottom - oy + pad)
            canvas.drawRoundRect(r, 18 * density, 18 * density, fillPaint)
            canvas.drawRoundRect(r, 18 * density, 18 * density, framePaint)
        }

        // Message panel: below the status bar, or at the bottom if the answer is near the top.
        val margin = 16 * density
        val innerW = (width - 2 * margin - 2 * margin).toInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(message, 0, message.length, textPaint, innerW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(6)
            .build()
        val panelH = layout.height + 2 * margin
        val targetNearTop = target != null && (target.centerY() - oy) < height * 0.35f
        val top = if (targetNearTop) height - panelH - 48 * density else 56 * density
        canvas.drawRoundRect(
            RectF(margin, top, width - margin, top + panelH), 14 * density, 14 * density, panelPaint
        )
        canvas.save()
        canvas.translate(2 * margin, top + margin)
        layout.draw(canvas)
        canvas.restore()
    }
}
