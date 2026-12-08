package com.raceride.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.raceride.desktop.data.SessionReader
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.ExportFormat
import com.raceride.desktop.ui.components.FileSaver
import com.raceride.desktop.ui.components.LocalFileSaver
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.session.ExportMenu
import com.raceride.desktop.ui.theme.RaceRideTheme
import com.raceride.shared.sim.GpxReader
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Clicks through the export UI in an off-screen Compose window. The native save dialog is replaced by
 * [FakeSaver], which answers with a file in build/ui-test-exports (kept for inspection).
 */
@OptIn(ExperimentalTestApi::class)
class ExportUiTest {
    private val testdata = File(System.getProperty("rrdf.testdata") ?: "../testdata")
    private val out = File(System.getProperty("rrdf.exports") ?: "build/ui-test-exports").apply { mkdirs() }

    private class FakeSaver(val dir: File) : FileSaver {
        val messages = mutableListOf<String>()
        override fun chooseTarget(title: String, suggestedName: String, ext: String) = File(dir, "$suggestedName.$ext")
        override fun notify(message: String) { synchronized(messages) { messages += message } }
        fun has(text: String) = synchronized(messages) { messages.any { text in it } }
    }

    @Test fun exportMenuWritesEveryFormat() = runComposeUiTest {
        val session = SessionReader.load(File(testdata, "karting_3min.rrdf"))
        val saver = FakeSaver(out)
        ExportFormat.entries.forEach { f -> File(out, "kart${f.suffix}.${f.ext}").delete() }
        setContent {
            val scope = rememberCoroutineScope()
            val ac = remember { AnalysisController(session, scope) }
            RaceRideTheme { CompositionLocalProvider(LocalFileSaver provides saver) { ExportMenu(ac, "kart") } }
        }
        for (f in ExportFormat.entries) {
            onNodeWithText("Export").performClick()
            onNodeWithText(f.label).performClick()
            val name = "kart${f.suffix}.${f.ext}"
            waitUntil(timeoutMillis = 30_000) { saver.has("Exported $name") || saver.has("failed") }
            assertTrue(saver.has("Exported $name"), saver.messages.toString())
            assertTrue(File(out, name).length() > 1000, "$name is too small")
        }
        val gpx = GpxReader.parse(File(out, "kart.gpx").readText())
        assertEquals("Sim Kart Circuit", gpx.name)
        assertTrue(gpx.points.size > 1000)
        assertTrue("<name>Start/finish</name>" in File(out, "kart.kml").readText())
        val csv = File(out, "kart 10Hz.csv").useLines { it.count() }
        assertEquals(1 + 1801, csv) // header + 0.0 … 180.0 s at 10 Hz
    }

    @Test fun chartPanelSavesAPng() = runComposeUiTest {
        val saver = FakeSaver(out)
        val target = File(out, "RaceRide - red box.png").apply { delete() }
        setContent {
            RaceRideTheme {
                CompositionLocalProvider(LocalFileSaver provides saver) {
                    Panel(Modifier.size(400.dp, 220.dp), title = "Red box", pngName = "red box") {
                        Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                }
            }
        }
        // the button only shows while the pointer is over the panel
        onNodeWithText("RED BOX").performMouseInput { moveTo(center) }
        onNodeWithText("Save PNG").performClick()
        waitUntil(timeoutMillis = 10_000) { saver.has("Saved") || saver.has("Could not") }
        assertTrue(saver.has("Saved ${target.name}"), saver.messages.toString())
        val img = ImageIO.read(target)
        assertTrue(img.width >= 400 && img.height >= 220, "${img.width}x${img.height}")
        val c = java.awt.Color(img.getRGB(img.width / 2, img.height * 2 / 3), true)
        assertTrue(c.red > 200 && c.green < 60 && c.blue < 60, "centre pixel $c")
    }
}
