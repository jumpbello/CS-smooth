package com.lagradost.cloudstream3.ui.player.smooth

import kotlin.math.min

/** Keputusan kualitas, tanpa ketergantungan Android supaya bisa diuji. */
enum class Level(val maxSide: Int, val quality: Int) {
    OFF(0, 0), LITE(960, 0), BALANCED(1280, 1), QUALITY(1920, 2)
}

/** [thermal] memakai angka PowerManager.THERMAL_STATUS_* (0 normal .. 6 mati). */
data class Environment(val thermal: Int = 0, val powerSave: Boolean = false, val lowMemory: Boolean = false)

fun ceiling(env: Environment, thermalProtection: Boolean, batteryOptimization: Boolean): Level {
    var level = Level.QUALITY
    fun cap(to: Level) {
        if (to < level) level = to
    }
    if (thermalProtection) {
        when {
            env.thermal >= 4 -> cap(Level.OFF)      // critical
            env.thermal == 3 -> cap(Level.LITE)     // severe
            env.thermal == 2 -> cap(Level.BALANCED) // moderate
        }
    }
    if (batteryOptimization && env.powerSave) cap(Level.LITE)
    if (env.lowMemory) cap(Level.LITE)
    return level
}

/** Satu frame sumber 24 fps = 41,7 ms; sisakan 40% untuk decoder dan penyusunan layar. */
const val BENCHMARK_BUDGET_MS = 25f

/** Tier 0..3 dari P95 biaya per frame sumber untuk LITE, BALANCED, QUALITY. */
fun tierFor(p95Ms: List<Float>): Int = p95Ms.takeWhile { it <= BENCHMARK_BUDGET_MS }.size.coerceAtMost(3)

/**
 * Turun satu tingkat setelah [downAfter] detik buruk berturut-turut, naik lagi setelah
 * [upAfter] detik lancar. Kalau setelah naik langsung buruk lagi, jeda naiknya dilipatgandakan.
 */
class Watchdog(private val downAfter: Int = 3, private val upAfter: Int = 30) {
    var drop = 0
        private set
    private var bad = 0
    private var good = 0
    private var wait = upAfter
    private var sinceRaise = Int.MAX_VALUE

    fun level(wanted: Level, ceiling: Level): Level =
        Level.entries[(min(wanted.ordinal, ceiling.ordinal) - drop).coerceAtLeast(0)]

    /** Panggil sekali per detik. [maxDrop] = tingkat yang masih bisa diturunkan dari permintaan. */
    fun tick(isBad: Boolean, maxDrop: Int): Boolean {
        if (sinceRaise != Int.MAX_VALUE) sinceRaise++
        if (isBad) {
            good = 0
            if (++bad < downAfter || drop >= maxDrop) return false
            bad = 0
            if (sinceRaise <= 60) wait = min(wait * 2, 240)
            sinceRaise = Int.MAX_VALUE
            drop++
            return true
        }
        bad = 0
        if (drop == 0 || ++good < wait) return false
        good = 0
        sinceRaise = 0
        drop--
        return true
    }
}

/** Memilih vsync mana yang digambar, supaya rata-ratanya tepat (mis. 48 fps di layar 60 Hz). */
class FramePacer {
    private var next = 0L

    fun due(vsyncNs: Long, periodNs: Long, fps: Int): Boolean {
        if (vsyncNs < next - periodNs / 2) return false
        val step = 1_000_000_000L / fps.coerceAtLeast(1)
        next = if (vsyncNs - next > step) vsyncNs + step else next + step
        return true
    }
}
