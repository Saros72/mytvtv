package com.saros.mytv.tv

import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * Účet Xtream (server, jméno, heslo). Kanály ze serveru zapíše jako obyčejný M3U soubor,
 * takže zbytek aplikace pracuje se vším stejně. V nastavení je uložený jako jedna adresa.
 */
class Xtream(val server: String, val user: String, val password: String) {
    private val login = "username=${encode(user)}&password=${encode(password)}"
    private val path = "${encode(user)}/${encode(password)}"
    val address = "$PREFIX$server?$login"

    fun load(target: File, text: (Int) -> String) {
        val json = File(target.path + ".json")
        try {
            download("$server/player_api.php?$login", json)
            val info = parse(json, text) { read(it) } as? Map<*, *>
            val account = info?.get("user_info") as? Map<*, *> ?: throw IOException(text(R.string.xtream_no_answer))
            if (account["auth"] == "0") throw IOException(text(R.string.xtream_bad_login))
            val status = account["status"]?.toString().orEmpty()
            if (status.lowercase() in setOf("expired", "banned", "disabled")) throw IOException("${text(R.string.xtream_inactive)}: $status")
            val formats = (account["allowed_output_formats"] as? List<*>).orEmpty()
            val zone = ((info["server_info"] as? Map<*, *>)?.get("timezone") as? String)?.takeIf { ZONE.matches(it) } ?: "UTC"
            // živě raději ts jako ostatní aplikace, v záznamu se dá posouvat jen s m3u8
            val hls = "m3u8" in formats || "hls" in formats
            val live = if (hls && "ts" !in formats) "m3u8" else "ts"
            val archive = if (hls) "m3u8" else "ts"

            val groups = LinkedHashMap<String, String>()        // id -> název, v pořadí ze serveru
            download("$server/player_api.php?$login&action=get_live_categories", json)
            records(json, text) { groups[it["category_id"].toString()] = clean(it["category_name"]) }
            val order = groups.keys.withIndex().associate { it.value to it.index }

            val out = ArrayList<Pair<Int, String>>()
            val archived = ArrayList<Pair<String, Boolean>>()       // id kanálu se záznamem, má EPG
            download("$server/player_api.php?$login&action=get_live_streams", json)
            records(json, text) {
                val id = it["stream_id"]?.toString().orEmpty()
                if (id.isEmpty()) return@records
                val group = it["category_id"].toString()
                val epgId = clean(it["epg_channel_id"])
                val ext = it["container_extension"].takeIf { e -> e == "ts" || e == "m3u8" } ?: live
                out += (order[group] ?: Int.MAX_VALUE) to buildString {
                    append("#EXTINF:-1 group-title=\"${groups[group].orEmpty()}\" tvg-id=\"$epgId\"")
                    if (it["stream_type"].toString().startsWith("radio")) append(" radio=\"true\"")
                    if (it["tv_archive"] == "1") {
                        archived += id to epgId.isNotEmpty()
                        append(" catchup-source=\"$server/timeshift/$path/{duration:60}/$START/$id.$archive\"")
                    }
                    append(",${clean(it["name"]).ifEmpty { id }}\n$server/live/$path/$id.$ext\n")
                }
            }
            val start = "{local:${archiveZone(json, archived.sortedByDescending { it.second }.map { it.first }, zone, text)}}"
            target.bufferedWriter().use { w ->
                w.write("#EXTM3U url-tvg=\"$server/xmltv.php?$login\"\n")
                for ((_, channel) in out.sortedBy { it.first }) w.write(channel.replace(START, start))
            }
        } finally {
            json.delete()
        }
    }

    /**
     * Pásmo, ve kterém server čeká začátek záznamu. Některé o sobě hlásí jiné ([said]), jistější je jejich EPG:
     * stejný okamžik je v něm místním časem i unixovým.
     */
    private fun archiveZone(json: File, ids: List<String>, said: String, text: (Int) -> String): String {
        for (id in ids.take(3)) {
            val epg = try {
                download("$server/player_api.php?$login&action=get_simple_data_table&stream_id=$id", json)
                (parse(json, text) { read(it) } as? Map<*, *>)?.get("epg_listings") as? List<*>
            } catch (e: IOException) {
                return said
            }
            for (p in epg.orEmpty()) return zoneOf(p as? Map<*, *> ?: continue, said) ?: continue
        }
        return said
    }

