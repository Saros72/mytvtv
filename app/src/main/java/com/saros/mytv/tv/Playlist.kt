package com.saros.mytv.tv

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Channel(
    val title: String,
    val uri: String,
    val group: String,
    val logo: String? = null,
    val epgId: String? = null,
    val catchupSource: String? = null
)

const val NO_GROUP = ""        // kanály bez kategorie, na obrazovce „Ostatní“

private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

/** Čte M3U po řádcích: název, group-title (nebo #EXTGRP), tvg-logo, tvg-id, catchup-source. */
fun parseM3u(lines: Sequence<String>): List<Channel> {
    val out = ArrayList<Channel>()
    var attrs = emptyMap<String, String>()
    var title = ""
    var group = ""
    for (raw in lines) {
        val line = raw.trim().removePrefix("\uFEFF")
        when {
            line.startsWith("#EXTINF", ignoreCase = true) -> {
                attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
                title = titleOf(line)
            }
            line.startsWith("#EXTGRP:", ignoreCase = true) -> group = line.substringAfter(':').trim()
            line.startsWith("#") -> {}
            "://" in line -> {
                fun attr(name: String) = attrs[name]?.takeIf { it.isNotEmpty() }
                out += Channel(
                    title = title.ifEmpty { attr("tvg-name") ?: line.substringAfterLast('/') },
                    uri = line,
                    group = attr("group-title") ?: group.ifEmpty { NO_GROUP },
                    logo = attr("tvg-logo"),
                    epgId = attr("tvg-id"),
                    catchupSource = attr("catchup-source")
                )
                attrs = emptyMap(); title = ""; group = ""
            }
        }
    }
    return out
}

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
            if (code != 200) throw IOException("HTTP $code")
            c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
            return Version(c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
        } finally {
            c.disconnect()
        }
    }
    throw IOException("too many redirects")
}
