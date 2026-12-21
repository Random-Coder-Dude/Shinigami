package Shinigami.ui

import Shinigami.fonts.AppFonts
import org.jetbrains.skia.*
import kotlin.math.hypot
import kotlin.math.max

object TrendChartRenderer {

    private data class HoverHit(
        val x: Float,
        val y: Float,
        val seriesName: String,
        val matchLabel: String,
        val detail: String,
        val color: Int
    )

    fun draw(
        canvas: Canvas,
        area: Rect,
        chartTitle: String,
        unit: String,
        xLabels: List<String>,
        seriesList: List<ChartSeries>,
        mouseX: Float,
        mouseY: Float
    ) {
        val paint = Paint().apply { color = ReaperTheme.bgCard }
        canvas.drawRRect(RRect.makeLTRB(area.left, area.top, area.right, area.bottom, 10f), paint)

        val textPaint = Paint().apply { color = ReaperTheme.textPrimary }
        val mutedPaint = Paint().apply { color = ReaperTheme.textMuted }
        canvas.drawString(chartTitle, area.left + 20f, area.top + 30f, AppFonts.bold(14f), textPaint)

        // Legend
        var legX = area.left + 20f
        val legY = area.top + 52f
        for (s in seriesList) {
            paint.color = s.color
            canvas.drawCircle(legX + 5f, legY - 4f, 5f, paint)
            canvas.drawString(s.name, legX + 15f, legY, AppFonts.regular(11f), textPaint)
            legX += 165f
            if (legX > area.right - 150f) break
        }

        val plot = Rect.makeLTRB(area.left + 64f, area.top + 76f, area.right - 28f, area.bottom - 42f)
        if (plot.width <= 20f || plot.height <= 20f) return

        val allValues = seriesList.flatMap { s -> s.points.mapNotNull { it?.value } }
        if (xLabels.isEmpty() || allValues.isEmpty()) {
            canvas.drawString(
                "No match telemetry data found in logs directory.",
                plot.left + 20f, plot.top + 40f, AppFonts.regular(13f), mutedPaint
            )
            return
        }

        val maxVal = max(10.0, (allValues.maxOrNull() ?: 10.0) * 1.15)
        val gridSteps = 5
        val gridPaint = Paint().apply {
            color = ReaperTheme.borderSubtle
            strokeWidth = 1f
        }

        for (i in 0..gridSteps) {
            val frac = i.toFloat() / gridSteps
            val y = plot.bottom - frac * plot.height
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint)
            val tickVal = frac * maxVal
            canvas.drawString("${"%.1f".format(tickVal)}$unit", area.left + 12f, y + 4f, AppFonts.regular(10f), mutedPaint)
        }

        val count = xLabels.size
        val stepX = if (count > 1) plot.width / (count - 1) else 0f
        for (i in xLabels.indices) {
            val x = if (count > 1) plot.left + i * stepX else plot.left + plot.width / 2f
            canvas.drawLine(x, plot.top, x, plot.bottom, gridPaint)
            canvas.drawString(xLabels[i], x - 10f, plot.bottom + 20f, AppFonts.bold(11f), mutedPaint)
        }

        val solidLinePaint = Paint().apply {
            strokeWidth = 2.5f
            isAntiAlias = true
        }
        val dashedLinePaint = Paint().apply {
            strokeWidth = 2.0f
            isAntiAlias = true
            pathEffect = PathEffect.makeDash(floatArrayOf(6f, 6f), 0f)
        }
        val dotPaint = Paint().apply { isAntiAlias = true }

        var closestHit: HoverHit? = null
        var closestDist = 18f

        for (s in seriesList) {
            solidLinePaint.color = s.color
            dashedLinePaint.color = s.color
            dotPaint.color = s.color
            var prevX: Float? = null
            var prevY: Float? = null
            var prevIdx: Int? = null

            for (i in s.points.indices) {
                val pt = s.points[i] ?: continue
                val x = if (count > 1) plot.left + i * stepX else plot.left + plot.width / 2f
                val y = plot.bottom - ((pt.value / maxVal).toFloat() * plot.height)

                if (prevX != null && prevY != null && prevIdx != null) {
                    val linePaint = if (i - prevIdx == 1) solidLinePaint else dashedLinePaint
                    canvas.drawLine(prevX, prevY, x, y, linePaint)
                }
                canvas.drawCircle(x, y, 4.5f, dotPaint)

                val dist = hypot(mouseX - x, mouseY - y)
                if (dist < closestDist) {
                    closestDist = dist
                    closestHit = HoverHit(x, y, s.rawName, xLabels[i], pt.detail, s.color)
                }

                prevX = x
                prevY = y
                prevIdx = i
            }
        }

        closestHit?.let { drawTooltip(canvas, area, it) }
    }

    private fun drawTooltip(canvas: Canvas, area: Rect, hit: HoverHit) {
        val dotPaint = Paint().apply { isAntiAlias = true; color = Color.WHITE }
        canvas.drawCircle(hit.x, hit.y, 7f, dotPaint)
        dotPaint.color = hit.color
        canvas.drawCircle(hit.x, hit.y, 4.5f, dotPaint)

        val tipW = 285f
        val tipH = 54f
        val tipX = (hit.x + 12f).coerceAtMost(area.right - tipW - 10f)
        val tipY = (hit.y - tipH - 10f).coerceAtLeast(area.top + 10f)

        val bgPaint = Paint().apply { color = ReaperTheme.bgTooltip }
        canvas.drawRRect(RRect.makeXYWH(tipX, tipY, tipW, tipH, 6f), bgPaint)

        val textPaint = Paint().apply { color = hit.color }
        canvas.drawString("${hit.seriesName}  •  ${hit.matchLabel}", tipX + 12f, tipY + 21f, AppFonts.bold(12f), textPaint)
        textPaint.color = ReaperTheme.textPrimary
        canvas.drawString(hit.detail, tipX + 12f, tipY + 40f, AppFonts.regular(11f), textPaint)
    }
}
