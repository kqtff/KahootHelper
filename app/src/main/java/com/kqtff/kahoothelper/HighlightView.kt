package com.kqtff.kahoothelper

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View

/**
 * Full-screen, non-touchable overlay. Draws a frame around the answer (if there is one)
 * and a card with a title, an optional body and an optional footer. `target` is in screen pixels.
 */
@SuppressLint("ViewConstructor")
class HighlightView(
    context: Context,
    private val target: Rect?,
    private val title: String,
    private val body: String?,
    private val footer: String?,
    private val kind: Kind,
) : View(context) {

    enum class Kind { ANSWER, INFO, ERROR }

    private val dp = resources.displayMetrics.density
    private val accent = when (kind) {
        Kind.ANSWER -> Color.parseColor("#00C853")
        Kind.INFO -> Color.parseColor("#9C6BFF")
        Kind.ERROR -> Color.parseColor("#FF5252")
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5 * dp
        color = accent
    }
    private val frameDash = Paint(framePaint).apply {
        strokeWidth = 2 * dp
        color = Color.WHITE
        pathEffect = DashPathEffect(floatArrayOf(10 * dp, 8 * dp), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent))
    }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F01E1A2B")
        setShadowLayer(12 * dp, 0f, 4 * dp, Color.argb(120, 0, 0, 0))
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        textSize = 11 * dp
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 20 * dp
        typeface = Typeface.DEFAULT_BOLD
    }
    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D0CCE0")
        textSize = 14 * dp
    }
    private val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8E89A6")
        textSize = 12 * dp
    }
    private val loc = IntArray(2)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // needed for the card shadow
    }

    private fun layout(text: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(2 * dp, 1f)
            .build()

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        val ox = loc[0].toFloat()
        val oy = loc[1].toFloat()

        // Frame around the answer tile.
        target?.let {
            val pad = 12 * dp
            val r = RectF(it.left - ox - pad, it.top - oy - pad, it.right - ox + pad, it.bottom - oy + pad)
            val radius = 16 * dp
            canvas.drawRoundRect(r, radius, radius, fillPaint)
            canvas.drawRoundRect(r, radius, radius, framePaint)
            canvas.drawRoundRect(r, radius, radius, frameDash)
        }

        // Card.
        val margin = 14 * dp
        val pad = 16 * dp
        val bar = 5 * dp
        val textW = (width - 2 * margin - 2 * pad - bar).toInt().coerceAtLeast(1)
        val badge = when (kind) {
            Kind.ANSWER -> "ANSWER"
            Kind.INFO -> "KAHOOT HELPER"
            Kind.ERROR -> "PROBLEM"
        }
        val titleL = layout(title, titlePaint, textW, 3)
        val bodyL = body?.takeIf { it.isNotBlank() }?.let { layout(it, bodyPaint, textW, 4) }
        val footerL = footer?.takeIf { it.isNotBlank() }?.let { layout(it, footerPaint, textW, 1) }
        val gap = 6 * dp
        val badgeH = badgePaint.textSize + gap
        var cardH = pad + badgeH + titleL.height + pad
        if (bodyL != null) cardH += gap + bodyL.height
        if (footerL != null) cardH += gap * 1.5f + footerL.height

        val targetNearTop = target != null && (target.centerY() - oy) < height * 0.4f
        val top = if (targetNearTop) height - cardH - 40 * dp else 52 * dp
        val card = RectF(margin, top, width - margin, top + cardH)
        val radius = 18 * dp
        canvas.drawRoundRect(card, radius, radius, cardPaint)
        canvas.save()
        canvas.clipRect(card.left, card.top, card.left + bar, card.bottom)
        canvas.drawRoundRect(card, radius, radius, accentPaint)
        canvas.restore()

        var y = top + pad
        val x = margin + bar + pad
        canvas.drawText(badge, x, y + badgePaint.textSize, badgePaint)
        y += badgeH
        canvas.save(); canvas.translate(x, y); titleL.draw(canvas); canvas.restore()
        y += titleL.height
        if (bodyL != null) {
            y += gap
            canvas.save(); canvas.translate(x, y); bodyL.draw(canvas); canvas.restore()
            y += bodyL.height
        }
        if (footerL != null) {
            y += gap * 1.5f
            canvas.save(); canvas.translate(x, y); footerL.draw(canvas); canvas.restore()
        }
    }
}
