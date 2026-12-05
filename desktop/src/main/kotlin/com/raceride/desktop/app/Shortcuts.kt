package com.raceride.desktop.app

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.raceride.desktop.ui.session.SessionLoad
import com.raceride.desktop.ui.session.SessionTab

/**
 * Replay keys: Space play/pause, ←/→ seek 5 s (Shift 1 s, Ctrl 30 s), Home/End, [ / ] playback speed,
 * Esc back to the library. Returns true when the key was handled.
 */
fun AppController.handleKey(e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val s = screen as? Screen.Session ?: return false
    if (e.key == Key.Escape) { back(); return true }
    val ready = s.vm.load as? SessionLoad.Ready ?: return false
    if (s.vm.tab != SessionTab.REPLAY) return false
    val p = ready.playback
    val step = when { e.isShiftPressed -> 1_000_000_000L; e.isCtrlPressed -> 30_000_000_000L; else -> 5_000_000_000L }
    when (e.key) {
        Key.Spacebar -> p.togglePlay()
        Key.DirectionLeft -> p.seekBy(-step)
        Key.DirectionRight -> p.seekBy(step)
        Key.MoveHome -> p.seek(p.startNs)
        Key.MoveEnd -> p.seek(p.endNs)
        Key.LeftBracket -> p.slower()
        Key.RightBracket -> p.faster()
        else -> return false
    }
    ready.window.follow(p.positionNs)
    return true
}
