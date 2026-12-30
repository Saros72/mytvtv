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

/** Kategorie z playlistu, [on] = zobrazuje se na TV. */
class Category(val name: String, val channels: Int, val on: Boolean)

/** Co se na stránce vybírá: [flat] = kategorie na TV nezobrazovat, [blue] = modrý vzhled. */
class Choice(val groups: List<Category>, val flat: Boolean, val blue: Boolean) {
    val off: Set<String> get() = groups.filter { !it.on }.map { it.name }.toSet()
}

/**
 * Formulář pro telefon v místní síti. Běží jen při otevřeném nastavení.
 * Nejdřív načte playlist, potom nabídne jeho kategorie a teprve pak se uloží.
 * Bez kódu z TV nejde nic uložit a stránka neukáže ani uložené adresy.
 */
class SetupServer(
    private val text: (Int) -> String,         // texty v jazyce TV
    private val code: () -> String,
    private val newCode: () -> Unit,
    private val saved: () -> Pair<String, String>,
    private val hidden: () -> String,           // uložená adresa, která se nesmí ukázat, jinak prázdné
    private val prepare: (playlist: String) -> Choice,                              // chyba = výjimka s textem
    private val blue: () -> Boolean,
    private val submit: (playlist: String, epg: String, choice: Choice) -> String?      // vrací chybu, null = v pořádku
) {
    private val socket = try { ServerSocket(8585) } catch (e: Exception) { ServerSocket(0) }
    val port: Int get() = socket.localPort
    private val wrong = AtomicInteger()
    @Volatile private var loaded: Pair<String, Choice>? = null      // adresa a její kategorie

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
                val fields = parse(String(body, Charsets.ISO_8859_1))
                respond(client, "200 OK", save(fields.toMap(), fields.filter { it.first == "g" }.mapNotNull { it.second.toIntOrNull() }.toSet()))
            }
            else -> {
                val k = parse(request[1].substringAfter('?', "")).toMap()["k"].orEmpty()
                val (p, e) = if (k == code()) saved() else "" to ""
                respond(client, "200 OK", form(p, e, if (k == code()) k else "", null))
            }
        }
    }

    /** [checked] = pořadí zaškrtnutých kategorií. */
    private fun save(f: Map<String, String>, checked: Set<Int>): String {
        val p = f["playlist"].orEmpty().trim()
        val e = f["epg"].orEmpty().trim()
        if (f["k"].orEmpty().trim() != code()) {
            if (wrong.incrementAndGet() % 5 == 0) newCode()      // proti zkoušení kódů
            return form(p, e, "", text(R.string.form_bad_code))
        }
        val url = p.ifEmpty { hidden() }        // prázdné pole = skrytý playlist zůstává; do stránky se vypisuje jen p
        if (url.isEmpty()) return form(p, e, code(), text(R.string.form_no_playlist))
        var choice = loaded?.takeIf { it.first == url && f["n"] == it.second.groups.size.toString() }?.second
        if (choice == null) {
            choice = try { prepare(url) } catch (x: Exception) { return form(p, e, code(), x.message) }
            loaded = url to choice
            return form(p, e, code(), null, choice)
        }
        val many = choice.groups.size > 1       // z jedné kategorie se nevybírá
        choice = Choice(choice.groups.mapIndexed { i, g -> Category(g.name, g.channels, !many || i in checked) }, "flat" in f, "blue" in f)
        if (choice.groups.none { it.on }) return form(p, e, code(), text(R.string.form_none), choice)
        val error = submit(url, e, choice)
        return if (error != null) form(p, e, code(), error)
        else page("<h1>${text(R.string.form_done)}</h1><p>${text(R.string.form_done_text)}</p>" +
            if (e.isEmpty()) "" else "<p>${text(R.string.form_done_epg)}</p>")
    }

    private fun form(playlist: String, epg: String, k: String, error: String?, choice: Choice? = null) = page(
        """
        <h1>${text(R.string.form_title)}</h1>
        ${if (error != null) "<p class=e>${esc(error)}</p>" else ""}
        <form method=post action="/" onsubmit="b.disabled=true;b.textContent='${text(R.string.form_saving)}'">
        <label>${text(R.string.playlist_label)}<input name=playlist inputmode=url autocapitalize=off autocomplete=off placeholder="${if (hidden().isEmpty()) "http://…" else text(R.string.playlist_set)}" value="${esc(playlist)}"></label>
        <label>${text(R.string.epg_label)}<input name=epg inputmode=url autocapitalize=off autocomplete=off placeholder="http://…" value="${esc(epg)}"></label>
        ${if (choice != null) categories(k, choice) else """
        <label>${text(R.string.form_code)}<input name=k inputmode=numeric maxlength=4 autocomplete=off value="${esc(k)}"></label>
        <button id=b>${text(R.string.form_load)}</button>"""}
        </form>
        """.trimIndent(), choice?.blue ?: blue()
    )

    private fun categories(k: String, choice: Choice) = """
        <input type=hidden name=k value="${esc(k)}"><input type=hidden name=n value=${choice.groups.size}>
        <div class="l o"><label class=g><span>${text(R.string.form_blue)}</span><input type=checkbox name=blue value=1${if (choice.blue) " checked" else ""} onchange="document.documentElement.className=checked?'blue':''"></label>
        ${if (choice.groups.size > 1) groups(choice) else "</div>"}
        <div class=s><button id=b>${text(R.string.save)}</button></div>"""

    private fun groups(choice: Choice) = """
        <label class=g><span>${text(R.string.form_flat)}<small class=n>${text(R.string.form_flat_hint)}</small></span><input type=checkbox name=flat value=1${if (choice.flat) " checked" else ""}></label></div>
        <div class=h><b>${text(R.string.form_categories)}</b><a id=a></a></div>
        <div class="l c">""" + choice.groups.withIndex().joinToString("") { (i, g) ->
            "<label class=g><span>${esc(g.name.ifEmpty { text(R.string.other_group) })}<small>${g.channels}</small></span>" +
                "<input type=checkbox name=g value=$i${if (g.on) " checked" else ""}></label>"
        } + """</div>
        <script>
        const c=[...document.querySelectorAll('.c input')],a=document.getElementById('a'),all=()=>c.every(x=>x.checked);
        const t=()=>a.textContent=all()?'${text(R.string.form_all_off)}':'${text(R.string.form_all_on)}';
        a.onclick=()=>{const v=!all();c.forEach(x=>x.checked=v);t()};c.forEach(x=>x.onchange=t);t()
        </script>"""

    private fun page(content: String, inBlue: Boolean = blue()) = """
        <!doctype html><html${if (inBlue) " class=blue" else ""}><meta charset=utf-8>
        <meta name=viewport content="width=device-width,initial-scale=1"><title>${text(R.string.form_title)}</title>
        <style>
        :root{color-scheme:dark;--a:#02d9c5;--b:#141922;--c:#1e2530;--l:#2a3a52}.blue{--a:#f8cd88;--b:#202a46;--c:#2a3558;--l:#46547f}body{margin:0;padding:24px;background:var(--b);color:#fff;font:16px system-ui,sans-serif}
        h1{color:var(--a);font-size:24px;margin:0 0 20px}label{display:block;margin:0 0 18px;color:#b9c0ca}
        input{box-sizing:border-box;width:100%;margin-top:6px;padding:14px;border:1px solid var(--l);border-radius:10px;background:var(--c);color:#fff;font-size:16px}
        button{width:100%;padding:15px;border:0;border-radius:10px;background:var(--a);color:#000;font-size:17px;font-weight:700}
        .h{display:flex;justify-content:space-between;align-items:center;margin:28px 0 10px}.h b{font-size:18px}
        .h a{color:var(--a);padding:8px 0;cursor:pointer}.l{border:1px solid var(--l);border-radius:10px;background:var(--c)}
        .g{display:flex;justify-content:space-between;align-items:center;margin:0;padding:13px 14px;color:#fff}
        .g+.g{border-top:1px solid var(--l)}.g span{overflow-wrap:anywhere}.g small{color:#8b95a3;margin-left:10px;font-size:14px}.g .n{display:block;margin:3px 0 0}.o{margin-top:28px}
        .g input{flex:none;width:22px;height:22px;margin:0 0 0 12px;padding:0;accent-color:var(--a)}
        .s{position:sticky;bottom:0;margin:0 -24px -24px;padding:16px 24px 24px;background:var(--b)}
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

    private fun parse(s: String): List<Pair<String, String>> =
        s.split('&').filter { '=' in it }.map {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
