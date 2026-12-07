package com.raceride.desktop.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.data.sync.UsbState
import com.raceride.desktop.domain.sync.AdbDownloadState
import com.raceride.desktop.ui.components.SectionLabel
import com.raceride.desktop.ui.theme.RaceColors

/** USB status and step-by-step instructions for turning on USB debugging. */
@Composable
fun UsbSection(usb: UsbState, download: AdbDownloadState, sourceUrl: String, onDownload: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("USB cable")
        when {
            usb.adb == null -> AdbMissing(download, sourceUrl, onDownload)
            usb.adbError != null -> Text("adb problem: ${usb.adbError}", color = RaceColors.Amber, style = MaterialTheme.typography.bodySmall)
            else -> {
                val unauthorised = usb.devices.filter { it.state == "unauthorized" }
                val readyNoApp = usb.devices.filter { d -> d.ready && usb.phones.keys.none { it == "usb:${d.serial}" } }
                when {
                    unauthorised.isNotEmpty() -> Note("${unauthorised.first().displayName} is connected but has not allowed this computer. Unlock the phone and tap Allow on the \"Allow USB debugging?\" prompt.", RaceColors.Amber)
                    readyNoApp.isNotEmpty() -> Note("${readyNoApp.first().displayName} is connected. Open RaceRide on the phone and go to the Sync screen.", RaceColors.Amber)
                    usb.phones.isEmpty() -> Note("No phone on USB.", RaceColors.Muted)
                    else -> Note("Phone found on USB.", RaceColors.Green)
                }
            }
        }
        Steps()
    }
}

@Composable
private fun AdbMissing(download: AdbDownloadState, sourceUrl: String, onDownload: () -> Unit) {
    Note(
        "USB needs Google's adb tool (part of Android platform-tools), which was not found on this computer. " +
            "RaceRide can download it for you (about 7 MB, from $sourceUrl) into its own folder, or you can install it yourself " +
            "(Windows: Android Studio or the platform-tools zip; Ubuntu/Debian: apt install adb; Fedora: dnf install android-tools; " +
            "Arch: pacman -S android-tools).",
        RaceColors.Muted,
    )
    when (download) {
        is AdbDownloadState.Running -> {
            if (download.fraction >= 0) LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is AdbDownloadState.Failed -> {
            Note("Download failed: ${download.message}", RaceColors.Red)
            OutlinedButton(onClick = onDownload) { Text("Try again") }
        }
        AdbDownloadState.Done -> Note("Downloaded. Looking for phones…", RaceColors.Green)
        AdbDownloadState.Idle -> OutlinedButton(onClick = onDownload) { Text("Download platform-tools from Google") }
    }
}

@Composable
private fun Steps() {
    val steps = listOf(
        "On the phone, open Settings → About phone and tap Build number 7 times (this enables Developer options).",
        "Go back to Settings → System → Developer options and turn on USB debugging.",
        "Connect the phone with a USB cable that carries data (some charging cables do not).",
        "Unlock the phone and tap Allow when it asks \"Allow USB debugging?\". Tick \"Always allow from this computer\" to skip this next time.",
        "Open RaceRide on the phone and go to Sync. The phone appears here within a few seconds.",
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        steps.forEachIndexed { i, s ->
            Row {
                Text("${i + 1}.", color = RaceColors.Orange, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(20.dp))
                Text(s, color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun Note(text: String, color: androidx.compose.ui.graphics.Color) =
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)
