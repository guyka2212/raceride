package com.raceride.desktop.ui.sync

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.sync.ConnectionStatus
import com.raceride.desktop.ui.theme.RaceColors

/** Top bar: "Disconnected / Searching… / Connected to Pixel 8 · USB" plus the Connect button. */
@Composable
fun ConnectionChip(status: ConnectionStatus, onConnectClick: () -> Unit) {
    val (color, text, pulse) = when (status) {
        ConnectionStatus.Off -> Triple(RaceColors.Muted, "Disconnected", false)
        ConnectionStatus.Searching -> Triple(RaceColors.Muted, "Searching for phones…", true)
        is ConnectionStatus.Connecting -> Triple(RaceColors.Amber, "Connecting to ${status.name}…", true)
        is ConnectionStatus.Reconnecting -> Triple(RaceColors.Amber, "Connection lost · reconnecting to ${status.name}…", true)
        is ConnectionStatus.Connected -> Triple(RaceColors.Green, "Connected to ${status.active.name} · ${status.active.transport.label}", false)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(RaceColors.SurfaceHigh).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusDot(color, pulse)
            Text(text, style = MaterialTheme.typography.bodySmall, color = if (status is ConnectionStatus.Connected) RaceColors.Text else RaceColors.Muted)
        }
        if (status is ConnectionStatus.Connected) OutlinedButton(onClick = onConnectClick) { Text("Phone") }
        else Button(onClick = onConnectClick) { Text("Connect") }
    }
}

@Composable
private fun StatusDot(color: Color, pulse: Boolean) {
    val a = if (pulse) {
        val t = rememberInfiniteTransition()
        val v by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse))
        v
    } else 1f
    Box(Modifier.size(9.dp).alpha(a).clip(CircleShape).background(color))
}
