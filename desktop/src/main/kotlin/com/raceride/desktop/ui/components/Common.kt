package com.raceride.desktop.ui.components

import androidx.compose.foundation.background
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

/** Rounded dark panel used for every block of content. */
@Composable
fun Panel(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(RaceColors.Surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title != null) SectionLabel(title)
        content()
    }
}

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
