package Shinigami.fonts

import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Typeface
import java.util.concurrent.ConcurrentHashMap

object AppFonts {
    val regularTypeface: Typeface by lazy { loadResourceTypeface("/fonts/DejaVuSans.ttf") }
    val boldTypeface: Typeface by lazy { loadResourceTypeface("/fonts/DejaVuSans-Bold.ttf") }

    private val regularCache = ConcurrentHashMap<Float, Font>()
    private val boldCache = ConcurrentHashMap<Float, Font>()

    fun regular(size: Float): Font = regularCache.computeIfAbsent(size) { Font(regularTypeface, it) }
    fun bold(size: Float): Font = boldCache.computeIfAbsent(size) { Font(boldTypeface, it) }

    private fun loadResourceTypeface(path: String): Typeface {
        val bytes = AppFonts::class.java.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("Missing bundled font resource: $path")
        return FontMgr.default.makeFromData(Data.makeFromBytes(bytes))
            ?: error("Failed to parse font data: $path")
    }
}
