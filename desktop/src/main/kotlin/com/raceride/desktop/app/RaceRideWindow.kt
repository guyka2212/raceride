package com.raceride.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.foundation.layout.width
import com.raceride.desktop.domain.sync.ConnectionStatus
import com.raceride.desktop.ui.library.LibraryScreen
import com.raceride.desktop.ui.sync.ConnectDialog
import com.raceride.desktop.ui.sync.ConnectionChip
import com.raceride.desktop.ui.sync.FoundPhoneDialog
import com.raceride.desktop.ui.sync.PairingDialog
import com.raceride.desktop.ui.session.SessionScreen
import com.raceride.desktop.ui.session.SessionLoad
import com.raceride.desktop.ui.session.exportBaseName
import com.raceride.desktop.ui.session.exportSession
import com.raceride.desktop.domain.ExportFormat
import com.raceride.desktop.ui.components.DialogFileSaver
import com.raceride.desktop.ui.components.LocalFileSaver
import androidx.compose.runtime.CompositionLocalProvider
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.desktop.ui.theme.RaceRideTheme
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.io.File

@Composable
fun ApplicationScope.RaceRideWindow(initialFile: File?) {
    val scope = rememberCoroutineScope()
    val app = remember { AppController(scope) }
    LaunchedEffect(Unit) { initialFile?.let(app::open) }

    Window(
        onCloseRequest = { app.shutdown(); exitApplication() },
        title = when (val s = app.screen) { is Screen.Session -> "RaceRide — ${s.vm.file.name}"; else -> "RaceRide" },
        state = rememberWindowState(size = DpSize(1440.dp, 920.dp)),
        onPreviewKeyEvent = app::handleKey,
        icon = remember { appIcon() },
    ) {
        window.minimumSize = java.awt.Dimension(1100, 720)
        LaunchedEffect(Unit) {
            installDropTarget(app)
            NativeLook.darkTitleBar(window)
            withFrameNanos { } // the menu bar is attached after the first frame
            NativeLook.styleMenuBar(window)
        }
        val saver = remember { DialogFileSaver({ window }, { app.libraryVm.message.value = it }) }
        AppMenu(app, saver)
        RaceRideTheme {
          CompositionLocalProvider(LocalFileSaver provides saver) {
            Column(Modifier.fillMaxSize().background(RaceColors.Background)) {
                TopBar(app)
                Box(Modifier.weight(1f)) {
                    when (val s = app.screen) {
                        Screen.Library -> {
                            val status by app.connection.status.collectAsState()
                            LibraryScreen(
                                app.libraryVm, (status as? ConnectionStatus.Connected)?.active, app.phoneSync, onOpen = app::open,
                                onOpenFile = { app.chooseAndOpen(window) }, onImport = { app.chooseAndImport(window) },
                                onOpenFolder = app::showLibraryFolder, onConnect = { app.showConnectDialog = true },
                            )
                        }
                        is Screen.Session -> SessionScreen(
                            s.vm, app.isInLibrary(s.vm.file), app.tiles,
                            onBack = app::back, onAddToLibrary = { app.addToLibrary(s.vm.file) },
                        )
                    }
                    Messages(app, Modifier.align(Alignment.BottomCenter))
                }
            }
            SyncDialogs(app)
          }
        }
    }
}

@Composable
private fun FrameWindowScope.AppMenu(app: AppController, saver: DialogFileSaver) {
    val scope = rememberCoroutineScope()
    val ready = ((app.screen as? Screen.Session)?.vm?.load as? SessionLoad.Ready)
    MenuBar {
        Menu("File", mnemonic = 'F') {
            Item("Open…", shortcut = KeyShortcut(Key.O, ctrl = true), onClick = { app.chooseAndOpen(window) })
            Item("Import into library…", shortcut = KeyShortcut(Key.I, ctrl = true), onClick = { app.chooseAndImport(window) })
            Item("Show library folder", onClick = app::showLibraryFolder)
            Item("Connect to phone…", shortcut = KeyShortcut(Key.P, ctrl = true, shift = true), onClick = { app.showConnectDialog = true })
            Separator()
            Menu("Export session", enabled = ready != null) {
                ExportFormat.entries.forEach { f ->
                    Item(f.label, enabled = ready != null, onClick = {
                        ready?.let { exportSession(scope, saver, it.analysis, f, exportBaseName(it.session)) }
                    })
                }
            }
            Separator()
            Item("Library", shortcut = KeyShortcut(Key.L, ctrl = true), onClick = app::back)
        }
        Menu("View", mnemonic = 'V') {
            CheckboxItem("Online map tiles (OpenStreetMap)", checked = app.onlineTiles, onCheckedChange = app::changeOnlineTiles)
        }
    }
}

@Composable
private fun TopBar(app: AppController) {
    Row(
        Modifier.fillMaxWidth().background(RaceColors.Surface).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = RaceColors.Orange)) { append("RACE") }
                append("RIDE")
            },
            style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(Modifier.weight(1f))
        Text("Map tiles", color = RaceColors.Muted, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = app.onlineTiles, onCheckedChange = app::changeOnlineTiles)
        Spacer(Modifier.width(12.dp))
        val status by app.connection.status.collectAsState()
        ConnectionChip(status) { app.showConnectDialog = true }
    }
}

/** Connect dialog, "Found phone" prompt and pairing dialog. */
@Composable
private fun SyncDialogs(app: AppController) {
    val found by app.connection.found.collectAsState()
    val pairing by app.connection.pairing.collectAsState()
    when {
        pairing != null -> PairingDialog(pairing!!, app.connection::pair, app.connection::cancelPairing)
        found != null -> FoundPhoneDialog(found!!, { app.connection.connect(found!!) }, { app.connection.ignore(found!!) })
        app.showConnectDialog -> ConnectDialog(app.connection, app.adbSetup) { app.showConnectDialog = false }
    }
}

@Composable
private fun Messages(app: AppController, modifier: Modifier) {
    val host = remember { SnackbarHostState() }
    val msg by app.libraryVm.message.collectAsState()
    val connMsg by app.connection.message.collectAsState()
    val syncMsg by app.phoneSync.message.collectAsState()
    LaunchedEffect(msg) { msg?.let { app.libraryVm.message.value = null; host.showSnackbar(it) } }
    LaunchedEffect(connMsg) { connMsg?.let { app.connection.clearMessage(); host.showSnackbar(it) } }
    LaunchedEffect(syncMsg) { syncMsg?.let { app.phoneSync.clearMessage(); host.showSnackbar(it) } }
    SnackbarHost(host, modifier.padding(16.dp))
}

private fun FrameWindowScope.installDropTarget(app: AppController) {
    window.contentPane.dropTarget = object : DropTarget() {
        @Synchronized
        override fun drop(e: DropTargetDropEvent) {
            e.acceptDrop(DnDConstants.ACTION_COPY)
            @Suppress("UNCHECKED_CAST")
            val files = runCatching { e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File> }.getOrDefault(emptyList())
            e.dropComplete(files.isNotEmpty())
            if (files.isNotEmpty()) java.awt.EventQueue.invokeLater { app.onDrop(files) }
        }
    }
}

/** The window and taskbar icon (same picture as the installers' icon). */
private fun appIcon(): Painter? = runCatching {
    val bytes = IconAnchor::class.java.classLoader.getResourceAsStream("raceride.png")!!.use { it.readBytes() }
    BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
}.getOrNull()

/** Anchor for resource lookup. */
private object IconAnchor
