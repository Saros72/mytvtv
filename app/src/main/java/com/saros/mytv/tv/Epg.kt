package com.saros.mytv.tv

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/** Časy jsou unixové sekundy. */
data class Programme(val start: Long, val end: Long, val title: String, val desc: String)

/** Klíč je tvg-id malými písmeny. */
typealias Epg = Map<String, List<Programme>>

/** Čte XMLTV (i .gz) po částech, nechá si jen kanály [wanted] a pořady mezi [from] a [to]. */
fun parseXmltv(file: File, wanted: Set<String>, from: Long, to: Long): Epg {
    val out = HashMap<String, ArrayList<Programme>>()
    val handler = object : DefaultHandler() {
        var id: String? = null
        var start = 0L
        var end = 0L
        var title = ""
        var desc = ""
        val text = StringBuilder()
        var reading = false

        override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
            when (nameOf(localName, qName)) {
                "programme" -> {
                    val ch = a.getValue("channel")?.trim()?.lowercase()
                    start = xmltvTime(a.getValue("start"))
                    end = xmltvTime(a.getValue("stop"))
                    id = ch?.takeIf { it in wanted && start in 1 until to && (end == 0L || end > from) }
                    title = ""
                    desc = ""
                }
                "title", "desc" -> { reading = id != null; text.setLength(0) }
            }
        }

        override fun characters(ch: CharArray, s: Int, length: Int) {
            if (reading) text.append(ch, s, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (nameOf(localName, qName)) {
                "title" -> if (reading && title.isEmpty()) title = text.trim().toString().take(300)
                "desc" -> if (reading && desc.isEmpty()) desc = text.trim().toString().take(2000)
                "programme" -> {
                    id?.let { out.getOrPut(it) { ArrayList() }.add(Programme(start, end, title, desc)) }
                    id = null
                }
            }
            reading = false
        }

        // odkaz na xmltv.dtd se nestahuje
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
    }
    openPlain(file).use { SAXParserFactory.newInstance().newSAXParser().parse(it, handler) }
    return out.mapValues { (_, list) -> tidy(list, from) }.filterValues { it.isNotEmpty() }
}

/** Seřadí, vyhodí duplicity a doplní chybějící konec začátkem dalšího pořadu. */
private fun tidy(list: List<Programme>, from: Long): List<Programme> {
    val sorted = list.sortedBy { it.start }.distinctBy { it.start }
    return sorted.mapIndexed { i, p ->
        if (p.end > p.start) p else p.copy(end = sorted.getOrNull(i + 1)?.start ?: (p.start + 3600))
    }.filter { it.end > from }
}

private fun nameOf(localName: String?, qName: String?) = if (qName.isNullOrEmpty()) localName else qName

private fun openPlain(file: File): InputStream {
    val s = file.inputStream().buffered()
    s.mark(2)
    val gz = s.read() == 0x1f && s.read() == 0x8b
    s.reset()
    return if (gz) GZIPInputStream(s).buffered() else s
}

/** "20261225180000 +0100" -> unixové sekundy, 0 = neplatné. */
internal fun xmltvTime(value: String?): Long {
    val v = value?.trim() ?: return 0
    if (v.length < 12) return 0
    return try {
        fun n(from: Int, to: Int) = v.substring(from, to).toInt()
        val sec = if (v.length >= 14 && v[12].isDigit()) n(12, 14) else 0
        val t = LocalDateTime.of(n(0, 4), n(4, 6), n(6, 8), n(8, 10), n(10, 12), sec).toEpochSecond(ZoneOffset.UTC)
        val i = v.indexOfFirst { it == '+' || it == '-' }
        if (i < 0) return t
        val zone = v.substring(i + 1).filter { it.isDigit() }
        val offset = zone.substring(0, 2).toInt() * 3600L + zone.substring(2, 4).toInt() * 60L
        if (v[i] == '+') t - offset else t + offset
    } catch (e: Exception) {
        0
    }
}

fun saveEpg(epg: Epg, file: File) {
    val tmp = File(file.path + ".tmp")
    DataOutputStream(tmp.outputStream().buffered()).use { o ->
        o.writeInt(epg.size)
        for ((id, list) in epg) {
            o.writeUTF(id)
            o.writeInt(list.size)
            for (p in list) {
                o.writeLong(p.start); o.writeLong(p.end); o.writeUTF(p.title); o.writeUTF(p.desc)
            }
        }
    }
    tmp.renameTo(file)
}

fun readEpg(file: File): Epg = try {
    DataInputStream(file.inputStream().buffered()).use { i ->
        buildMap {
            repeat(i.readInt()) {
                val id = i.readUTF()
                put(id, List(i.readInt()) { Programme(i.readLong(), i.readLong(), i.readUTF(), i.readUTF()) })
            }
        }
    }
} catch (e: Exception) {
    emptyMap()
}
