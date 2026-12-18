package com.tabletwarmer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

data class ChartSeries(
    val label: String,
    val values: List<Double>,
    val color: Int,
    val dashed: Boolean = false
)

/**
 * Nature-style scientific multi-curve chart with X/Y axes, tick labels,
 * peak triangle markers, current-point circles, and inline legend.
 */
class SparklineChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var seriesList: List<ChartSeries> = emptyList()
    private var xTickLabels: List<String> = emptyList()
    private val linePath = Path()
    private val markerPath = Path()

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3E3834")
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * dp
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EFECE7")
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6E655F")
        textSize = 10.5f * sp
    }

    private val legendTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2B2623")
        textSize = 11f * sp
    }

    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val markerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2B2623")
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }

    fun setData(samples: List<Double>) {
        val clean = samples.filter { it.isFinite() }
        seriesList = if (clean.isEmpty()) {
            emptyList()
        } else {
            listOf(ChartSeries("温度", clean, Color.parseColor("#E67A68")))
        }
        xTickLabels = emptyList()
        invalidate()
    }

    fun setSeries(series: List<ChartSeries>, xLabels: List<String> = emptyList()) {
        seriesList = series.map { s -> s.copy(values = s.values.filter { it.isFinite() }) }
            .filter { it.values.isNotEmpty() }
        xTickLabels = xLabels
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padLeft = 40f * dp
        val padRight = 14f * dp
        val padTop = 14f * dp
        val padBottom = 26f * dp
        val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
        val plotH = (h - padTop - padBottom).coerceAtLeast(10f)
        val plotBottom = padTop + plotH
        val plotRight = padLeft + plotW

        val allValues = seriesList.flatMap { it.values }
        val rawMin = allValues.minOrNull() ?: 15.0
        val rawMax = allValues.maxOrNull() ?: 35.0
        val yMin = floor((rawMin - 1.5) / 5.0) * 5.0
        val yMax = ceil((rawMax + 2.0) / 5.0) * 5.0
        val ySpan = (yMax - yMin).coerceAtLeast(5.0)

        // Horizontal grid & Y-axis ticks (5 steps)
        val ySteps = 4
        labelPaint.textAlign = Paint.Align.RIGHT
        for (i in 0..ySteps) {
            val frac = i.toFloat() / ySteps
            val y = plotBottom - frac * plotH
            if (i > 0) {
                canvas.drawLine(padLeft, y, plotRight, y, gridPaint)
            }
            // Tick mark
            canvas.drawLine(padLeft - 4f * dp, y, padLeft, y, axisPaint)
            val tickVal = yMin + frac * ySpan
            canvas.drawText(
                String.format(Locale.US, "%.0f°", tickVal),
                padLeft - 6f * dp,
                y + 3.5f * dp,
                labelPaint
            )
        }

        // X-axis ticks
        val defaultXLabels = if (xTickLabels.isNotEmpty()) xTickLabels else listOf("起始", "前期", "中期", "近期", "现在")
        labelPaint.textAlign = Paint.Align.CENTER
        val xCount = defaultXLabels.size
        for (i in 0 until xCount) {
            val x = padLeft + (i.toFloat() / (xCount - 1).coerceAtLeast(1)) * plotW
            canvas.drawLine(x, plotBottom, x, plotBottom + 4f * dp, axisPaint)
            canvas.drawText(defaultXLabels[i], x, plotBottom + 16f * dp, labelPaint)
        }

        // Draw crisp X and Y axes
        canvas.drawLine(padLeft, padTop, padLeft, plotBottom, axisPaint)
        canvas.drawLine(padLeft, plotBottom, plotRight, plotBottom, axisPaint)

        if (seriesList.isEmpty()) {
            labelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("等待温度采样...", padLeft + plotW / 2f, padTop + plotH / 2f, labelPaint)
            return
        }

        // Draw each smooth curve
        for (s in seriesList) {
            val pts = if (s.values.size == 1) listOf(s.values[0], s.values[0]) else s.values
            val count = pts.size
            curvePaint.color = s.color
            curvePaint.pathEffect = if (s.dashed) {
                DashPathEffect(floatArrayOf(7f * dp, 5f * dp), 0f)
            } else {
                null
            }

            linePath.reset()
            var prevX = padLeft
            var prevY = plotBottom
            var peakIdx = 0
            var peakVal = pts[0]

            for (i in 0 until count) {
                if (pts[i] > peakVal) {
                    peakVal = pts[i]
                    peakIdx = i
                }
                val x = padLeft + (i.toFloat() / (count - 1).coerceAtLeast(1)) * plotW
                val norm = ((pts[i] - yMin) / ySpan).toFloat().coerceIn(0f, 1f)
                val y = plotBottom - norm * plotH
                if (i == 0) {
                    linePath.moveTo(x, y)
                } else {
                    val midX = (prevX + x) / 2f
                    linePath.cubicTo(midX, prevY, midX, y, x, y)
                }
                prevX = x
                prevY = y
            }
            canvas.drawPath(linePath, curvePaint)

            if (!s.dashed) {
                // Peak inverted triangle marker (like Nature brain chart)
                val pkX = padLeft + (peakIdx.toFloat() / (count - 1).coerceAtLeast(1)) * plotW
                val pkNorm = ((peakVal - yMin) / ySpan).toFloat().coerceIn(0f, 1f)
                val pkY = plotBottom - pkNorm * plotH
                val r = 4.5f * dp
                markerPath.reset()
                markerPath.moveTo(pkX, pkY)
                markerPath.lineTo(pkX - r, pkY - r * 1.6f)
                markerPath.lineTo(pkX + r, pkY - r * 1.6f)
                markerPath.close()
                markerFillPaint.color = s.color
                canvas.drawPath(markerPath, markerFillPaint)
                canvas.drawPath(markerPath, markerStrokePaint)

                // Current-value circle marker at end
                markerFillPaint.color = s.color
                canvas.drawCircle(prevX, prevY, 4f * dp, markerFillPaint)
                canvas.drawCircle(prevX, prevY, 4f * dp, markerStrokePaint)
            }
        }

        // Inline legend (top-right inside plot area)
        val legendX = plotRight - 110f * dp
        var legendY = padTop + 14f * dp
        legendTextPaint.textAlign = Paint.Align.LEFT
        for (s in seriesList) {
            markerFillPaint.color = s.color
            canvas.drawRoundRect(
                legendX, legendY - 7f * dp,
                legendX + 14f * dp, legendY + 1f * dp,
                2f * dp, 2f * dp,
                markerFillPaint
            )
            val latest = s.values.lastOrNull()?.let { String.format(Locale.US, " %.1f°", it) } ?: ""
            canvas.drawText(s.label + latest, legendX + 18f * dp, legendY, legendTextPaint)
            legendY += 16f * dp
        }
    }
}
