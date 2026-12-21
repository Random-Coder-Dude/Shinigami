package Shinigami.ui

import org.jetbrains.skia.Color

enum class DashboardTab(val title: String) {
    MOTORS("Motors"),
    BATTERIES("Batteries"),
    CAN_BUSES("CAN Buses")
}

data class ChartPoint(val value: Double, val detail: String)

data class ChartSeries(
    val name: String,
    val rawName: String,
    val color: Int,
    val points: List<ChartPoint?>
)

object ReaperTheme {
    val bgMain = Color.makeRGB(18, 20, 26)
    val bgSidebar = Color.makeRGB(24, 27, 35)
    val bgCard = Color.makeRGB(31, 35, 46)
    val bgTooltip = Color.makeARGB(240, 15, 17, 23)
    val borderSubtle = Color.makeRGB(48, 54, 70)
    val textPrimary = Color.makeRGB(240, 243, 250)
    val textMuted = Color.makeRGB(145, 155, 175)
    val colCritical = Color.makeRGB(239, 68, 68)
    val colWatch = Color.makeRGB(245, 158, 11)
    val colNominal = Color.makeRGB(34, 197, 94)
    val colAccent = Color.makeRGB(99, 102, 241)

    val seriesPalette = intArrayOf(
        Color.makeRGB(56, 189, 248),
        Color.makeRGB(244, 114, 182),
        Color.makeRGB(74, 222, 128),
        Color.makeRGB(251, 191, 36),
        Color.makeRGB(167, 139, 250),
        Color.makeRGB(251, 113, 133)
    )
}
