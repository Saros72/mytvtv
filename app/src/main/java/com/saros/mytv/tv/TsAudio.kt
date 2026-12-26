package com.saros.mytv.tv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractorInput
import androidx.media3.extractor.text.SubtitleParser

/*
 * Media3 vezme z HLS v TS jen jednu zvukovou stopu a ostatní zahodí. Stopy se proto čtou z tabulky programu (PMT)
 * ve streamu, a když uživatel vybral jinou než výchozí, ostatní se v tabulce skryjí.
 */

private const val PACKET = 188
private const val PACKETS_TO_CHECK = 400
private const val HIDDEN = 0x7E         // typ, který přehrávač nezná a přeskočí

/** Zvuková stopa z PMT. [id] zůstává stejné i po novém spuštění kanálu. */
data class TsAudio(val id: String, val language: String?, val described: Boolean, val codec: String)

/** Hlídá tabulku v jednom streamu. [wanted] = id zvolené stopy, [onFound] dostane stopy a pořadí hrané (vlákno načítání). */
class TsAudioFilter(private val wanted: String?, private val onFound: (List<TsAudio>, Int) -> Unit) {
    private var pmtPid = -1
    private var reported: Pair<List<TsAudio>, Int>? = null
    private var section: IntArray? = null       // kde v bufferu leží bajty rozečtené tabulky
    private var filled = 0

    /** Projde celé pakety v [data] od [from] do [to]. Vrací false, když tabulka pokračuje v dalším paketu. */
    fun packets(data: ByteArray, from: Int, to: Int): Boolean {
        var i = from
        while (i + PACKET <= to) {
            packet(data, i)
            i += PACKET
        }
        return section == null
    }

    fun reset() { section = null }

    private fun packet(d: ByteArray, i: Int) {
        fun at(p: Int) = d[p].toInt() and 0xFF
        if (at(i) != 0x47) return
        val pid = (at(i + 1) and 0x1F shl 8) or at(i + 2)
        if (pid != 0 && pid != pmtPid) return
        val start = at(i + 1) and 0x40 != 0
        val control = at(i + 3) shr 4 and 3
        if (control and 1 == 0) return
        val end = i + PACKET
        var p = i + 4 + if (control and 2 != 0) 1 + at(i + 4) else 0
        if (p >= end) return
        if (start) p += 1 + at(p)
        if (pid == 0) {
            // PAT: první program, 0 je síťová informace
            if (!start) return
            var q = p + 8
            while (q + 4 <= end && q < p + 3 + ((at(p + 1) and 0x0F shl 8) or at(p + 2)) - 4) {
                if (at(q) or at(q + 1) != 0) { pmtPid = (at(q + 2) and 0x1F shl 8) or at(q + 3); return }
                q += 4
            }
            return
        }
        if (start) {
            if (p + 3 > end || at(p) != 2) return
            section = IntArray(((at(p + 1) and 0x0F shl 8) or at(p + 2)) + 3)
            filled = 0
        }
        val s = section ?: return
        while (p < end && filled < s.size) s[filled++] = p++
        if (filled == s.size) {
            section = null
            table(d, s)
        }
    }

    private class Entry(val at: Int, val type: Int, val pid: Int, val language: String?, val described: Boolean)

    private fun table(d: ByteArray, where: IntArray) {
        val s = ByteArray(where.size) { d[where[it]] }
        if (s.size < 16 || crc(s, s.size) != 0) return
        val audio = entries(s).filter { it.type in CODECS }
        if (audio.size < 2) return
        // stopy se stejným popisem se rozliší pořadím
        val names = audio.map { "${it.language}|${it.described}|${it.type}" }
        val ids = names.mapIndexed { n, name -> "ts $name#${names.take(n).count { it == name }}" }
        // bez volby bere přehrávač nejnižší typ a v něm nejnižší PID
        val default = audio.indices.minWith(compareBy({ audio[it].type }, { audio[it].pid }))
        val active = ids.indexOf(wanted).takeIf { it >= 0 } ?: default
        val found = audio.mapIndexed { n, e -> TsAudio(ids[n], e.language, e.described, CODECS.getValue(e.type)) } to active
        if (found != reported) {
            reported = found
            onFound(found.first, active)
        }
        if (active == default) return
        audio.forEachIndexed { n, e -> if (n != active) s[e.at] = HIDDEN.toByte() }
        val sum = crc(s, s.size - 4)
        for (n in 0..3) s[s.size - 4 + n] = (sum ushr (24 - 8 * n)).toByte()
        for (n in s.indices) d[where[n]] = s[n]
    }

