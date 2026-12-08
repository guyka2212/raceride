package com.raceride.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors

/**
 * Rounded dark panel used for every block of content. With [pngName], hovering shows a "Save PNG"
 * button that saves the panel as it looks on screen.
 */
@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, pngName: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (pngName == null) {
        Column(
            modifier.clip(RoundedCornerShape(14.dp)).background(RaceColors.Surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (title != null) SectionLabel(title)
            content()
        }
        return
    }
    val layer = rememberGraphicsLayer()
    val saver = LocalFileSaver.current
    val prefix = LocalExportPrefix.current
    val scope = rememberCoroutineScope()
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var capturing by remember { mutableStateOf(false) }
    Column(
        modifier
            .hoverable(hover)
            .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }
            .clip(RoundedCornerShape(14.dp)).background(RaceColors.Surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (title != null) SectionLabel(title)
            Spacer(Modifier.weight(1f))
            if (saver != null && hovered && !capturing) {
                Text(
                    "Save PNG", color = RaceColors.Muted, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                        val target = saver.chooseTarget("Save chart as PNG", "$prefix - $pngName", "png") ?: return@clickable
                        scope.launch {
                            capturing = true
                            withFrameNanos { } // redraw once without the button
                            withFrameNanos { }
                            val image = runCatching { layer.toImageBitmap() }
                            capturing = false
                            image.mapCatching { savePng(it, target) }
                                .onSuccess { saver.notify("Saved ${target.name}") }
                                .onFailure { saver.notify("Could not save the PNG: ${it.message}") }
                        }
                    }.background(RaceColors.Background).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        content()
    }
}

/** Start of suggested export file names, e.g. the session's name. */
val LocalExportPrefix = staticCompositionLocalOf { "RaceRide" }

@Composable
fun SectionLabel(text: String, color: Color = RaceColors.Muted) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
}

/** A labelled number: small caps label over a large value. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = RaceColors.Text, valueStyle: TextStyle = NumberStyle.copy(fontSize = 26.sp)) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionLabel(label)
        Text(value, style = valueStyle, color = valueColor)
    }
}

/** Small coloured tag, e.g. "simulated" or "damaged". */
@Composable
fun Tag(text: String, color: Color) {
    Text(
        text, color = color, style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
