package com.saros.mytv.tv

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.StringReader
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/** Časy jsou unixové sekundy. Popis zůstává na disku, [desc] je jeho místo v souboru (0 = nemá), čte ho readDesc. */
data class Programme(val start: Long, val end: Long, val title: String, val desc: Int)

/** Pořady podle id kanálu v XMLTV (malými písmeny) a převod zjednodušeného názvu na id. */
class Epg(val programmes: Map<String, List<Programme>>, val names: Map<String, String>) {

    /** Nejdřív podle tvg-id, potom tvg-name a nakonec podle názvu kanálu. */
    fun find(channel: Channel): List<Programme>? {
        val list = channel.epgId?.let { programmes[it.lowercase()] }
            ?: channel.epgName?.let { byName(it) }
            ?: byName(channel.title)
        val shift = (channel.epgShift * 3600).toLong()
        return if (shift == 0L) list else list?.map { it.copy(start = it.start + shift, end = it.end + shift) }
    }

    private fun byName(name: String) = names[simpleName(name)]?.let { programmes[it] }

    companion object { val EMPTY = Epg(emptyMap(), emptyMap()) }
}

private val ACCENTS = Regex("\\p{M}+")
private val DOMAIN = Regex("\\.[a-z]{2,3}$")
private val WORDS = Regex("[^a-z0-9]+")
private val IGNORED = setOf("tv", "hd", "fhd", "uhd", "sd", "hevc")

/** "Óčko Black HD" i "ÓČKO Black.cz" -> "ockoblack" */
fun simpleName(name: String): String {
    val plain = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(ACCENTS, "")
        .replace(DOMAIN, "").replace("+", " plus ").replace("&", " and ")
    val words = plain.split(WORDS).filter { it.isNotEmpty() }
    return words.filter { it !in IGNORED }.ifEmpty { words }.joinToString("")
}

/**
 * Čte XMLTV (i .gz) po částech, nechá si jen kanály z playlistu a pořady mezi [from] a [to].
 * Popisy rovnou zapisuje do [descs].
 */