    private fun entries(s: ByteArray): List<Entry> {
        fun at(p: Int) = s[p].toInt() and 0xFF
        fun length(p: Int) = (at(p) and 0x0F shl 8) or at(p + 1)
        val out = ArrayList<Entry>()
        var p = 12 + length(10)
        while (p + 5 <= s.size - 4) {
            val end = p + 5 + length(p + 3)
            if (end > s.size - 4) break
            var type = at(p)
            var fromTags = -1
            var language: String? = null
            var described = false
            var q = p + 5
            while (q + 2 <= end && q + 2 + at(q + 1) <= end) {
                val size = at(q + 1)
                when (at(q)) {
                    0x05 -> if (size >= 4) when (String(s, q + 2, 4, Charsets.ISO_8859_1)) {
                        "AC-3" -> fromTags = 0x81
                        "EAC3" -> fromTags = 0x87
                        "AC-4" -> fromTags = 0xAC
                    }
                    0x0A -> if (size >= 4) {
                        language = String(s, q + 2, 3, Charsets.ISO_8859_1).trim().lowercase()
                        described = at(q + 5) == 3
                    }
                    0x6A -> fromTags = 0x81
                    0x7A -> fromTags = 0x87
                    0x7B -> fromTags = 0x8A
                    0x7F -> if (size >= 1 && at(q + 2) == 0x15) fromTags = 0xAC
                }
                q += 2 + size
            }
            if (type == 0x05 || type == 0x06) type = fromTags
            out += Entry(p, type, (at(p + 1) and 0x1F shl 8) or at(p + 2), language, described)
            p = end
        }
        return out
    }

    private companion object {
        val CODECS = mapOf(
            0x03 to "MPEG", 0x04 to "MPEG", 0x0F to "AAC", 0x11 to "AAC", 0x2D to "MPEG-H",
            0x81 to "AC-3", 0x87 to "E-AC-3", 0x8A to "DTS", 0xAC to "AC-4"
        )

        /** CRC-32/MPEG-2, přes celou tabulku i s jejím součtem vyjde 0. */
        fun crc(s: ByteArray, size: Int): Int {
            var c = -1
            for (i in 0 until size) {
                c = c xor (s[i].toInt() shl 24)
                repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 }
            }
            return c
        }
    }
}

/** Čte po celých paketech a pouští je přes [filter]. Co není TS, projde beze změny. */
private class TsInput(private val source: ExtractorInput, private val filter: TsAudioFilter) : ForwardingExtractorInput(source) {
    private var ts = source.position % PACKET == 0L

    init { filter.reset() }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length < PACKET) ts = false
        if (!ts) return source.read(buffer, offset, length)
        val room = length / PACKET * PACKET
        var n = source.read(buffer, offset, room)
        if (n == C.RESULT_END_OF_INPUT) return n
        ts = buffer[offset].toInt() == 0x47
        if (!ts) return n
        n = fill(buffer, offset, n)
        var done = 0
        while (!filter.packets(buffer, offset + done, offset + n) && n % PACKET == 0 && n + PACKET <= room) {
            done = n
            val more = source.read(buffer, offset + n, PACKET)
            if (more == C.RESULT_END_OF_INPUT) break
            n = fill(buffer, offset, n + more)
        }
        filter.reset()      // zbytek tabulky už by ležel v jiném bufferu
        return n
    }

    private fun fill(buffer: ByteArray, offset: Int, from: Int): Int {
        var n = from
        while (n % PACKET != 0) {
            val more = source.read(buffer, offset + n, PACKET - n % PACKET)
            if (more == C.RESULT_END_OF_INPUT) break
            n += more
        }
        return n
    }
}

