package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.ui.player.smooth.Environment
import com.lagradost.cloudstream3.ui.player.smooth.FramePacer
import com.lagradost.cloudstream3.ui.player.smooth.Level
import com.lagradost.cloudstream3.ui.player.smooth.Watchdog
import com.lagradost.cloudstream3.ui.player.smooth.ceiling
import com.lagradost.cloudstream3.ui.player.smooth.tierFor
import org.junit.Assert.assertEquals
import org.junit.Test

class QualityPolicyTest {
    @Test
    fun tierStopsAtFirstFailingLevel() {
        assertEquals(0, tierFor(emptyList()))
        assertEquals(0, tierFor(listOf(40f)))
        assertEquals(2, tierFor(listOf(8f, 20f, 31f)))
        assertEquals(3, tierFor(listOf(5f, 10f, 18f)))
    }

    @Test
    fun heatAndBatteryLowerTheCeiling() {
        assertEquals(Level.QUALITY, ceiling(Environment(thermal = 1), true, true))
        assertEquals(Level.BALANCED, ceiling(Environment(thermal = 2), true, true))
        assertEquals(Level.OFF, ceiling(Environment(thermal = 4), true, true))
        assertEquals(Level.QUALITY, ceiling(Environment(thermal = 4), false, true))
        assertEquals(Level.LITE, ceiling(Environment(powerSave = true), true, true))
        assertEquals(Level.QUALITY, ceiling(Environment(powerSave = true), true, false))
    }

    @Test
    fun watchdogStepsDownToOffAndRecoversWithBackoff() {
        val dog = Watchdog(downAfter = 3, upAfter = 10)
        fun run(bad: Boolean, seconds: Int) = repeat(seconds) { dog.tick(bad, 3) }
        run(true, 2)
        run(false, 1) // satu detik lancar mereset hitungan
        run(true, 2)
        assertEquals(Level.QUALITY, dog.level(Level.QUALITY, Level.QUALITY))
        run(true, 7)
        assertEquals(Level.OFF, dog.level(Level.QUALITY, Level.QUALITY))
        run(false, 10)
        assertEquals(Level.LITE, dog.level(Level.QUALITY, Level.QUALITY))
        run(true, 3) // langsung buruk lagi: jeda naik jadi dua kali
        run(false, 19)
        assertEquals(Level.OFF, dog.level(Level.QUALITY, Level.QUALITY))
        run(false, 1)
        assertEquals(Level.LITE, dog.level(Level.QUALITY, Level.QUALITY))
    }

    @Test
    fun pacerHitsTargetRateOnFasterScreen() {
        val period = 16_666_667L
        for (fps in listOf(48, 60)) {
            val pacer = FramePacer()
            val drawn = (1..600).count { pacer.due(it * period, period, fps) }
            assertEquals(fps * 10.0, drawn.toDouble(), 3.0)
        }
    }
}
