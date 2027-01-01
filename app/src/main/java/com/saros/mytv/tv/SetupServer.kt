package com.saros.mytv.tv

import java.io.InputStream
import java.io.OutputStream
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

private const val LOCK = "<svg viewBox='0 0 24 24'><rect x=5 y=11 width=14 height=9 rx=2 /><path d='M8 11V8a4 4 0 0 1 8 0v3'/></svg>"

/** Kategorie z playlistu, [on] = zobrazuje se na TV, [pin] = je zamčená, jen pro informaci. */
class Category(val name: String, val channels: Int, val on: Boolean, val pin: Boolean = false)

/** Co se na stránce vybírá: [flat] = kategorie na TV nezobrazovat. */
class Choice(val groups: List<Category>, val flat: Boolean) {
    val off: Set<String> get() = groups.filter { !it.on }.map { it.name }.toSet()
}

/** Začátek "adresy" playlistu nahraného ze souboru, za ním je jeho název. */
const val FROM_FILE = "file://"
private const val MAX_FILE = 100_000_000

/** Zkopíruje přesně [length] bajtů, false = spojení skončilo dřív. Bez [out] je jen přečte. */
fun copy(input: InputStream, length: Int, out: OutputStream?): Boolean {
    val buffer = ByteArray(65536)
    var left = length
    while (left > 0) {
        val n = input.read(buffer, 0, minOf(left, buffer.size))
        if (n < 0) return false
        out?.write(buffer, 0, n)
        left -= n
    }
    return true
}

/** Vyplněná pole formuláře. [xtream] = přihlášení k účtu místo adresy playlistu, [file] = název souboru místo ní. */
class Fields(
    val xtream: Boolean = false,
    val playlist: String = "", val epg: String = "",
    val server: String = "", val user: String = "", val password: String = "",
    val file: String = ""
)

/**
 * Formulář pro telefon v místní síti. Běží jen při otevřeném nastavení.
 * Nejdřív načte playlist, potom nabídne jeho kategorie a teprve pak se uloží.
 * Bez kódu z TV nejde nic uložit a stránka neukáže ani uložené adresy. Uložené heslo k účtu neukáže nikdy.
 */
