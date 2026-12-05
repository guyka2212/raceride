package com.raceride.desktop.ui.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.pow

/** Where the map is looking. Pixel <-> world conversion for the current view size. */
class MapViewport {
    var centerX by mutableDoubleStateOf(0.5)
    var centerY by mutableDoubleStateOf(0.5)
    var zoom by mutableDoubleStateOf(15.0)
    var size by mutableStateOf(Size.Zero)
    var fitted by mutableStateOf(false)

    private val scale get() = Mercator.worldPx(zoom)

    fun toScreen(wx: Double, wy: Double): Offset =
        Offset(((wx - centerX) * scale + size.width / 2).toFloat(), ((wy - centerY) * scale + size.height / 2).toFloat())

    fun toWorldX(px: Float) = centerX + (px - size.width / 2) / scale
    fun toWorldY(py: Float) = centerY + (py - size.height / 2) / scale

    fun fit(track: ProjectedTrack) {
        if (size.width <= 0f || track.size == 0) return
        centerX = (track.minX + track.maxX) / 2
        centerY = (track.minY + track.maxY) / 2
        zoom = Mercator.fitZoom(track.maxX - track.minX, track.maxY - track.minY, size.width, size.height)
        fitted = true
    }

    fun pan(dx: Float, dy: Float) {
        centerX -= dx / scale
        centerY -= dy / scale
    }

    /** Zoom by [factor] (in zoom levels) keeping the world point under [anchor] fixed on screen. */
    fun zoomBy(factor: Double, anchor: Offset) {
        val wx = toWorldX(anchor.x); val wy = toWorldY(anchor.y)
        zoom = (zoom + factor).coerceIn(Mercator.MIN_ZOOM, Mercator.MAX_ZOOM)
        centerX = wx - (anchor.x - size.width / 2) / scale
        centerY = wy - (anchor.y - size.height / 2) / scale
    }

    /** Integer tile zoom to fetch and how big each tile is drawn at the current fractional zoom. */
    fun tileZoom(): Int = kotlin.math.round(zoom).toInt().coerceIn(0, Mercator.MAX_ZOOM.toInt())
    fun tileScreenSize(z: Int): Double = Mercator.TILE * 2.0.pow(zoom - z)
}
