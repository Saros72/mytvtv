package com.saros.mytv.tv

import kotlin.math.abs
import kotlin.math.roundToInt

private const val FRAMES = 500          // 10 s při 50 fps, 20 s při 25 fps
private const val MIN_FRAMES = 25
private const val JUMP_US = 2_000_000L

/**
 * Skutečný datový tok a počet snímků, spočítané ze snímků, které jdou do dekodéru.
 * Měří jen při otevřeném panelu s informacemi o streamu.
 */
class VideoMeter {
    @Volatile private var on = false
    private val times = LongArray(FRAMES)
    private val sizes = IntArray(FRAMES)
    private var count = 0

    @Synchronized fun start() {
        count = 0
        on = true
    }

    fun stop() { on = false }

    /** Jiný kanál. */
    @Synchronized fun reset() { count = 0 }

    /** Volá přehrávač ve svém vlákně pro každý snímek. */
    fun add(timeUs: Long, size: Int) { if (on) store(timeUs, size) }

    @Synchronized private fun store(timeUs: Long, size: Int) {
        if (count > 0 && abs(timeUs - times[(count - 1) % FRAMES]) > JUMP_US) count = 0     // posun v záznamu
        times[count % FRAMES] = timeUs
        sizes[count % FRAMES] = size
        count++
    }

    /** Datový tok obrazu (b/s) a snímky za sekundu, null = zatím málo snímků. */
    @Synchronized fun read(): Pair<Int, Int>? {
        val n = minOf(count, FRAMES)
        if (n < MIN_FRAMES) return null
        val t = times.copyOf(n).apply { sort() }        // snímky nechodí v pořadí, ve kterém se zobrazují
        val steps = (1 until n).map { t[it] - t[it - 1] }.filter { it > 0 }.sorted()
        if (steps.isEmpty()) return null
        val step = steps[steps.size / 2]
        val bits = (0 until n).sumOf { sizes[it].toLong() } * 8
        return (bits * 1_000_000 / (t[n - 1] - t[0] + step)).toInt() to (1_000_000f / step).roundToInt()
    }
}
