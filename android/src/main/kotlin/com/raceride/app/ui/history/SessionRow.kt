package com.raceride.app.ui.history

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raceride.app.domain.SessionInfo
import com.raceride.app.domain.VehicleType
import com.raceride.app.ui.components.VehicleIcon
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.theme.NumberStyle
import com.raceride.app.ui.theme.RaceColors

@Composable
fun SessionRow(s: SessionInfo, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            val accent = if (s.type == VehicleType.KARTING) RaceColors.Orange else RaceColors.Cyan
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                VehicleIcon(s.type, accent, size = 36.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.displayName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Fmt.dateTime(s.startEpochMs, s.timeZone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(Fmt.duration(s.durationNs), style = NumberStyle.copy(fontWeight = FontWeight.SemiBold))
                    s.distanceM?.let { Text(Fmt.distance(it), style = NumberStyle.copy(fontWeight = FontWeight.SemiBold)) }
                    s.maxSpeedMps?.let { Text(Fmt.speed(it), style = NumberStyle.copy(fontWeight = FontWeight.SemiBold), color = accent) }
                }
                val flags = listOfNotNull(
                    "simulated".takeIf { s.simulated },
                    "recovered".takeIf { s.damaged },
                    "not finished".takeIf { !s.finalized },
                )
                if (flags.isNotEmpty()) Text(flags.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = RaceColors.Amber)
            }
            trailing?.invoke()
        }
    }
}
