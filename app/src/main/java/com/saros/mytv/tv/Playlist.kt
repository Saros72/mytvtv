package com.saros.mytv.tv

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class Channel(
    val title: String,
    val uri: String,
    val group: String,
    val logo: String? = null,
    val epgId: String? = null,                      // tvg-id
    val epgName: String? = null,                    // tvg-name
    val epgShift: Double = 0.0,                     // tvg-shift (hodiny)
    val number: Int? = null,                        // tvg-chno
    val headers: Map<String, String> = emptyMap(),  // User-Agent, Referer
    val catchupSource: String? = null,
    val radio: Boolean = false,                     // radio="true"
    val pin: String? = null                         // parent-code
)

class Playlist(val channels: List<Channel>, val epgUrl: String?)

const val NO_GROUP = ""        // kanály bez kategorie, na obrazovce „Ostatní“

private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

/** Čte M3U po řádcích. Hodnoty tagů musí být v uvozovkách, neznámé tagy přeskočí. */
fun parseM3u(lines: Sequence<String>): Playlist {
    val out = ArrayList<Channel>()
    var header = emptyMap<String, String>()
    var attrs = emptyMap<String, String>()
    var headers = HashMap<String, String>()
    var title = ""
    var group = ""
    for (raw in lines) {
        val line = raw.trim().removePrefix("\uFEFF")
        when {
            line.startsWith("#EXTM3U", ignoreCase = true) -> header = attributes(line)
            line.startsWith("#EXTINF", ignoreCase = true) -> {
                attrs = attributes(line)
                title = titleOf(line)
            }
            line.startsWith("#EXTGRP:", ignoreCase = true) -> group = line.substringAfter(':').trim()
            line.startsWith("#EXTVLCOPT:", ignoreCase = true) ->
                headers.add(line.substringAfter(':').substringBefore('='), line.substringAfter('=', ""))
            line.startsWith("#") -> {}
            "://" in line -> {
                fun attr(name: String) = attrs[name]?.takeIf { it.isNotEmpty() }
                // zápis z Kodi: http://adresa|User-Agent=…&Referer=…
                val uri = line.substringBefore('|')
                for (h in line.substringAfter('|', "").split('&'))
                    headers.add(h.substringBefore('='), decode(h.substringAfter('=', "")))
                attrs.forEach { (k, v) -> headers.add(k, v) }
                out += Channel(
                    title = title.ifEmpty { attr("tvg-name") ?: uri.substringAfterLast('/') },
                    uri = uri,
                    group = attr("group-title") ?: group.ifEmpty { NO_GROUP },
                    logo = attr("tvg-logo"),
                    epgId = attr("tvg-id"),
                    epgName = attr("tvg-name"),
                    epgShift = (attr("tvg-shift") ?: header["tvg-shift"])?.toDoubleOrNull() ?: 0.0,
                    number = attr("tvg-chno")?.toIntOrNull()?.takeIf { it > 0 },
                    headers = headers,
                    catchupSource = attr("catchup-source"),
                    radio = attr("radio").equals("true", ignoreCase = true),
                    // jen číslice, jiný kód by ovladačem nešel zadat; samé nuly znamenají odemčeno
                    pin = attr("parent-code")?.takeIf { c -> c.all { it in '0'..'9' } && c.any { it != '0' } }
                )
                attrs = emptyMap(); headers = HashMap(); title = ""; group = ""
            }
        }
    }
    val epg = (header["url-tvg"] ?: header["x-tvg-url"])?.substringBefore(',')?.trim()?.takeIf { "://" in it }
    return Playlist(out, epg)
}

/** %20 a podobně; špatně zapsaná hodnota zůstane, jak je. */
private fun decode(s: String): String =
    try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (e: IllegalArgumentException) { s }

private fun attributes(line: String): Map<String, String> =
    ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }

/** http-user-agent, user-agent, http-referrer, referer… -> hlavička pro server se streamem. */
private fun HashMap<String, String>.add(name: String, value: String) {
    if (value.isEmpty()) return
    when (name.trim().lowercase().removePrefix("http-")) {
        "user-agent" -> put("User-Agent", value.trim())
        "referrer", "referer" -> put("Referer", value.trim())
        "origin" -> put("Origin", value.trim())
    }
}

