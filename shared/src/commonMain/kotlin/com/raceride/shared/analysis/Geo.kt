package com.raceride.shared.analysis

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8
    const val G = 9.80665

    fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * PI / 180; val p2 = lat2 * PI / 180
        val dp = p2 - p1; val dl = (lon2 - lon1) * PI / 180
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Standard-atmosphere altitude from pressure (hPa). Good for relative heights only. */
    fun pressureAltitudeM(hPa: Double, seaLevelHPa: Double = 1013.25): Double =
        44330.0 * (1 - (hPa / seaLevelHPa).pow(1 / 5.255))
}
