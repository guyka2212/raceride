package com.raceride.desktop.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.LibraryEntry
import com.raceride.desktop.ui.components.Tag
import com.raceride.desktop.ui.components.VehicleIcon
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors

private val TypeW = 44.dp
private val DateW = 190.dp
private val NumW = 110.dp
private val ActionW = 48.dp

@Composable
fun LibraryTable(rows: List<LibraryEntry>, sort: Sort, onSort: (SortColumn) -> Unit, onOpen: (LibraryEntry) -> Unit, onDelete: (LibraryEntry) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(TypeW))
            HeaderCell("Date & time", SortColumn.DATE, sort, onSort, Modifier.width(DateW))
            HeaderCell("Session", SortColumn.SESSION, sort, onSort, Modifier.weight(1f))
            HeaderCell("Duration", SortColumn.DURATION, sort, onSort, Modifier.width(NumW), end = true)
            HeaderCell("Distance", SortColumn.DISTANCE, sort, onSort, Modifier.width(NumW), end = true)
            HeaderCell("Top speed", SortColumn.TOP_SPEED, sort, onSort, Modifier.width(NumW), end = true)
            Box(Modifier.width(ActionW))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it.path }) { e -> LibraryRow(e, { onOpen(e) }, { onDelete(e) }) }
        }
    }
}

@Composable
private fun HeaderCell(text: String, column: SortColumn, sort: Sort, onSort: (SortColumn) -> Unit, modifier: Modifier, end: Boolean = false) {
    val active = sort.column == column
    val arrow = if (!active) "" else if (sort.descending) " ↓" else " ↑"
    Text(
        text.uppercase() + arrow,
        style = MaterialTheme.typography.labelSmall,
        color = if (active) RaceColors.Orange else RaceColors.Muted,
        textAlign = if (end) androidx.compose.ui.text.style.TextAlign.End else null,
        modifier = modifier.clickable { onSort(column) }.padding(horizontal = 8.dp),
    )
}

@Composable
private fun LibraryRow(e: LibraryEntry, onOpen: () -> Unit, onDelete: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(10.dp))
            .background(if (hovered) RaceColors.SurfaceHigh else RaceColors.Surface)
            .hoverable(hover).clickable(onClick = onOpen).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(TypeW)) { VehicleIcon(e.isKarting, RaceColors.typeColor(e.isKarting), 26.dp) }
        Column(Modifier.width(DateW).padding(horizontal = 8.dp)) {
            Text(Fmt.date(e.start), style = MaterialTheme.typography.bodyMedium)
            Text(Fmt.time(e.start), style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
        }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.simulated) Tag("simulated", RaceColors.Amber)
                if (!e.finalized) Tag("recovered", RaceColors.Amber)
                if (e.damaged) Tag("damaged", RaceColors.Red)
            }
            val sub = listOfNotNull(e.vehicleName?.takeIf { it.isNotBlank() }, e.lapCount?.let { "$it laps" }).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted, maxLines = 1)
        }
        NumCell(Fmt.duration(e.durationNs))
        NumCell(Fmt.distance(e.distanceM))
        NumCell(Fmt.speed(e.maxSpeedMps), color = RaceColors.typeColor(e.isKarting))
        Box(Modifier.width(ActionW), contentAlignment = Alignment.Center) {
            if (hovered) IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = RaceColors.Muted) }
        }
    }
}

@Composable
private fun RowScope.NumCell(text: String, color: androidx.compose.ui.graphics.Color = RaceColors.Text) {
    Text(
        text, style = NumberStyle.copy(fontWeight = FontWeight.Bold), color = color,
        textAlign = androidx.compose.ui.text.style.TextAlign.End,
        modifier = Modifier.width(NumW).padding(horizontal = 8.dp),
    )
}
