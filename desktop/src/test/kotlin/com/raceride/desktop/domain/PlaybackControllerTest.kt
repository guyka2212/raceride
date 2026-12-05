package com.raceride.desktop.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackControllerTest {
    private val s = 1_000_000_000L

    @Test fun advanceScalesByRateAndStopsAtEnd() {
        val p = PlaybackController(0, 10 * s)
        p.togglePlay()
        p.selectRate(4.0)
        p.advance(s)
        assertEquals(4 * s, p.positionNs)
        p.advance(10 * s)
        assertEquals(10 * s, p.positionNs)
        assertFalse(p.playing)
    }

    @Test fun pausedClockDoesNotMove() {
        val p = PlaybackController(0, 10 * s)
        p.advance(s)
        assertEquals(0, p.positionNs)
    }

    @Test fun playAtEndRestartsFromStart() {
        val p = PlaybackController(0, 10 * s)
        p.seek(10 * s)
        p.togglePlay()
        assertTrue(p.playing)
        assertEquals(0, p.positionNs)
    }

    @Test fun seekIsClamped() {
        val p = PlaybackController(0, 10 * s)
        p.seekBy(-5 * s); assertEquals(0, p.positionNs)
        p.seek(99 * s); assertEquals(10 * s, p.positionNs)
        p.seekFraction(0.5f); assertEquals(5 * s, p.positionNs)
    }

    @Test fun rateStepsThroughTheList() {
        val p = PlaybackController(0, s)
        p.slower(); p.slower(); p.slower()
        assertEquals(0.25, p.rate)
        repeat(10) { p.faster() }
        assertEquals(16.0, p.rate)
    }
}