private class TsChunkExtractor(
    private val inner: HlsMediaChunkExtractor,
    private val newFilter: () -> TsAudioFilter
) : HlsMediaChunkExtractor {
    private val filter = newFilter()
    private var source: ExtractorInput? = null
    private var input: ExtractorInput? = null

    override fun init(extractorOutput: ExtractorOutput) = inner.init(extractorOutput)

    override fun read(extractorInput: ExtractorInput): Boolean {
        if (extractorInput !== source) {
            source = extractorInput
            input = TsInput(extractorInput, filter)
        }
        return inner.read(input!!)
    }

    override fun isPackedAudioExtractor(): Boolean = inner.isPackedAudioExtractor
    override fun isReusable(): Boolean = inner.isReusable
    override fun recreate(): HlsMediaChunkExtractor = TsChunkExtractor(inner.recreate(), newFilter)
    override fun onTruncatedSegmentParsed() = inner.onTruncatedSegmentParsed()
}

/**
 * Obalí čtení HLS segmentů filtrem zvukových stop. Streamy, které u H.264 neoznačují začátky snímků, čte [loose],
 * ostatní [standard]. Kdyby je četl [loose], dostal by dekodér každý snímek rozsekaný na kusy.
 */
class TsAudioExtractorFactory(
    private val standard: HlsExtractorFactory,
    private val loose: HlsExtractorFactory,
    private val newFilter: () -> TsAudioFilter
) : HlsExtractorFactory {
    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId
    ): HlsMediaChunkExtractor {
        val inner = if (framesMarked(sniffingExtractorInput)) standard else loose
        return TsChunkExtractor(
            inner.createExtractor(uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId),
            newFilter
        )
    }

    /** Začíná první obrazový snímek značkou (AUD)? Jen nahlíží, čtení začne znovu od začátku. */
    private fun framesMarked(input: ExtractorInput): Boolean {
        val p = ByteArray(PACKET)
        try {
            for (n in 0 until PACKETS_TO_CHECK) {
                var size = 0
                while (size < PACKET) {
                    val more = input.peek(p, size, PACKET - size)
                    if (more == C.RESULT_END_OF_INPUT) return false
                    size += more
                }
                if (p[0].toInt() != 0x47) return false      // není TS, na volbě nezáleží
                firstNal(p)?.let { return it == 9 }
            }
            return false
        } finally {
            input.resetPeekPosition()
        }
    }

    /** Typ první H.264 jednotky, pokud v paketu začíná obraz. */
    private fun firstNal(p: ByteArray): Int? {
        fun at(i: Int) = p[i].toInt() and 0xFF
        if (at(1) and 0x40 == 0 || at(3) and 0x10 == 0) return null
        val pes = 4 + if (at(3) and 0x20 != 0) 1 + at(4) else 0
        if (pes + 9 > PACKET || at(pes) != 0 || at(pes + 1) != 0 || at(pes + 2) != 1 || at(pes + 3) and 0xF0 != 0xE0) return null
        for (i in pes + 9 + at(pes + 8) until PACKET - 3)
            if (at(i) == 0 && at(i + 1) == 0 && at(i + 2) == 1) return at(i + 3) and 0x1F
        return null
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): HlsExtractorFactory {
        standard.setSubtitleParserFactory(subtitleParserFactory)
        loose.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    override fun experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction: Boolean): HlsExtractorFactory {
        standard.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction)
        loose.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction)
        return this
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies: Int): HlsExtractorFactory {
        standard.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        loose.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        return this
    }

    override fun getOutputTextFormat(sourceFormat: Format): Format = standard.getOutputTextFormat(sourceFormat)
}
