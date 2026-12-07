package com.raceride.desktop.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.raceride.desktop.data.TileCache
import com.raceride.desktop.data.TileKey
import com.raceride.desktop.ui.charts.SpeedColors
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionTimeline
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow

private const val COLOR_BUCKETS = 24

/**
 * Map with the driving line coloured by speed and a marker at [positionNs].
 * Drag to pan, scroll to zoom, click the line to jump there. Without tiles (switched off or offline)
 * it is a plain line plot on a dark grid.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TrackMap(
    timeline: SessionTimeline,
    maxSpeedMps: Double,
    positionNs: () -> Long,
    onSeek: (Long) -> Unit,
    tiles: TileCache?,
    modifier: Modifier = Modifier,
    overlay: MapOverlay = MapOverlay(),
    /** When set, a click picks the nearest point of the line (timeline index) instead of seeking. */
    onPick: ((Int) -> Unit)? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    val pick by rememberUpdatedState(onPick)
    val seek by rememberUpdatedState(onSeek)
    val track = remember(timeline) { ProjectedTrack.of(timeline.lat, timeline.lon, timeline.speedMps, stride = 5) }
    val vp = remember(timeline) { MapViewport() }
    val tileVersion = tiles?.version?.collectAsState()
    val offline = tiles?.offline?.collectAsState()

    LaunchedEffect(vp.size, track) { if (!vp.fitted) vp.fit(track) }

    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF111317))) {
        // Base layer: tiles + line. Does not read the playback position, so it is not redrawn every frame.
        Canvas(
            Modifier.fillMaxSize()
                .onSizeChanged { vp.size = it.toSize() }
                .pointerInput(vp) { detectDragGestures { change, drag -> change.consume(); vp.pan(drag.x, drag.y) } }
                .pointerInput(vp, track) {
                    detectTapGestures(
                        onTap = { p ->
                            val picker = pick
                            if (picker != null) nearestIndex(track, vp, p, maxPx = 40f)?.let(picker)
                            else nearestIndex(track, vp, p)?.let { seek(timeline.timeNs(it)) }
                        },
                        onDoubleTap = { p -> vp.zoomBy(1.0, p) },
                    )
                }
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val c = e.changes.first()
                    vp.zoomBy(-c.scrollDelta.y * 0.5, c.position)
                },
        ) {
            tileVersion?.value // redraw when a tile arrives
            if (tiles != null) drawTiles(vp, tiles) else drawGrid()
            drawRect(Color.Black.copy(alpha = if (tiles != null) 0.42f else 0f))
            drawTrack(track, vp, maxSpeedMps)
        }
        if (!overlay.isEmpty) Canvas(Modifier.fillMaxSize()) {
            vp.centerX; vp.centerY; vp.zoom // redraw on pan and zoom
            drawOverlay(overlay, vp, textMeasurer)
        }
        // Marker layer: cheap, redrawn every frame during playback.
        Canvas(Modifier.fillMaxSize()) {
            val t = positionNs()
            val lat = timeline.interpolate(timeline.lat, t)
            val lon = timeline.interpolate(timeline.lon, t)
            if (!lat.isNaN() && !lon.isNaN()) {
                val p = vp.toScreen(Mercator.x(lon), Mercator.y(lat))
                drawCircle(Color.White.copy(alpha = 0.25f), 14f, p)
                drawCircle(Color.White, 7.5f, p)
                drawCircle(RaceColors.Orange, 5f, p)
            }
        }

        Legend(maxSpeedMps, Modifier.align(Alignment.BottomStart).padding(12.dp))
        val note = when {
            tiles == null -> "Plain view · map tiles off"
            offline?.value == true -> "Offline · showing cached tiles only"
            else -> "© OpenStreetMap contributors"
        }
        Text(note, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f),
            modifier = Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 2.dp))
        if (track.size == 0) Text("No GPS position in this session", color = RaceColors.Muted, modifier = Modifier.align(Alignment.Center))
        MapButtons(onFit = { vp.fit(track) }, onZoom = { vp.zoomBy(it, Offset(vp.size.width / 2, vp.size.height / 2)) }, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
    }
}

