package Shinigami.ui

import Shinigami.fonts.AppFonts
import Shinigami.model.*
import org.jetbrains.skia.*

class ReaperRenderer(
    private var report: EventDiagnosticsReport,
    private val onReloadRequested: () -> Unit
) {
    var activeTab: DashboardTab = DashboardTab.MOTORS
    var mouseX: Float = -1f
    var mouseY: Float = -1f

    private val tabRects = mutableMapOf<DashboardTab, Rect>()
    private var reloadRect: Rect = Rect.makeWH(0f, 0f)

    private fun Rect.hitTest(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    fun updateReport(newReport: EventDiagnosticsReport) {
        this.report = newReport
    }

    fun onClick(x: Float, y: Float): Boolean {
        if (reloadRect.hitTest(x, y)) {
            onReloadRequested()
            return true
        }
        for ((tab, rect) in tabRects) {
            if (rect.hitTest(x, y)) {
                activeTab = tab
                return true
            }
        }
        return false
    }

    fun render(canvas: Canvas, width: Int, height: Int) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.clear(ReaperTheme.bgMain)

        val sidebarWidth = 310f
        val topHeaderHeight = 64f
        val criticalAlerts = report.alerts.filter { it.tier == AlertTier.CRITICAL }
        val bannerHeight = if (criticalAlerts.isNotEmpty()) 44f else 0f

        drawSidebar(canvas, sidebarWidth, h)
        drawTopHeader(canvas, sidebarWidth, w, topHeaderHeight)

        if (bannerHeight > 0f) {
            drawCriticalBanner(canvas, sidebarWidth, topHeaderHeight, w, bannerHeight, criticalAlerts)
        }

        drawMainArea(canvas, sidebarWidth, topHeaderHeight + bannerHeight, w, h)
    }

    private fun drawSidebar(canvas: Canvas, sidebarW: Float, totalH: Float) {
        val paint = Paint().apply { color = ReaperTheme.bgSidebar }
        canvas.drawRect(Rect.makeWH(sidebarW, totalH), paint)

        paint.color = ReaperTheme.borderSubtle
        canvas.drawLine(sidebarW, 0f, sidebarW, totalH, paint)

        val textPaint = Paint().apply { color = ReaperTheme.textPrimary }
        val mutedPaint = Paint().apply { color = ReaperTheme.textMuted }

        canvas.drawString("SHINIGAMI", 20f, 32f, AppFonts.bold(18f), textPaint)
        canvas.drawString("RANKED HARDWARE ALERTS", 20f, 54f, AppFonts.bold(11f), mutedPaint)

        var y = 76f
        if (report.alerts.isEmpty()) {
            paint.color = ReaperTheme.bgCard
            canvas.drawRRect(RRect.makeXYWH(16f, y, sidebarW - 32f, 64f, 8f), paint)
            textPaint.color = ReaperTheme.colNominal
            canvas.drawString("ALL SYSTEMS NOMINAL", 30f, y + 28f, AppFonts.bold(13f), textPaint)
            canvas.drawString("No subsystems exceed P >= 35", 30f, y + 48f, AppFonts.regular(11f), mutedPaint)
            return
        }

        for (alert in report.alerts) {
            if (y + 78f > totalH - 16f) break
            paint.color = ReaperTheme.bgCard
            canvas.drawRRect(RRect.makeXYWH(16f, y, sidebarW - 32f, 70f, 8f), paint)

            val tierColor = if (alert.tier == AlertTier.CRITICAL) ReaperTheme.colCritical else ReaperTheme.colWatch
            paint.color = tierColor
            canvas.drawRRect(RRect.makeXYWH(16f, y, 5f, 70f, 3f), paint)

            textPaint.color = tierColor
            canvas.drawString(
                "${alert.tier.name}  •  P=${"%.0f".format(alert.priority)}",
                30f, y + 20f, AppFonts.bold(11f), textPaint
            )

            textPaint.color = ReaperTheme.textPrimary
            canvas.drawString(
                "[${alert.subsystemType}] ${alert.targetName}",
                30f, y + 40f, AppFonts.bold(13f), textPaint
            )

            canvas.drawString(alert.summary, 30f, y + 58f, AppFonts.regular(11f), mutedPaint)
            y += 80f
        }
    }

    private fun drawTopHeader(canvas: Canvas, leftX: Float, totalW: Float, headerH: Float) {
        val paint = Paint().apply { color = ReaperTheme.borderSubtle }
        canvas.drawLine(leftX, headerH, totalW, headerH, paint)

        val textPaint = Paint().apply { color = ReaperTheme.textPrimary }
        val mutedPaint = Paint().apply { color = ReaperTheme.textMuted }

        canvas.drawString(report.config.title, leftX + 24f, 28f, AppFonts.bold(16f), textPaint)
        val sub = "Matches: ${report.matches.size}  |  Baselines: ${report.baselineFiles.joinToString(", ").ifEmpty { "None" }}"
        canvas.drawString(sub, leftX + 24f, 48f, AppFonts.regular(11f), mutedPaint)

        val btnW = 110f
        val btnH = 32f
        reloadRect = Rect.makeXYWH(totalW - btnW - 24f, 16f, btnW, btnH)
        paint.color = if (reloadRect.hitTest(mouseX, mouseY)) ReaperTheme.colAccent else ReaperTheme.bgCard
        canvas.drawRRect(RRect.makeXYWH(reloadRect.left, reloadRect.top, btnW, btnH, 6f), paint)
        textPaint.color = ReaperTheme.textPrimary
        canvas.drawString("Reload [R]", reloadRect.left + 20f, reloadRect.top + 21f, AppFonts.bold(12f), textPaint)
    }

    private fun drawCriticalBanner(
        canvas: Canvas,
        leftX: Float,
        topY: Float,
        totalW: Float,
        bannerH: Float,
        criticals: List<RankedAlert>
    ) {
        val paint = Paint().apply { color = Color.makeARGB(45, 239, 68, 68) }
        canvas.drawRect(Rect.makeXYWH(leftX, topY, totalW - leftX, bannerH), paint)

        val textPaint = Paint().apply { color = ReaperTheme.colCritical }
        val names = criticals.joinToString("  |  ") { "${it.targetName} (P=${"%.0f".format(it.priority)})" }
        canvas.drawString(
            "CRITICAL ACTION REQUIRED: Inspect $names before next match",
            leftX + 24f, topY + 27f, AppFonts.bold(12f), textPaint
        )
    }

    private fun drawMainArea(canvas: Canvas, leftX: Float, topY: Float, totalW: Float, totalH: Float) {
        val paint = Paint()
        val textPaint = Paint()

        tabRects.clear()
        var tabX = leftX + 24f
        val tabY = topY + 16f
        for (tab in DashboardTab.entries) {
            val rect = Rect.makeXYWH(tabX, tabY, 120f, 34f)
            tabRects[tab] = rect
            val isSelected = activeTab == tab
            paint.color = if (isSelected) ReaperTheme.colAccent else ReaperTheme.bgCard
            canvas.drawRRect(RRect.makeXYWH(tabX, tabY, 120f, 34f, 6f), paint)

            textPaint.color = if (isSelected) ReaperTheme.textPrimary else ReaperTheme.textMuted
            canvas.drawString(tab.title, rect.left + 22f, rect.top + 22f, AppFonts.bold(13f), textPaint)
            tabX += 130f
        }

        val plotArea = Rect.makeLTRB(leftX + 24f, tabY + 50f, totalW - 24f, totalH - 24f)
        val labels = report.matches.map { it.label }

        when (activeTab) {
            DashboardTab.MOTORS -> {
                val series = report.motorReports.mapIndexed { idx, m ->
                    val byMatch = m.history.associateBy { it.match.label }
                    ChartSeries(
                        name = "${m.name} (P=${"%.0f".format(m.priority)})",
                        rawName = m.name,
                        color = ReaperTheme.seriesPalette[idx % ReaperTheme.seriesPalette.size],
                        points = labels.map { lbl ->
                            byMatch[lbl]?.let {
                                val tempStr = it.peakTempC?.let { t -> " | Peak: ${"%.1f".format(t)}°C" } ?: ""
                                ChartPoint(it.driftScore, "Drift: ${"%.1f".format(it.driftScore)}%$tempStr")
                            }
                        }
                    )
                }
                TrendChartRenderer.draw(canvas, plotArea, "Motor Curve Drift Score S_m (% — Higher = Worse)", "%", labels, series, mouseX, mouseY)
            }

            DashboardTab.BATTERIES -> {
                val series = report.batteryReports.mapIndexed { idx, b ->
                    val byMatch = b.history.associateBy { it.match.label }
                    ChartSeries(
                        name = "${b.name} (P=${"%.0f".format(b.priority)})",
                        rawName = b.name,
                        color = ReaperTheme.seriesPalette[idx % ReaperTheme.seriesPalette.size],
                        points = labels.map { lbl ->
                            byMatch[lbl]?.let {
                                ChartPoint(
                                    it.score,
                                    "Score: ${"%.1f".format(it.score)} | R_int: ${"%.1f".format(it.rIntMilliohms)} mΩ | V_min: ${"%.2f".format(it.vMin)}V"
                                )
                            }
                        }
                    )
                }
                TrendChartRenderer.draw(canvas, plotArea, "Battery Composite Degradation Score B_m (Higher = Worse)", "pts", labels, series, mouseX, mouseY)
            }

            DashboardTab.CAN_BUSES -> {
                val series = report.canReports.mapIndexed { idx, c ->
                    val byMatch = c.history.associateBy { it.match.label }
                    ChartSeries(
                        name = "${c.busName} (P=${"%.0f".format(c.priority)})",
                        rawName = c.busName,
                        color = ReaperTheme.seriesPalette[idx % ReaperTheme.seriesPalette.size],
                        points = labels.map { lbl ->
                            byMatch[lbl]?.let {
                                ChartPoint(
                                    it.score,
                                    "Score: ${"%.1f".format(it.score)} | Mean: ${"%.1f".format(it.meanUtil)}% | Peak: ${"%.1f".format(it.peakUtil)}%"
                                )
                            }
                        }
                    )
                }
                TrendChartRenderer.draw(canvas, plotArea, "SystemCore CAN Bus Score C_m (% — Higher = Worse)", "%", labels, series, mouseX, mouseY)
            }
        }
    }
}