package com.saros.mytv.tv

import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Adresa TV v místní síti (kabel i Wi-Fi). */
fun localIp(): String? = try {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { if (it.name.startsWith("eth")) 0 else if (it.name.startsWith("wlan")) 1 else 2 }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .let { all -> all.firstOrNull { it.isSiteLocalAddress } ?: all.firstOrNull() }?.hostAddress
} catch (e: Exception) {
    null
}

/**
 * Formulář pro telefon v místní síti. Běží jen při otevřeném nastavení.
 * Bez kódu z TV nejde nic uložit a stránka neukáže ani uložené adresy.
 */
class SetupServer(
    private val text: (Int) -> String,         // texty v jazyce TV
    private val code: () -> String,
    private val newCode: () -> Unit,
    private val saved: () -> Pair<String, String>,
    private val submit: (playlist: String, epg: String) -> String?      // vrací chybu, null = v pořádku
) {
    private val socket = try { ServerSocket(8585) } catch (e: Exception) { ServerSocket(0) }
    val port: Int get() = socket.localPort
    private val wrong = AtomicInteger()

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = try { socket.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { try { client.use { serve(it) } } catch (_: Exception) { } }
            }
        }
    }

    /** Nová spojení už nepřijme, rozdělaná odpověď doběhne. */
    fun stop() = try { socket.close() } catch (_: Exception) { }

    private fun serve(client: Socket) {
        client.soTimeout = 10_000
        val input = client.getInputStream().buffered()
        val request = readLine(input).split(' ')
        if (request.size < 2) return
        var length = 0
        while (true) {
            val h = readLine(input)
            if (h.isEmpty()) break
            if (h.startsWith("Content-Length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val path = request[1].substringBefore('?')
        when {
            path != "/" -> respond(client, "404 Not Found", "")
            request[0] == "POST" && length in 1..65536 -> {
                val body = ByteArray(length)
                var n = 0
                while (n < length) { val r = input.read(body, n, length - n); if (r < 0) return; n += r }
                respond(client, "200 OK", save(parse(String(body, Charsets.ISO_8859_1))))
            }
            else -> {
                val k = parse(request[1].substringAfter('?', ""))["k"].orEmpty()
                val (p, e) = if (k == code()) saved() else "" to ""
                respond(client, "200 OK", form(p, e, if (k == code()) k else "", null))
            }
        }
    }

    private fun save(f: Map<String, String>): String {
        val p = f["playlist"].orEmpty().trim()
        val e = f["epg"].orEmpty().trim()
        if (f["k"].orEmpty().trim() != code()) {
            if (wrong.incrementAndGet() % 5 == 0) newCode()      // proti zkoušení kódů
            return form(p, e, "", text(R.string.form_bad_code))
        }
        if (p.isEmpty()) return form(p, e, code(), text(R.string.form_no_playlist))
        val error = submit(p, e)
        return if (error != null) form(p, e, code(), error)
        else page("<h1>${text(R.string.form_done)}</h1><p>${text(R.string.form_done_text)}</p>" +
            if (e.isEmpty()) "" else "<p>${text(R.string.form_done_epg)}</p>")
    }

    private fun form(playlist: String, epg: String, k: String, error: String?) = page(
        """
        <h1>${text(R.string.form_title)}</h1>
        ${if (error != null) "<p class=e>${esc(error)}</p>" else ""}
        <form method=post action="/" onsubmit="b.disabled=true;b.textContent='${text(R.string.form_saving)}'">
        <label>${text(R.string.playlist_label)}<input name=playlist inputmode=url autocapitalize=off autocomplete=off placeholder="http://…" value="${esc(playlist)}"></label>
        <label>${text(R.string.epg_label)}<input name=epg inputmode=url autocapitalize=off autocomplete=off placeholder="http://…" value="${esc(epg)}"></label>
        <label>${text(R.string.form_code)}<input name=k inputmode=numeric maxlength=4 autocomplete=off value="${esc(k)}"></label>
        <button id=b>${text(R.string.save)}</button>
        </form>
        """.trimIndent()
    )

    private fun page(content: String) = """
        <!doctype html><html><meta charset=utf-8>
        <meta name=viewport content="width=device-width,initial-scale=1"><title>${text(R.string.form_title)}</title>
        <style>
        body{margin:0;padding:24px;background:#141922;color:#fff;font:16px system-ui,sans-serif}
        h1{color:#02d9c5;font-size:24px;margin:0 0 20px}label{display:block;margin:0 0 18px;color:#b9c0ca}
        input{box-sizing:border-box;width:100%;margin-top:6px;padding:14px;border:1px solid #2a3a52;border-radius:10px;background:#1e2530;color:#fff;font-size:16px}
        button{width:100%;padding:15px;border:0;border-radius:10px;background:#02d9c5;color:#000;font-size:17px;font-weight:700}
        button:disabled{opacity:.6}.e{padding:12px;border-radius:10px;background:#4a1f25;color:#fff}
        </style>
    """.trimIndent() + "\n" + content

    private fun respond(client: Socket, status: String, html: String) {
        val body = html.toByteArray()
        client.getOutputStream().apply {
            write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray())
            write(body)
            flush()
        }
    }

    private fun readLine(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code || sb.length > 8192) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun parse(s: String): Map<String, String> =
        s.split('&').filter { '=' in it }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
