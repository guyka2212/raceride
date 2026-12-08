package com.raceride.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.window.application
import com.raceride.desktop.app.NativeLook
import com.raceride.desktop.app.RaceRideWindow
import java.io.File

/** Entry point. A .rrdf path on the command line (or from the OS "open with") is opened directly. */
fun main(args: Array<String>) {
    application {
        // Here, not before application {}: Compose switches Swing to the system look and feel when it starts.
        remember { NativeLook.installDarkMenus() }
        RaceRideWindow(args.firstOrNull { it.endsWith(".rrdf", ignoreCase = true) }?.let(::File)?.takeIf { it.isFile })
    }
}