class SetupServer(
    private val text: (Int) -> String,         // texty v jazyce TV
    private val code: () -> String,
    private val newCode: () -> Unit,
    private val saved: () -> Fields,
    private val addressOf: (Fields) -> String,          // prázdná = něco chybí
    private val isSet: (xtream: Boolean) -> Boolean,    // je uložené heslo nebo adresa, která se nesmí ukázat
    private val upload: (name: String, input: InputStream, length: Int) -> Unit,
    private val prepare: (playlist: String) -> Choice,                              // chyba = výjimka s textem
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
            path == "/file" && request[0] == "POST" && length in 1..MAX_FILE -> {
                val q = parse(request[1].substringAfter('?', "")).toMap()
                if (q["k"] == code()) {
                    loaded = null
                    upload(q["n"].orEmpty().trim(), input, length)
                    respond(client, "200 OK", "")
                } else {
                    copy(input, length, null)        // dočíst, jinak prohlížeč odpověď nepřečte
                    badCode()
                    respond(client, "403 Forbidden", text(R.string.form_bad_code))
                }
            }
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
                respond(client, "200 OK", if (k == code()) form(saved(), k, null) else form(Fields(), "", null))
            }
        }
    }

    private fun badCode() {
        if (wrong.incrementAndGet() % 5 == 0) newCode()      // proti zkoušení kódů
    }

    /** [checked] = pořadí zaškrtnutých kategorií. */
    private fun save(f: Map<String, String>, checked: Set<Int>): String {
        fun field(name: String) = f[name].orEmpty().trim()
        val filled = Fields(f["t"] == "x", field("playlist"), field("epg"), field("server"), field("user"), field("password"), field("file"))
        if (f["k"].orEmpty().trim() != code()) {
            badCode()
            return form(filled, "", text(R.string.form_bad_code))
        }
        val url = addressOf(filled)         // do stránky se vypisují jen vyplněná pole
        if (url.isEmpty()) return form(filled, code(), text(if (filled.xtream) R.string.form_no_account else R.string.form_no_playlist))
        var choice = loaded?.takeIf { it.first == url && f["n"] == it.second.groups.size.toString() }?.second
        if (choice == null) {
            choice = try { prepare(url) } catch (x: Exception) { return form(filled, code(), x.message) }
            loaded = url to choice
            if (choice.groups.size > 1) return form(filled, code(), null, choice)
            choice = Choice(choice.groups.map { Category(it.name, it.channels, true) }, false)      // jedna kategorie: není co vybírat
        } else {
            choice = Choice(choice.groups.mapIndexed { i, g -> Category(g.name, g.channels, i in checked) }, "flat" in f)
            if (choice.groups.none { it.on }) return form(filled, code(), text(R.string.form_none), choice)
        }
        val epg = if (filled.xtream) "" else filled.epg         // EPG účtu se najde samo
        val error = submit(url, epg, choice)
        return if (error != null) form(filled, code(), error)
        else page("<h1>${text(R.string.form_done)}</h1><p>${text(R.string.form_done_text)}</p>" +
            if (epg.isEmpty() && !filled.xtream) "" else "<p>${text(R.string.form_done_epg)}</p>")
    }

    private fun form(f: Fields, k: String, error: String?, choice: Choice? = null) = page(
        """
        <h1>${text(R.string.form_title)}</h1>
        <p class=e id=er${if (error == null) " hidden" else ""}>${esc(error.orEmpty())}</p>
        <form method=post action="/" onsubmit="b.disabled=true;b.textContent='${text(R.string.form_saving)}'">
        <input type=radio name=t value=m id=tm${if (f.xtream) "" else " checked"}><input type=radio name=t value=x id=tx${if (f.xtream) " checked" else ""}>
        <div class=t><label for=tm>${text(R.string.form_m3u)}</label><label for=tx>Xtream</label></div>
        <div class=m>
        <input type=hidden name=file id=fn value="${esc(f.file)}">
        <div id=pu${if (f.file.isEmpty()) "" else " hidden"}><label>${text(R.string.playlist_label)}<input name=playlist inputmode=url autocapitalize=off autocomplete=off placeholder="${if (isSet(false)) text(R.string.playlist_set) else "http://…"}" value="${esc(f.playlist)}"></label>
        <label class=f>${text(R.string.form_file)}<input type=file id=fi hidden></label></div>
        <div id=pf${if (f.file.isEmpty()) " hidden" else ""}><label for=fi>${text(R.string.playlist_label)}</label><div class=r><label for=fi>${text(R.string.form_from_file)} <span id=nm>${esc(f.file)}</span></label><a id=fx>✕</a></div></div>
        <label>${text(R.string.epg_label)}<input name=epg inputmode=url autocapitalize=off autocomplete=off placeholder="http://…" value="${esc(f.epg)}"></label>
        </div><div class=x>
        <label>${text(R.string.form_server)}<input name=server inputmode=url autocapitalize=off autocomplete=off placeholder="http://…" value="${esc(f.server)}"></label>
        <label>${text(R.string.form_user)}<input name=user autocapitalize=off autocorrect=off spellcheck=false autocomplete=off value="${esc(f.user)}"></label>
        <label>${text(R.string.form_password)}<input name=password autocapitalize=off autocorrect=off spellcheck=false autocomplete=off placeholder="${if (isSet(true)) text(R.string.form_password_set) else ""}" value="${esc(f.password)}"></label>
        </div>
        ${if (choice != null) categories(k, choice) else """
        <label>${text(R.string.form_code)}<input name=k inputmode=numeric maxlength=4 autocomplete=off value="${esc(k)}"></label>
        <button id=b>${text(R.string.form_load)}</button>"""}
        </form>
        <script>{
        const F=document.forms[0],load=b.textContent,show=n=>{fn.value=nm.textContent=n;pu.hidden=!!n;pf.hidden=!n};
        const say=x=>{er.textContent=x;er.hidden=!x;if(x)scrollTo(0,0)},was=fn.value;
        fi.onchange=async()=>{
        const f=fi.files[0];if(!f)return;
        if(/\.m3u8?$/i.test(f.name)&&/^\s*#EXT/m.test(await f.slice(0,4096).text())){say('');show(f.name)}
        else{fi.value='';show(was);say('${text(R.string.form_not_m3u)}')}
        };
        fx.onclick=()=>{fi.value='';say('');show('')};
        F.addEventListener('submit',e=>{
        const f=fi.files[0];if(!f||!fn.value||!tm.checked)return;
        e.preventDefault();
        fetch('/file?k='+encodeURIComponent(F.elements.k.value.trim())+'&n='+encodeURIComponent(f.name),{method:'POST',body:f})
        .then(async r=>{if(!r.ok)throw await r.text();F.submit()})
        .catch(x=>{say(x&&x.trim?x:'${text(R.string.form_file_error)}');b.disabled=false;b.textContent=load})
        })}</script>
        """.trimIndent()
    )

    private fun categories(k: String, choice: Choice) = """
        <input type=hidden name=k value="${esc(k)}"><input type=hidden name=n value=${choice.groups.size}>
        <div class="l o"><label class=g><span>${text(R.string.form_flat)}<small class=n>${text(R.string.form_flat_hint)}</small></span><input type=checkbox name=flat value=1${if (choice.flat) " checked" else ""}></label></div>
        <div class=h><b>${text(R.string.form_categories)}</b><a id=a></a></div>
        <div class="l c">""" + choice.groups.withIndex().joinToString("") { (i, g) ->
            "<label class=g><span>${esc(g.name.ifEmpty { text(R.string.other_group) })}<small>${g.channels}</small></span>" + (if (g.pin) LOCK else "") +
                "<input type=checkbox name=g value=$i${if (g.on) " checked" else ""}></label>"
        } + """</div>
        <div class=s><button id=b>${text(R.string.save)}</button></div>
        <script>
        const c=[...document.querySelectorAll('.c input')],a=document.getElementById('a'),all=()=>c.every(x=>x.checked);
        const t=()=>a.textContent=all()?'${text(R.string.form_all_off)}':'${text(R.string.form_all_on)}';
        a.onclick=()=>{const v=!all();c.forEach(x=>x.checked=v);t()};c.forEach(x=>x.onchange=t);t()
        </script>"""

    private fun page(content: String) = """
        <!doctype html><html${if (blueLook) " class=blue" else ""}><meta charset=utf-8>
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
        .g svg{flex:none;width:20px;height:20px;margin-left:auto;fill:none;stroke:#8b95a3;stroke-width:2}
        .t{display:flex;margin:0 0 22px;border:1px solid var(--l);border-radius:10px;overflow:hidden}.t label{flex:1;margin:0;padding:12px;text-align:center;color:#8b95a3}
        label.f{margin:-8px 0 20px;color:var(--a);font-size:15px;cursor:pointer}#pf>label{margin:0}
        .r{display:flex;align-items:center;margin:6px 0 18px;border:1px solid var(--l);border-radius:10px;background:var(--c)}
        .r label{flex:1;margin:0;padding:14px;color:#fff;overflow-wrap:anywhere}.r a{padding:14px;color:#8b95a3;cursor:pointer}
        #tm,#tx,.m,.x{display:none}#tm:checked~.m,#tx:checked~.x{display:block}
        #tm:checked~.t [for=tm],#tx:checked~.t [for=tx]{background:var(--l);color:#fff;font-weight:700}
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
