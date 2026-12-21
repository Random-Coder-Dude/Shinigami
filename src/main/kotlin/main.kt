package Shinigami

import Shinigami.analysis.WpiLogAnalyzer
import Shinigami.model.ShinigamiConfig
import Shinigami.ui.ReaperRenderer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.Dimension
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.io.File
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

private val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
    encodeDefaults = true
}

private fun loadOrCreateConfig(): ShinigamiConfig {
    val configFile = File("shinigami.json")
    return if (configFile.exists()) {
        runCatching { json.decodeFromString<ShinigamiConfig>(configFile.readText()) }
            .getOrElse { err ->
                System.err.println("Warning: Failed to parse shinigami.json (${err.message}); using defaults.")
                defaultConfig()
            }
    } else {
        defaultConfig().also { cfg ->
            configFile.writeText(json.encodeToString(cfg))
        }
    }
}

private fun defaultConfig() = ShinigamiConfig(
    title = "Shinigami — 2026 Comp Health",
    logsDir = "./logs",
    ntRoot = "/Shinigami",
    includeNonFmsLogs = false,
    motors = listOf("FL_Drive", "FR_Drive", "BL_Drive", "BR_Drive", "Elevator_Main"),
    batteries = listOf("Bat-1", "Bat-2", "Bat-3", "Bat-4", "Bat-5"),
    canBuses = listOf("rio", "can0", "can1", "can2", "can3")
)

fun main() {
    val initialConfig = loadOrCreateConfig()
    val initialReport = WpiLogAnalyzer.analyze(initialConfig)

    SwingUtilities.invokeLater {
        lateinit var skiaLayer: SkiaLayer
        lateinit var renderer: ReaperRenderer

        fun reloadDiagnostics() {
            val freshConfig = loadOrCreateConfig()
            renderer.updateReport(WpiLogAnalyzer.analyze(freshConfig))
            skiaLayer.needRedraw()
        }

        renderer = ReaperRenderer(initialReport) {
            reloadDiagnostics()
        }

        skiaLayer = SkiaLayer().apply {
            renderDelegate = object : SkikoRenderDelegate {
                override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                    renderer.render(canvas, width, height)
                }
            }

            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    if (renderer.onClick(e.x.toFloat(), e.y.toFloat())) {
                        needRedraw()
                    }
                }
            })

            addMouseMotionListener(object : MouseMotionAdapter() {
                override fun mouseMoved(e: MouseEvent) {
                    renderer.mouseX = e.x.toFloat()
                    renderer.mouseY = e.y.toFloat()
                    needRedraw()
                }
            })

            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_R) {
                        reloadDiagnostics()
                    }
                }
            })

            isFocusable = true
        }

        JFrame(initialConfig.title).apply {
            defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
            contentPane.add(skiaLayer)
            size = Dimension(1280, 800)
            minimumSize = Dimension(960, 600)
            setLocationRelativeTo(null)
            isVisible = true
            skiaLayer.requestFocusInWindow()
        }
    }
}