    companion object {
        private const val START = "{start-of-programme}"
        private const val PREFIX = "xtream+"
        private val ZONE = Regex("[\\w/+-]+")
        private val FILE = Regex("/[^/]*\\.php$")

        /** Uložená adresa -> účet, null = je to obyčejný playlist. */
        fun of(address: String): Xtream? {
            if (!address.startsWith(PREFIX)) return null
            val login = address.substringAfter("?username=")
            return Xtream(
                address.removePrefix(PREFIX).substringBefore('?'),
                URLDecoder.decode(login.substringBefore('&'), "UTF-8"),
                URLDecoder.decode(login.substringAfter("&password="), "UTF-8")
            )
        }

        /** "server.cz:8080/" -> "http://server.cz:8080"; odřízne i zkopírované /player_api.php?… */
        fun serverOf(input: String): String {
            val s = input.trim().substringBefore('?').replace(FILE, "").trimEnd('/')
            return if (s.isEmpty() || "://" in s) s else if (s.endsWith(":443")) "https://$s" else "http://$s"
        }

        private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        private fun zoneOf(p: Map<*, *>, said: String): String? = try {
            val time = p["start_timestamp"].toString().toLong()
            val local = LocalDateTime.parse(p["start"].toString().replace(' ', 'T')).toEpochSecond(ZoneOffset.UTC)
            val minutes = (local - time) / 60
            when {
                minutes % 15 != 0L || abs(minutes) > 14 * 60 -> null
                minutes * 60 == offsetOf(said, time) -> said
                else -> (if (minutes < 0) "-" else "+") + (abs(minutes) / 60 * 100 + abs(minutes) % 60).toString().padStart(4, '0')
            }
        } catch (e: Exception) {
            null
        }

        private fun offsetOf(zone: String, time: Long): Long? = try {
            ZoneId.of(zone).rules.getOffset(Instant.ofEpochSecond(time)).totalSeconds.toLong()
        } catch (e: DateTimeException) {
            null
        }

        /** Text do uvozovek v M3U. */
        private fun clean(value: Any?) = value?.toString().orEmpty().replace('"', '\'').replace(Regex("\\s+"), " ").trim()

        private fun <T> parse(file: File, text: (Int) -> String, use: (JsonReader) -> T): T = try {
            JsonReader(file.bufferedReader()).use { it.isLenient = true; use(it) }
        } catch (e: Exception) {
            throw IOException(text(R.string.xtream_no_answer))
        }

        /** Seznam záznamů po jednom; některé servery místo […] posílají {"1":{…},"2":{…}}. */
        private fun records(file: File, text: (Int) -> String, use: (Map<*, *>) -> Unit) = parse(file, text) { r ->
            val list = r.peek() == JsonToken.BEGIN_ARRAY
            if (list) r.beginArray() else r.beginObject()
            while (r.hasNext()) {
                if (!list) r.nextName()
                (read(r) as? Map<*, *>)?.let(use)
            }
        }

        /** Objekt -> Map, pole -> List, čísla a texty -> String, ano/ne -> "1"/"0". Servery typy střídají. */
        private fun read(r: JsonReader): Any? = when (r.peek()) {
            JsonToken.BEGIN_OBJECT -> HashMap<String, Any?>().also {
                r.beginObject()
                while (r.hasNext()) it[r.nextName()] = read(r)
                r.endObject()
            }
            JsonToken.BEGIN_ARRAY -> ArrayList<Any?>().also {
                r.beginArray()
                while (r.hasNext()) it.add(read(r))
                r.endArray()
            }
            JsonToken.NULL -> { r.nextNull(); null }
            JsonToken.BOOLEAN -> if (r.nextBoolean()) "1" else "0"
            else -> r.nextString()
        }
    }
}

private val LOGIN = Regex("(username|password)=[^&\\s]*")

/** Ve zprávě o chybě se jméno a heslo neukáže. */
fun withoutLogin(s: String): String = s.replace(LOGIN, "$1=…")
