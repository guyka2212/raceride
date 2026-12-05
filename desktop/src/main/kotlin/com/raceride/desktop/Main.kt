package com.raceride.desktop

import androidx.compose.ui.window.application
import com.raceride.desktop.app.RaceRideWindow
import java.io.File

/** Entry point. A .rrdf path on the command line (or from the OS "open with") is opened directly. */
fun main(args: Array<String>) = application {
    RaceRideWindow(args.firstOrNull()?.let(::File)?.takeIf { it.isFile })
}
