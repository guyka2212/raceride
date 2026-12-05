package com.raceride.desktop.ui.map

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.tan

/** Web Mercator, as used by OSM tiles. World coordinates are 0..1 in both axes (y grows southwards). */
object Mercator {
    const val TILE = 256.0
    const val MAX_ZOOM = 19.0
    const val MIN_ZOOM = 2.0

    fun x(lon: Double): Double = (lon + 180.0) / 360.0
    fun y(lat: Double): Double {
        val r = lat.coerceIn(-85.0511, 85.0511) * PI / 180
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }

    fun worldPx(zoom: Double): Double = TILE * 2.0.pow(zoom)

    /** Metres per screen pixel at a latitude, for the scale bar. */
    fun metersPerPixel(lat: Double, zoom: Double): Double = 40_075_016.686 * cos(lat * PI / 180) / worldPx(zoom)

    /** Zoom that fits a world-coordinate box into a view of [w] x [h] pixels with a margin. */
    fun fitZoom(dx: Double, dy: Double, w: Float, h: Float, margin: Double = 0.82): Double {
        if (w <= 0 || h <= 0) return 15.0
        val zx = if (dx > 0) log2(w * margin / (dx * TILE)) else MAX_ZOOM
        val zy = if (dy > 0) log2(h * margin / (dy * TILE)) else MAX_ZOOM
        return minOf(zx, zy, 18.0).coerceAtLeast(MIN_ZOOM)
    }
}

/** Track points in world coordinates, decimated for drawing (about 10 per second of driving). */
class ProjectedTrack(val wx: DoubleArray, val wy: DoubleArray, val index: IntArray, val speed: FloatArray) {
    val size get() = wx.size
    val minX = wx.minOrNull() ?: 0.5
    val maxX = wx.maxOrNull() ?: 0.5
    val minY = wy.minOrNull() ?: 0.5
    val maxY = wy.maxOrNull() ?: 0.5

    companion object {
        fun of(lat: DoubleArray, lon: DoubleArray, speed: FloatArray, stride: Int): ProjectedTrack {
            val keep = (lat.indices step stride).filter { !lat[it].isNaN() && !lon[it].isNaN() }
            return ProjectedTrack(
                DoubleArray(keep.size) { Mercator.x(lon[keep[it]]) },
                DoubleArray(keep.size) { Mercator.y(lat[keep[it]]) },
                keep.toIntArray(),
                FloatArray(keep.size) { speed[keep[it]] },
            )
        }
    }
}