private fun parseXmltv(
    file: File, ids: Set<String>, titles: Set<String>, from: Long, to: Long, descs: DataOutputStream
): Epg {
    val out = HashMap<String, ArrayList<Programme>>()
    val names = HashMap<String, HashSet<String>>()      // id -> zjednodušené názvy
    fun wanted(id: String) = id in ids || simpleName(id) in titles || names[id].orEmpty().any { it in titles }
    val handler = object : DefaultHandler() {
        var id: String? = null
        var start = 0L
        var end = 0L
        var title = ""
        var desc = ""
        val text = StringBuilder()
        var reading = false
        var channel: String? = null
        val known = HashMap<String, Boolean>()

        override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
            when (nameOf(localName, qName)) {
                "channel" -> channel = a.getValue("id")?.trim()?.lowercase()
                "display-name" -> { reading = channel != null; text.setLength(0) }
                "programme" -> {
                    val ch = a.getValue("channel")?.trim()?.lowercase()
                    start = xmltvTime(a.getValue("start"))
                    end = xmltvTime(a.getValue("stop"))
                    id = ch?.takeIf {
                        start in 1 until to && (end == 0L || end > from) && known.getOrPut(it) { wanted(it) }
                    }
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
                "display-name" -> channel?.let { names.getOrPut(it) { HashSet() } += simpleName(text.toString()) }
                "channel" -> channel = null
                "title" -> if (reading && title.isEmpty()) title = text.trim().toString().take(300)
                "desc" -> if (reading && desc.isEmpty()) desc = text.trim().toString().take(2000)
                "programme" -> {
                    id?.let { out.getOrPut(it) { ArrayList() }.add(Programme(start, end, title, writeDesc(descs, title, desc))) }
                    id = null
                }
            }
            reading = false
        }

        // odkaz na xmltv.dtd se nestahuje
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
    }
    openPlain(file).use { SAXParserFactory.newInstance().newSAXParser().parse(it, handler) }
    val programmes = out.mapValues { (_, list) -> tidy(list, from) }.filterValues { it.isNotEmpty() }
    // stejný název u více kanálů: vyhraje ten s více pořady
    val byName = HashMap<String, String>()
    for (id in programmes.keys.sortedBy { programmes.getValue(it).size }) {
        byName[simpleName(id)] = id
        names[id]?.forEach { byName[it] = id }
    }
    return Epg(programmes, byName)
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

private const val FORMAT = 0x4D545635        // při změně formátu se stará uložená data zahodí

// soubor: FORMAT, popisy, kanály s pořady a na konci (4 bajty) místo, kde kanály začínají

/**
 * Zpracuje XMLTV a uloží ho do [target]. Bez jediného pořadu zůstane v [target] původní EPG.
 * S [keepOld] se z původního EPG doplní včerejšek a kanály, které v novém chybí nebo končí dřív.
 */
fun importEpg(
    xml: File, target: File, ids: Set<String>, titles: Set<String>, from: Long, to: Long, keepOld: Boolean = false
): Epg {
    val tmp = File(target.path + ".tmp")
    val epg = DataOutputStream(tmp.outputStream().buffered()).use { o ->
        o.writeInt(FORMAT)
        var new = parseXmltv(xml, ids, titles, from, to, o)
        if (keepOld && new.programmes.isNotEmpty()) new = fillFromOld(new, target, ids, titles, from, o)
        new.also { writeChannels(o, it) }
    }
    if (epg.programmes.isEmpty()) tmp.delete() else tmp.renameTo(target)
    return epg
}

/** Z původního EPG v [file] vezme pořady před začátkem nových, a dokud má kanál co vysílat, i ty po jejich konci. */
private fun fillFromOld(new: Epg, file: File, ids: Set<String>, titles: Set<String>, from: Long, descs: DataOutputStream): Epg {
    val old = readEpg(file)
    if (old.programmes.isEmpty()) return new
    val now = System.currentTimeMillis() / 1000
    val wanted = ids + old.names.filterKeys { it in titles }.values
    val programmes = HashMap(new.programmes)
    RandomAccessFile(file, "r").use { f ->
        fun copy(p: Programme) = p.copy(desc = writeDesc(descs, p.title, readDesc(f, p)))
        for ((id, list) in old.programmes) {
            if (id !in wanted) continue
            val known = new.programmes[id].orEmpty()
            val past = if (known.isEmpty()) emptyList() else list.filter { it.end > from && it.end <= known.first().start }
            val rest = if (list.last().end <= now) emptyList()
                else list.filter { if (known.isEmpty()) it.end > from else it.start >= known.last().end }
            if (past.isNotEmpty() || rest.isNotEmpty()) programmes[id] = past.map(::copy) + known + rest.map(::copy)
        }
    }
    return Epg(programmes, old.names.filterValues { it in programmes } + new.names)
}

/** Před popisem je otisk názvu, aby se po výměně souboru neukázal popis jiného pořadu. */
private fun writeDesc(o: DataOutputStream, title: String, desc: String): Int {
    if (desc.isEmpty()) return 0
    val position = o.size()
    o.writeInt(title.hashCode())
    o.writeUTF(desc)
    return position
}

private fun writeChannels(o: DataOutputStream, epg: Epg) {
    val position = o.size()
    o.writeInt(epg.names.size)
    for ((name, id) in epg.names) { o.writeUTF(name); o.writeUTF(id) }
    o.writeInt(epg.programmes.size)
    for ((id, list) in epg.programmes) {
        o.writeUTF(id)
        o.writeInt(list.size)
        for (p in list) { o.writeLong(p.start); o.writeLong(p.end); o.writeUTF(p.title); o.writeInt(p.desc) }
    }
    o.writeInt(position)
}

fun readEpg(file: File): Epg = try {
    val position = RandomAccessFile(file, "r").use { f ->
        check(f.readInt() == FORMAT)
        f.seek(f.length() - 4)
        f.readInt()
    }
    val input = file.inputStream()
    DataInputStream(input.buffered()).use { i ->
        input.channel.position(position.toLong())
        val names = buildMap { repeat(i.readInt()) { put(i.readUTF(), i.readUTF()) } }
        val programmes = buildMap {
            repeat(i.readInt()) {
                val id = i.readUTF()
                put(id, List(i.readInt()) { Programme(i.readLong(), i.readLong(), i.readUTF(), i.readInt()) })
            }
        }
        Epg(programmes, names)
    }
} catch (e: Exception) {
    Epg.EMPTY
}

/** Popis jednoho pořadu z uloženého EPG, "" = nemá. */
fun readDesc(file: File, p: Programme): String {
    if (p.desc == 0) return ""
    return try { RandomAccessFile(file, "r").use { readDesc(it, p) } } catch (e: IOException) { "" }
}

private fun readDesc(f: RandomAccessFile, p: Programme): String {
    if (p.desc == 0) return ""
    return try {
        f.seek(p.desc.toLong())
        if (f.readInt() == p.title.hashCode()) f.readUTF() else ""
    } catch (e: IOException) {
        ""
    }
}

/** Text, který server poslal místo EPG, třeba hlášku o denním limitu. null = je to XMLTV. */
fun notXml(file: File): String? = try {
    val start = openPlain(file).reader().use { r -> buildString { while (length < 4000) append(r.read().takeIf { it >= 0 }?.toChar() ?: break) } }
    if ("<tv" in start || "<?xml" in start) null else plainText(start)
} catch (e: IOException) {
    null
}

private val HTML = Regex("<(head|script|style)[\\s\\S]*?</\\1>|<[^>]*>")

/** Text stránky bez značek, zkrácený na jednu nebo dvě řádky. */
fun plainText(s: String): String? =
    s.replace(HTML, " ").replace(Regex("\\s+"), " ").trim().take(160).ifEmpty { null }
