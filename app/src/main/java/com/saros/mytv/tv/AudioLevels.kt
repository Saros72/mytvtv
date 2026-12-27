package com.saros.mytv.tv

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

const val BANDS = 16
private const val WINDOW = 2048
private const val HOP = 1024
private const val RANGE_DB = 40f        // rozsah sloupce od nejnižšího po nejvyšší
private const val QUIET_DB = -45f       // tišší zvuk se už nezesiluje, ticho zůstane tichem

/** Hlasitost hloubek až výšek rádia. Zvuk se počítá napřed, než je slyšet, proto má každá hodnota svůj čas. */
class AudioLevels {
    private class Entry(val timeUs: Long, val bands: FloatArray)

    @Volatile var active = false            // jen u rádia, u televize se nic nepočítá

    private val entries = ArrayDeque<Entry>()
    private var positionUs = 0L
    private var positionAt = 0L

    private var rate = 0
    private var channels = 0
    private val samples = FloatArray(WINDOW)
    private var filled = 0
    private var peak = QUIET_DB
    private val re = FloatArray(WINDOW)
    private val im = FloatArray(WINDOW)
    private val shape = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
    private val cosines = FloatArray(WINDOW / 2) { cos(2 * PI * it / WINDOW).toFloat() }
    private val sines = FloatArray(WINDOW / 2) { sin(2 * PI * it / WINDOW).toFloat() }

    /** Nový formát zvuku; 0 = nejde přečíst (zvuk posílaný do zesilovače nezměněný). */
    fun format(rate: Int, channels: Int) {
        this.rate = rate
        this.channels = channels
        filled = 0
    }

    fun clear() {
        filled = 0
        peak = QUIET_DB
        synchronized(entries) { entries.clear() }
    }

    fun position(us: Long, now: Long) = synchronized(entries) {
        positionUs = us
        positionAt = now
    }

    /** Vzorky PCM 16 bit, [timeUs] je čas prvního z nich. */
    fun add(data: ByteBuffer, timeUs: Long) {
        if (!active || rate <= 0 || channels <= 0) return
        val pcm = data.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = pcm.remaining() / channels
        for (f in 0 until frames) {
            var sum = 0
            for (c in 0 until channels) sum += pcm.get()
            samples[filled++] = sum / (32768f * channels)
            if (filled == WINDOW) {
                val middle = timeUs + (f - WINDOW / 2) * 1_000_000L / rate
                val e = Entry(middle, measure())
                synchronized(entries) {
                    entries.addLast(e)
                    if (entries.size > 256) entries.removeFirst()
                }
                samples.copyInto(samples, 0, HOP, WINDOW)
                filled = WINDOW - HOP
            }
        }
    }

    /** Hodnoty 0–1 pro právě slyšený zvuk; když nic nehraje, nuly. */
    fun read(out: FloatArray, now: Long) = synchronized(entries) {
        val heard = positionUs + (now - positionAt) * 1000
        while (entries.size > 1 && entries[1].timeUs <= heard) entries.removeFirst()
        val e = entries.firstOrNull()?.takeIf { now - positionAt < 300 && heard - it.timeUs in 0..200_000 }
        if (e == null) out.fill(0f) else e.bands.copyInto(out)
    }

    private fun measure(): FloatArray {
        transform()
        val bands = FloatArray(BANDS)
        var top = QUIET_DB
        for (b in 0 until BANDS) {
            val from = max(1, (edge(b) * WINDOW / rate).toInt())
            val to = max(from + 1, (edge(b + 1) * WINDOW / rate).toInt())
            var power = 0f
            for (k in from until to.coerceAtMost(WINDOW / 2)) power += re[k] * re[k] + im[k] * im[k]
            // výšky bývají slabší, proto se směrem nahoru trochu přidává
            bands[b] = 10 * log10(power / (WINDOW * WINDOW / 16f) + 1e-12f) + b * 0.7f
            top = max(top, bands[b])
        }
        // tichá i hlasitá stanice vyplní stejnou výšku
        peak = if (top > peak) peak + (top - peak) * 0.3f else peak + (top - peak) * 0.01f
        for (b in 0 until BANDS) bands[b] = (1 + (bands[b] - peak) / RANGE_DB).coerceIn(0f, 1f).pow(1.7f)     // mocnina zvýrazní rozdíly
        return bands
    }

    /** Hranice pásem od 50 Hz do 11 kHz, každé pásmo je stejně krát širší než předchozí. */
    private fun edge(b: Int) = 50f * 220f.pow(b / BANDS.toFloat())

    /** Rychlá Fourierova transformace. */
    private fun transform() {
        var j = 0
        for (i in 0 until WINDOW) {
            re[j] = samples[i] * shape[i]
            im[j] = 0f
            var bit = WINDOW shr 1
            while (bit > 0 && j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
        }
        var half = 1
        while (half < WINDOW) {
            val step = WINDOW / (2 * half)
            for (start in 0 until WINDOW step 2 * half) for (k in 0 until half) {
                val c = cosines[k * step]
                val s = -sines[k * step]
                val a = start + k
                val b = a + half
                val x = re[b] * c - im[b] * s
                val y = re[b] * s + im[b] * c
                re[b] = re[a] - x
                im[b] = im[a] - y
                re[a] += x
                im[a] += y
            }
            half *= 2
        }
    }
}

/** Zvukový výstup beze změny, jen si z něj [levels] čte, co hraje. */
class LevelsAudioSink(sink: AudioSink, private val levels: AudioLevels) : ForwardingAudioSink(sink) {
    private var lastUs = C.TIME_UNSET

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
        val pcm = inputFormat.pcmEncoding == C.ENCODING_PCM_16BIT
        levels.format(if (pcm) inputFormat.sampleRate else 0, inputFormat.channelCount)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        // výstup si stejná data bere na víckrát, dokud v něm není místo
        if (presentationTimeUs != lastUs) {
            lastUs = presentationTimeUs
            levels.add(buffer, presentationTimeUs)
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val us = super.getCurrentPositionUs(sourceEnded)
        if (us != AudioSink.CURRENT_POSITION_NOT_SET) levels.position(us, SystemClock.elapsedRealtime())
        return us
    }

    override fun flush() {
        lastUs = C.TIME_UNSET
        levels.clear()
        super.flush()
    }
}
