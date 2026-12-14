package mg.kajypay.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Mini graphique en barres (montants par jour), sans librairie externe.
 * setData(labels, values) puis invalidate automatique.
 */
class BarChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var labels: List<String> = emptyList()
    private var values: List<Long> = emptyList()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.muted)
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun setData(labels: List<String>, values: List<Long>) {
        this.labels = labels
        this.values = values
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return

        val labelH = textPaint.textSize * 1.6f
        val chartH = height - labelH
        val maxV = (values.maxOrNull() ?: 1L).coerceAtLeast(1L)
        val n = values.size
        val slot = width.toFloat() / n
        val barW = slot * 0.55f
        val radius = barW / 3f

        for (i in 0 until n) {
            val cx = slot * i + slot / 2f
            val h = if (maxV == 0L) 0f
            else (values[i].toFloat() / maxV) * (chartH * 0.92f)
            val top = chartH - h.coerceAtLeast(if (values[i] > 0) 6f else 2f)
            rect.set(cx - barW / 2f, top, cx + barW / 2f, chartH)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
            if (i < labels.size) {
                canvas.drawText(labels[i], cx, height - textPaint.textSize * 0.35f, textPaint)
            }
        }
    }
}