private fun nearestIndex(track: ProjectedTrack, vp: MapViewport, p: Offset, maxPx: Float = 24f): Int? {
    var best = -1; var bestD = Float.MAX_VALUE
    for (i in 0 until track.size) {
        val s = vp.toScreen(track.wx[i], track.wy[i])
        val d = hypot(s.x - p.x, s.y - p.y)
        if (d < bestD) { bestD = d; best = i }
    }
    return if (best >= 0 && bestD <= maxPx) track.index[best] else null
}

private fun DrawScope.drawTiles(vp: MapViewport, tiles: TileCache) {
    val z = vp.tileZoom()
    val n = 2.0.pow(z).toInt()
    val ts = vp.tileScreenSize(z)
    val x0 = floor(vp.toWorldX(0f) * n).toInt(); val x1 = floor(vp.toWorldX(size.width) * n).toInt()
    val y0 = floor(vp.toWorldY(0f) * n).toInt().coerceAtLeast(0); val y1 = floor(vp.toWorldY(size.height) * n).toInt().coerceAtMost(n - 1)
    val tsPx = kotlin.math.ceil(ts).toInt() + 1
    for (ty in y0..y1) for (tx in x0..x1) {
        val img = tiles.get(TileKey(z, Math.floorMod(tx, n), ty)) ?: continue
        val o = vp.toScreen(tx.toDouble() / n, ty.toDouble() / n)
        drawImage(img, dstOffset = IntOffset(o.x.toInt(), o.y.toInt()), dstSize = IntSize(tsPx, tsPx))
    }
}

private fun DrawScope.drawGrid() {
    val step = 64f
    val c = Color.White.copy(alpha = 0.05f)
    var x = 0f
    while (x < size.width) { drawLine(c, Offset(x, 0f), Offset(x, size.height)); x += step }
    var y = 0f
    while (y < size.height) { drawLine(c, Offset(0f, y), Offset(size.width, y)); y += step }
}

/** Groups consecutive segments by colour bucket into a few paths, skipping points closer than 1.5 px. */
private fun DrawScope.drawTrack(track: ProjectedTrack, vp: MapViewport, maxSpeed: Double) {
    if (track.size < 2) return
    val paths = Array(COLOR_BUCKETS) { Path() }
    var last = vp.toScreen(track.wx[0], track.wy[0])
    for (i in 1 until track.size) {
        val p = vp.toScreen(track.wx[i], track.wy[i])
        if (hypot(p.x - last.x, p.y - last.y) < 1.5f && i != track.size - 1) continue
        val gapIdx = track.index[i] - track.index[i - 1]
        if (gapIdx <= 25) { // no line across GPS gaps
            val f = if (maxSpeed > 0) (track.speed[i] / maxSpeed).toFloat() else 0f
            val b = (f * (COLOR_BUCKETS - 1)).toInt().coerceIn(0, COLOR_BUCKETS - 1)
            paths[b].moveTo(last.x, last.y); paths[b].lineTo(p.x, p.y)
        }
        last = p
    }
    val outline = Stroke(width = 6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val line = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    paths.forEach { drawPath(it, Color.Black.copy(alpha = 0.55f), style = outline) }
    paths.forEachIndexed { b, path -> drawPath(path, SpeedColors.at(b / (COLOR_BUCKETS - 1f)), style = line) }
}

@Composable
private fun Legend(maxSpeed: Double, modifier: Modifier) {
    Column(modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.width(150.dp).height(6.dp).background(SpeedColors.legend(), RoundedCornerShape(3.dp)))
        Row(Modifier.width(150.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.labelSmall, color = Color.White)
            Text(Fmt.speed(maxSpeed), style = MaterialTheme.typography.labelSmall, color = Color.White)
        }
    }
}
