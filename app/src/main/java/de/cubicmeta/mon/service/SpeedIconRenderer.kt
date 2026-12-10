package de.cubicmeta.mon.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import de.cubicmeta.mon.util.FormattedValue

/**
 * Draws a speed as a two-line status bar icon: the number on top, the unit below.
 * The system only uses the alpha channel of small icons, so everything is plain white.
 */
class SpeedIconRenderer(private val sizePx: Int = 96) {
    private val valuePaint = textPaint(Typeface.create("sans-serif-condensed", Typeface.BOLD))
    private val unitPaint = textPaint(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

    fun render(text: FormattedValue): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        // The value takes the upper ~60 %, the unit the rest; both shrink to fit the width.
        drawFitted(canvas, text.value, valuePaint, maxSize = sizePx * 0.62f, baseline = sizePx * 0.56f, center)
        drawFitted(canvas, text.unit, unitPaint, maxSize = sizePx * 0.40f, baseline = sizePx * 0.95f, center)
        return bitmap
    }

    private fun drawFitted(canvas: Canvas, text: String, paint: Paint, maxSize: Float, baseline: Float, x: Float) {
        paint.textSize = maxSize
        val width = paint.measureText(text)
        if (width > sizePx) paint.textSize = maxSize * sizePx / width
        canvas.drawText(text, x, baseline, paint)
    }

    private fun textPaint(typeface: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        this.typeface = typeface
    }
}