/** Čísla kanálů podle tvg-chno. Kde chybí nebo se opakuje, dostane kanál další volné; bez tvg-chno 1, 2, 3… */
fun numbersOf(channels: List<Channel>): List<Int> {
    val used = HashSet<Int>()
    val own = channels.map { ch -> ch.number?.takeIf { used.add(it) } }
    var last = 0
    return own.map { n ->
        last = n ?: generateSequence(last + 1) { it + 1 }.first { used.add(it) }
        last
    }
}

private val HIDE = Regex("([?&])hide=true(&|$)")

/** S hide=true v adrese playlistu se adresa v nastavení neukazuje. Serveru se parametr neposílá. */
fun isHidden(url: String): Boolean = HIDE.containsMatchIn(url)

fun withoutHide(url: String): String = url.replace(HIDE) { if (it.groupValues[2] == "&") it.groupValues[1] else "" }

/** Kód kanálu zamyká celou jeho kategorii: kategorie -> PIN. */
fun locksOf(channels: List<Channel>): Map<String, String> = buildMap {
    for (ch in channels) if (ch.pin != null) putIfAbsent(ch.group, ch.pin)
}

private val CATCHUP = Regex("""\$?\{(\w+)(?::([\w/+-]+))?\}""")
private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")

/** Adresa záznamu: do catchup-source doplní časy pořadu. Zdroj bez adresy se připojí za adresu kanálu. */
fun catchupUrl(channel: Channel, p: Programme, now: Long): String {
    val source = channel.catchupSource.orEmpty().replace(CATCHUP) {
        val arg = it.groupValues[2]
        when (if (arg.isEmpty()) it.groupValues[1] else it.groupValues[1] + ":") {
            "utc", "start" -> p.start
            "utcend", "end" -> p.end
            "duration" -> p.end - p.start
            // zápis z Kodi, {duration:60} = v minutách, nahoru, aby nechyběl konec
            "duration:" -> arg.toLongOrNull()?.takeIf { n -> n > 0 }?.let { n -> (p.end - p.start + n - 1) / n } ?: it.value
            "local:" -> LOCAL.format(Instant.ofEpochSecond(p.start).atZone(zoneOf(arg)))        // Xtream, v pásmu serveru
            "offset" -> now - p.start
            "lutc", "now", "timestamp" -> now
            else -> it.value
        }.toString()
    }
    return if ("://" in source) source else channel.uri + source
}

private fun zoneOf(name: String): ZoneId = try { ZoneId.of(name) } catch (e: DateTimeException) { ZoneOffset.UTC }

/** Název je za první čárkou mimo uvozovky. */
private fun titleOf(line: String): String {
    var quoted = false
    line.forEachIndexed { i, c ->
        if (c == '"') quoted = !quoted
        else if (c == ',' && !quoted) return line.substring(i + 1).trim()
    }
    return ""
}

/** Značky verze souboru na serveru, podle nich se pozná, že se nezměnil. */
data class Version(val etag: String?, val modified: String?)

/**
 * Stáhne soubor; přesměrování řeší sama, systém nepřejde mezi http a https.
 * Se zadanou [known] vrátí null, když se soubor na serveru od té doby nezměnil.
 */
fun download(address: String, target: File, known: Version? = null): Version? {
    var url = URL(address)
    repeat(6) {
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = false
        known?.etag?.let { c.setRequestProperty("If-None-Match", it) }
        known?.modified?.let { c.setRequestProperty("If-Modified-Since", it) }
        try {
            val code = c.responseCode
            if (code == 304 && known != null) return null
            val location = c.getHeaderField("Location")
            if (code in 300..399 && location != null) {
                url = URL(url, location)
                return@repeat
            }
            if (code != 200) {
                val said = try { c.errorStream?.use { String(it.readBytes()) } } catch (e: IOException) { null }
                throw IOException(listOfNotNull("HTTP $code", said?.let { plainText(it) }).joinToString(": "))
            }
            c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
            return Version(c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
        } finally {
            c.disconnect()
        }
    }
    throw IOException("too many redirects")
}
