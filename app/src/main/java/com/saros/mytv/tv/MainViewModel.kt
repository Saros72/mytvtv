package com.saros.mytv.tv

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

private const val RETRY_MS = 6_000L
private const val TIMEOUT_MS = 20_000L
private const val INFO_MS = 5_000L
private const val LONG_PRESS_MS = 500L
private const val NUMBER_MS = 2_000L
private const val NUMBER_DIGITS = 5
const val LIST_ROWS = 5             // počet viditelných řádků v seznamu kanálů i programu
val EPG_DAYS = -1..2                // včera až pozítří
private const val HOUR_MS = 3600_000L
private const val EPG_MS = 6 * HOUR_MS         // jak často se ptát na EPG, servery mívají denní limit stažení
private const val EPG_MAX = 60_000_000L        // větší stažené EPG se nenechává

// posun v záznamu
private const val SEEK_STEP_MS = 10_000L        // jeden stisk
private const val SEEK_ALL_MS = 12_000L         // za jak dlouho projede držení celý záznam
private const val SEEK_WAIT_MS = 400L           // přehrávač skočí až po posledním puštění šipky
private const val SEEK_HOLD_MS = 1_500L         // kdyby ovladač puštění neposlal
private const val SEEK_END_MS = 5_000L          // dál než sem před konec se posunout nedá
private const val RESERVE_MS = 30 * 60_000L     // větší rozdíl mezi časem streamu a EPG = server posílá čas špatně

private const val NO_SUBTITLES = "off"
const val FAVORITES = "*favorites*"      // nesplete se s kategorií z playlistu
const val ALL = "*all*"                  // jeden seznam, když se kategorie nezobrazují

private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
private val KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO
)

private val MEDIA_KEYS = setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE)

private fun digitOf(code: Int): Int? = when (code) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

/** Horní panel, zleva doprava, a barevná tlačítka ovladače. */
enum class Tool(val key: Int) {
    CLOCK(KeyEvent.KEYCODE_PROG_RED),
    TRACKS(KeyEvent.KEYCODE_PROG_GREEN),
    STREAM_INFO(KeyEvent.KEYCODE_PROG_YELLOW),
    SETTINGS(KeyEvent.KEYCODE_PROG_BLUE),
    LOOK(-1),           // bez tlačítka
    HELP(-1)
}

/** Spodní panel: nic, pořad, pořad s detailem. */
enum class Info { NONE, BAR, DETAIL }

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("mytv", Context.MODE_PRIVATE)
    private val trackPrefs = app.getSharedPreferences("tracks", Context.MODE_PRIVATE)   // zvolený zvuk a titulky kanálů
    private val playlistFile = File(app.filesDir, "playlist.m3u")
    private val uploadFile = File(app.filesDir, "playlist.upload")      // poslaný z telefonu, ještě neuložený
    @Volatile private var uploaded: String? = null                      // jeho adresa, "file://název"
    private val draftFile = File(app.filesDir, "playlist.new")          // načtený ve formuláři, ještě neuložený
    @Volatile private var draft: Pair<String, Playlist>? = null
    private val epgFile = File(app.filesDir, "epg.bin")
    private val epgRaw = File(app.cacheDir, "epg.xml")                  // naposled stažené, pro změnu playlistu nebo kategorií

    // playlist a EPG
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var numbers by mutableStateOf<List<Int>>(emptyList())           // čísla kanálů, stejné pořadí jako channels
        private set
    var loading by mutableStateOf(false)
        private set
    var playlistError by mutableStateOf<String?>(null)
        private set
    var reloading by mutableStateOf(false)                          // tlačítko Aktualizovat
        private set
    var guide by mutableStateOf<Map<Channel, List<Programme>>>(emptyMap())      // program kanálů z playlistu
        private set
    var epgStatus by mutableStateOf<String?>(null)
        private set
    var now by mutableLongStateOf(System.currentTimeMillis() / 1000)
        private set
    val playlistUrl: String get() = prefs.getString("playlist", null) ?: ""
    val epgUrl: String get() = prefs.getString("epg", null) ?: ""
    private val account: Xtream? get() = Xtream.of(playlistUrl)
    val hiddenUrl: String get() = playlistUrl.takeIf { isHidden(it) } ?: ""     // adresa s hide=true, nikde se neukáže
    private var flat by mutableStateOf(prefs.getBoolean("flat", false))         // nezobrazovat kategorie

    // přehrávání
    var current by mutableIntStateOf(-1)
        private set
    var buffering by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var favorites by mutableStateOf(prefs.getStringSet("favorites", null)?.toSet() ?: emptySet())   // adresy kanálů
        private set

    // záznam (zpětné sledování)
    var archive by mutableStateOf<Programme?>(null)         // přehrávaný pořad, null = živě
        private set
    var archiveTime by mutableLongStateOf(0L)               // místo v záznamu jako čas vysílání (ms), při posunu cílové
        private set
    var paused by mutableStateOf(false)
        private set

    // panely
    var setupOpen by mutableStateOf(false)
        private set
    var setupAddress by mutableStateOf<String?>(null)       // http://IP:port, null = TV není v síti
        private set
    var setupCode by mutableStateOf("")
        private set
    var info by mutableStateOf(Info.NONE)
        private set
    var detailScroll by mutableStateOf(ScrollState(0))
        private set
    var detailLine = 0                                      // výška řádku popisu (px), nastaví InfoDetail
    var detailTarget by mutableIntStateOf(0)                // kam se má popis posunout (px)
        private set
    var helpPage by mutableIntStateOf(-1)                   // nápověda: ukázka nebo na konci přehled, -1 = zavřená
        private set
    var toolsOpen by mutableStateOf(false)
        private set
    var tool by mutableStateOf(Tool.CLOCK)                  // označená ikona
        private set
    var streamInfoOpen by mutableStateOf(false)
        private set
    var tracksOpen by mutableStateOf(false)
        private set
    var audioTracks by mutableStateOf<List<Tracks.Group>>(emptyList())
        private set
    var tsAudio by mutableStateOf<List<TsAudio>>(emptyList())      // HLS s více stopami v TS, má přednost před audioTracks
        private set
    private var tsActive by mutableIntStateOf(0)
    var textTracks by mutableStateOf<List<Tracks.Group>>(emptyList())      // v panelu je před nimi „Vypnuto“
        private set
    var trackColumn by mutableIntStateOf(0)                 // 0 = zvuk, 1 = titulky
        private set
    var trackPos by mutableIntStateOf(0)                    // označený řádek ve sloupci
        private set
    var trackTop by mutableIntStateOf(0)
        private set
    var clockOn by mutableStateOf(prefs.getBoolean("clock", false))
        private set
    var number by mutableStateOf("")                        // rozepsané číslo kanálu
        private set
    var listOpen by mutableStateOf(false)
        private set
    var listGroup by mutableStateOf("")
        private set
    var listItems by mutableStateOf<List<Int>>(emptyList())     // indexy kanálů v zobrazené kategorii
        private set
    var listPos by mutableIntStateOf(0)
        private set
    var listTop by mutableIntStateOf(0)                         // první viditelný řádek
        private set

    // zamčené kategorie (parent-code v playlistu)
    private var locks by mutableStateOf<Map<String, String>>(emptyMap())    // kategorie -> PIN
    private var unlocked by mutableStateOf<Set<String>>(emptySet())         // zadané PINy, platí do odchodu z aplikace
    var pinOpen by mutableStateOf(false)                        // zadává se PIN
        private set
    var pinTyped by mutableStateOf("")
        private set
    var pinDigit by mutableIntStateOf(-1)                       // číslice vybíraná šipkami, -1 = žádná
        private set
    var pinWrong by mutableStateOf(false)
        private set
    private var pinTarget = -1                                  // kanál, který se po odemčení spustí

    // program hraného kanálu
    var epgOpen by mutableStateOf(false)
        private set
    var epgDay by mutableIntStateOf(0)                          // 0 = dnes, -1 = včera
        private set
    var epgItems by mutableStateOf<List<Programme>>(emptyList())
        private set
    var epgPos by mutableIntStateOf(0)
        private set
    var epgTop by mutableIntStateOf(0)
        private set

    var peek by mutableStateOf(false)                           // detail místo seznamu kanálů nebo programu
        private set

    private var activeGroup = ""        // kategorie, ve které se přepíná vlevo/vpravo
    private var previous = -1           // předchozí hraný kanál (tlačítko 0)
    private var asHls = false
    private var streamNo = 0            // pozdní hlášení o stopách z minulého streamu se zahodí
    private var started = false         // kanál se už od přepnutí rozehrál
    private var archiveStart = 0L       // celý záznam i s rezervou jako čas vysílání (ms)
    private var archiveEnd = 0L
    private var archiveReady = false    // začátek a délka záznamu jsou známé
    private var archiveTimed = false    // stream má použitelný čas vysílání
    private var archivePos = 0L         // odkud záznam pokračuje po novém připojení (ms od začátku streamu)
    private var seekFrom = 0L           // čas posledního opakování při držení šipky
    private var seekJob: Job? = null
    private var visible = false
    private var timers: Job? = null
    private var infoJob: Job? = null
    private var numberJob: Job? = null
    private var okJob: Job? = null
    private var clockJob: Job? = null
    private var epgJob: Job? = null
    private val epgLock = Mutex()           // zrušené stahování ještě chvíli dobíhá, další na něj musí počkat
    private var epgNames: Job? = null       // příprava názvů kanálů pro porovnání s EPG
    private var epg = Epg.EMPTY
    private var epgLoaded = false       // uložené EPG už je přečtené
    private var epgTried = 0L
    private var playlistEpg: String? = null     // adresa EPG z hlavičky playlistu, když není zadaná vlastní
    private var playlistChecked = 0L
    private var server: SetupServer? = null

    // --- rádio ---
    var radio by mutableStateOf(false)                          // stream má jen zvuk
        private set
    var song by mutableStateOf("")                              // interpret a skladba, pokud je rádio posílá
        private set
    val levels = AudioLevels()
    val meter = VideoMeter()
    private val radios = HashSet<String>()                      // adresy, u kterých už se ukázalo, že jsou rádio

    private val sources = TunedMediaSourceFactory(app)
    val player: ExoPlayer = ExoPlayer.Builder(app, TunedRenderersFactory(app, levels, meter), sources)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_000, 2_500)     // start už po 1 s ve vyrovnávací paměti
                .build()
        )
        .build()

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_BUFFERING && !failed) {
                    buffering = true
                    if (timers == null) startTimers()
                } else if (state == Player.STATE_READY) {
                    stopTimers()
                    buffering = false
                    failed = false
                    started = true
                    if (archive != null && info == Info.BAR) showInfo()     // 5 s až od chvíle, kdy je vidět obraz
                } else if (state == Player.STATE_ENDED && archive != null) play(current)     // konec záznamu -> živě
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (tracks.groups.isNotEmpty()) showRadio(
                    tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } && tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO })
                fun of(type: Int) = tracks.groups.filter { it.type == type && it.isSupported }
                audioTracks = of(C.TRACK_TYPE_AUDIO)
                textTracks = of(C.TRACK_TYPE_TEXT)
                restoreTrack(C.TRACK_TYPE_AUDIO, audioTracks)
                restoreTrack(C.TRACK_TYPE_TEXT, textTracks)
                if (tracksOpen && trackPos >= trackRows(trackColumn)) showTrackColumn(trackColumn)
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                song = listOfNotNull(mediaMetadata.artist, mediaMetadata.title)
                    .map { it.trim(' ', '-') }.filter { it.isNotEmpty() }.joinToString(" – ")
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (archive != null && !timeline.isEmpty) startOfArchive(timeline.getWindow(0, Timeline.Window()))
            }

            override fun onPlayerError(error: PlaybackException) {
                if (failed) return
                buffering = true
                if (timers == null) startTimers()
                // adresa bez přípony, ve které je ve skutečnosti HLS
                if (!asHls && error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
                    asHls = true
                    startStream()
                }
            }
        })
        blueLook = prefs.getBoolean("blue", false)
        if (playlistUrl.isEmpty()) setupOpen = true
        else viewModelScope.launch { startSaved() }
    }

    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    // --- playlist ---

    /** Spustí hned uložený playlist a na pozadí zkontroluje, jestli není na serveru nový. */
    private suspend fun startSaved() {
        val saved = withContext(Dispatchers.IO) { shown(readPlaylist(playlistFile)) }
        if (saved.channels.isEmpty()) {
            epgLoaded = true
            load(playlistUrl, epgUrl)
            return
        }
        useChannels(saved)
        epg = withContext(Dispatchers.IO) { readEpg(epgFile) }
        epgLoaded = true
        updateGuide()
        refresh()
    }

    /** Kontrola playlistu a EPG. Hraný kanál běží dál, pokud v novém playlistu zůstal. */
    private suspend fun refresh() {
        playlistChecked = System.currentTimeMillis()
        try {
            fetchAgain()
        } catch (e: Exception) {
            if (e is CancellationException) throw e      // jinak hraje dál uložený playlist
        }
        updateEpg(force = false, check = true)
    }

    private suspend fun fetchAgain() {
        val url = playlistUrl
        val full = withContext(Dispatchers.IO) { fetchPlaylist(url) }
        val list = withContext(Dispatchers.Default) { shown(full) }
        if (!loading && url == playlistUrl) {
            playlistEpg = list.epgUrl
            if (list.channels != channels) replaceChannels(list.channels)
        }
    }

    /** Tlačítko v nastavení. Hraje se dál, EPG stažené před chvílí se znovu nestahuje. */
    fun reload() {
        if (loading || reloading) return
        reloading = true
        playlistError = null
        viewModelScope.launch {
            try {
                playlistChecked = System.currentTimeMillis()
                fetchAgain()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                playlistError = text(R.string.error_playlist, reason(e, playlistUrl))
            } finally {
                reloading = false
            }
            if (!loading) updateEpg(force = true)
        }
    }

    private suspend fun replaceChannels(list: List<Channel>) {
        val playing = channels.getOrNull(current)
        val before = channels.getOrNull(previous)
        listOpen = false
        epgOpen = false
        peek = false
        clearNumber()
        channels = list
        numbers = numbersOf(list)
        locks = locksOf(list)
        previous = list.indexOfFirst { it.uri == before?.uri }
        val same = list.indexOfFirst { it.uri == playing?.uri }
        if (same >= 0 && !locked(same)) {
            current = same
            if (current !in indexesOf(activeGroup)) activeGroup = home(list[same].group)
        } else {
            current = -1
            val renamed = list.indexOfFirst { it.title == playing?.title }
            if (renamed >= 0 && !locked(renamed)) play(renamed) else playLast()
        }
        updateGuide()
    }

    /**
     * Načte a uloží nově zadaný playlist. Vrací text chyby, null = v pořádku.
     * [hide] = kategorie vypnuté ve formuláři; null = bez výběru, u stejného playlistu zůstane dosavadní.
     * [noGroups] = kategorie se na TV nezobrazují, platí jen s výběrem.
     */
    private suspend fun load(playlistInput: String, epgInput: String, hide: Set<String>? = null, noGroups: Boolean = false): String? {
        if (loading) return text(R.string.error_busy)
        val url = withScheme(playlistInput)
        loading = true
        playlistError = null
        try {
            val ready = draft?.takeIf { hide != null && it.first == url }?.second
            draft = null
            val full = withContext(Dispatchers.IO) {
                if (ready != null && draftFile.renameTo(playlistFile)) ready else fetchPlaylist(url)
            }
            playlistChecked = System.currentTimeMillis()
            val off = hide ?: if (url == playlistUrl) hiddenGroups() else emptySet()
            flat = if (hide != null) noGroups else flat && url == playlistUrl
            prefs.edit().putString("playlist", url).putString("epg", withScheme(epgInput)).putStringSet("hidden", off)
                .putBoolean("flat", flat).apply()
            useChannels(withContext(Dispatchers.Default) { shown(full) })
            if (!prefs.getBoolean("helpSeen", false)) openHelp()        // poprvé hned po zadání adres
            updateGuide()
            updateEpg(force = true)
            epgLoaded = true        // i po prvním zadání adres se pak EPG obnovuje samo
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            playlistError = text(R.string.error_playlist, reason(e, url))
            openSetup()
        } finally {
            loading = false
        }
        return playlistError
    }

    private fun withScheme(address: String): String {
        val a = address.trim()
        return if (a.isEmpty() || "://" in a) a else "http://$a"
    }

    /** Skrytá adresa se neukáže ani v chybě, síťové chyby obsahují jméno serveru. */
    private fun reason(e: Exception, url: String, secret: Boolean = isHidden(url)): String {
        val said = withoutLogin(e.message ?: e.javaClass.simpleName)
        val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
        return if (secret && host.isNotEmpty()) said.replace(url, "…").replace(host, "…") else said
    }

    /** Co ukázat ve formuláři v telefonu i na TV. Skrytá adresa a heslo se nevyplňují. */
    fun savedFields(): Fields {
        account?.let { return Fields(xtream = true, server = it.server, user = it.user) }
        if (playlistUrl.startsWith(FROM_FILE)) return Fields(file = playlistUrl.removePrefix(FROM_FILE), epg = epgUrl)
        return Fields(playlist = playlistUrl.takeIf { hiddenUrl.isEmpty() }.orEmpty(), epg = epgUrl)
    }

    /** Adresa z vyplněných polí, prázdná = něco chybí. Prázdné heslo a skrytý playlist zůstávají, jak jsou uložené. */
    private fun addressOf(f: Fields): String {
        if (!f.xtream) return if (f.file.isNotEmpty()) FROM_FILE + f.file else f.playlist.ifBlank { hiddenUrl }
        val server = Xtream.serverOf(f.server)
        val user = f.user.trim()
        val password = f.password.trim()
            .ifEmpty { account?.takeIf { it.server == server && it.user == user }?.password.orEmpty() }
        return if (server.isEmpty() || user.isEmpty() || password.isEmpty()) "" else Xtream(server, user, password).address
    }

    /** Záložní zadání ovladačem. */
    fun submit(f: Fields) {
        val url = addressOf(f)
        if (url.isEmpty()) playlistError = text(if (f.xtream) R.string.form_no_account else R.string.form_no_playlist)
        else viewModelScope.launch { load(url, if (f.xtream) "" else f.epg) }      // EPG účtu se najde samo
    }

    private fun fetch(url: String, target: File) {
        val account = Xtream.of(url)
        when {
            account != null -> account.load(target) { text(it) }
            url.startsWith(FROM_FILE) -> {
                // není odkud stáhnout znovu, zdrojem je poslaný soubor nebo ten už uložený
                val source = if (uploaded == url) uploadFile else playlistFile.takeIf { url == playlistUrl && it.exists() }
                (source ?: throw IOException(text(R.string.form_file_again))).copyTo(target, overwrite = true)
            }
            else -> download(withoutHide(url), target)
        }
    }

    /** Soubor s playlistem z telefonu. Použije se, až když se formulář uloží. */
    @Synchronized private fun receive(name: String, input: InputStream, length: Int) {
        uploaded = null
        uploadFile.outputStream().use { out -> if (!copy(input, length, out)) throw IOException() }
        uploaded = FROM_FILE + name
    }

    private fun fetchPlaylist(url: String): Playlist {
        val tmp = File(playlistFile.path + ".tmp")
        fetch(url, tmp)
        val list = readPlaylist(tmp)
        if (list.channels.isEmpty()) throw IOException(text(R.string.error_no_channels))
        tmp.renameTo(playlistFile)
        return list
    }

    /** Formulář v telefonu: načte zadaný playlist a vrátí jeho kategorie. Na TV se nic nezmění, dokud se neuloží. */
    @Synchronized private fun prepare(address: String): Choice {
        val url = withScheme(address)
        draft = null
        try {
            fetch(url, draftFile)
            val list = readPlaylist(draftFile)
            if (list.channels.isEmpty()) throw IOException(text(R.string.error_no_channels))
            draft = url to list
            val off = if (url == playlistUrl) hiddenGroups() else emptySet()
            val pins = locksOf(list.channels)
            val groups = list.channels.groupingBy { it.group }.eachCount()
                .map { (group, n) -> Category(group, n, group !in off, group in pins) }
            return Choice(groups, flat && url == playlistUrl)
        } catch (e: Exception) {
            throw IOException(text(R.string.error_playlist, reason(e, url)))
        }
    }

    private fun hiddenGroups(): Set<String> = prefs.getStringSet("hidden", null)?.toSet() ?: emptySet()

    /** Bez kategorií vypnutých ve formuláři. Kdyby po změně playlistu nezbylo nic, ukáže všechno. */
    private fun shown(playlist: Playlist): Playlist {
        val off = hiddenGroups()
        val list = if (off.isEmpty()) return playlist else playlist.channels.filter { it.group !in off }
        return if (list.isEmpty()) playlist else Playlist(list, playlist.epgUrl)
    }

    private fun readPlaylist(file: File): Playlist =
        if (file.exists()) file.useLines { parseM3u(it) } else Playlist(emptyList(), null)

    private fun useChannels(playlist: Playlist) {
        val list = playlist.channels
        playlistEpg = playlist.epgUrl
        channels = list
        numbers = numbersOf(list)
        locks = locksOf(list)
        unlocked = emptySet()
        previous = -1
        current = -1
        closeSetup()
        listOpen = false
        playLast()
    }

    // --- EPG ---

    private suspend fun updateGuide() {
        val list = channels
        val data = epg
        val (found, count) = withContext(Dispatchers.Default) {
            val map = buildMap { for (ch in list) data.find(ch)?.let { put(ch, it) } }
            map to list.count { it in map }
        }
        guide = found
        epgStatus = if (count == 0) null else text(R.string.epg_summary, count, list.size)
    }

    /**
     * Obnoví EPG po zadání, po změně kanálů v playlistu a každých 6 hodin. Dokud je stažený soubor čerstvý,
     * použije se znovu bez stahování. Po chybě to zkusí za hodinu nebo při dalším spuštění ([check]).
     */
    private fun updateEpg(force: Boolean, check: Boolean = false) {
        if (epgAddress().isEmpty()) {
            if (force) {
                epgNames?.cancel()
                epgJob?.cancel()
                epg = Epg.EMPTY
                epgJob = viewModelScope.launch {
                    updateGuide()
                    withContext(Dispatchers.IO) { epgLock.withLock { epgFile.delete() } }
                }
            }
            return
        }
        val time = System.currentTimeMillis()
        if (!force && !check && (epgJob?.isActive == true || time - epgTried < HOUR_MS)) return
        if (!force && epgNames?.isActive == true) return
        if (force) epgStatus = text(R.string.epg_downloading)
        epgNames?.cancel()
        epgNames = viewModelScope.launch {
            // u velkého playlistu to trvá i několik sekund, proto na pozadí; když se playlist mezitím změní, znovu
            var names: Pair<Set<String>, Set<String>>
            do {
                val list = channels
                names = withContext(Dispatchers.Default) {
                    list.mapNotNull { it.epgId?.lowercase() }.toSet() to
                        list.flatMap { listOfNotNull(it.epgName, it.title) }.map { simpleName(it) }.toSet()
                }
            } while (list !== channels)
            updateEpg(names.first, names.second, force)
        }
    }

    private fun epgAddress(): String = epgUrl.ifEmpty { playlistEpg ?: "" }

    private fun updateEpg(ids: Set<String>, titles: Set<String>, force: Boolean) {
        val url = epgAddress()
        if (url.isEmpty()) return
        val time = System.currentTimeMillis()
        val content = "$url ${ids.hashCode()} ${titles.hashCode()}"
        val changed = force || epg.programmes.isEmpty() || prefs.getString("epgContent", null) != content
        val known = Version(prefs.getString("epgEtag", null), prefs.getString("epgModified", null))
            .takeIf { !changed && (it.etag != null || it.modified != null) }
        if (!changed && time - epgFile.lastModified() in 0 until EPG_MS) return
        // po novém uložení nastavení stačí hodina, aby šlo EPG obnovit i ručně
        val reuse = changed && time - epgRaw.lastModified() in 0 until (if (force) HOUR_MS else EPG_MS)

        epgJob?.cancel()
        epgTried = time
        if (changed) epgStatus = text(R.string.epg_downloading)
        epgJob = viewModelScope.launch {
            try {
                val new = withContext(Dispatchers.IO) { epgLock.withLock { fetchEpg(url, known, changed, reuse, ids, titles, content) } }
                if (new != null) {
                    epg = new
                    updateGuide()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // EPG ze skrytého playlistu je taky skryté
                epgStatus = text(R.string.error_epg, reason(e, url, epgUrl.isEmpty() && hiddenUrl.isNotEmpty()))
            }
        }
    }

    /**
     * null = na serveru je pořád stejný soubor. S [reuse] se nestahuje, pokud je tu soubor ze stejné adresy;
     * při [changed] poslouží i starší, když se stažení nepovede.
     */
    private fun fetchEpg(
        url: String, known: Version?, changed: Boolean, reuse: Boolean, ids: Set<String>, titles: Set<String>, content: String
    ): Epg? {
        fun import(file: File): Epg {
            val data = importEpg(file, epgFile, ids, titles, dayStart(EPG_DAYS.first), dayStart(EPG_DAYS.last + 1),
                keepOld = prefs.getString("epgContent", null).orEmpty().startsWith("$url "))
            if (data.programmes.isEmpty()) throw IOException(text(R.string.error_epg_empty))
            prefs.edit().putString("epgContent", content).apply()
            return data
        }
        val own = changed && epgRaw.exists() && prefs.getString("epgRaw", null) == url
        fun importOwn(): Epg {
            val age = epgRaw.lastModified()
            return import(epgRaw).also { epgFile.setLastModified(age) }     // další stažení se tím neodkládá
        }
        if (reuse && own) return importOwn()
        val tmp = File(epgRaw.path + ".download")
        try {
            val version = download(url, tmp, known)
            if (version == null) {
                epgFile.setLastModified(System.currentTimeMillis())
                epgRaw.setLastModified(System.currentTimeMillis())
                return null
            }
            val data = try { import(tmp) } catch (e: Exception) { throw notXml(tmp)?.let { IOException(it) } ?: e }
            prefs.edit().putString("epgRaw", url)
                .putString("epgEtag", version.etag).putString("epgModified", version.modified).apply()
            if (tmp.length() > EPG_MAX || !tmp.renameTo(epgRaw)) epgRaw.delete()
            return data
        } catch (e: Exception) {
            if (own) return importOwn()
            throw e
        } finally {
            tmp.delete()
        }
    }

    /** Právě běžící a následující pořad. */
    fun programmes(channel: Channel): Pair<Programme?, Programme?> {
        val list = guide[channel] ?: return null to null
        val cur = list.firstOrNull { it.start <= now && now < it.end }
        return cur to list.firstOrNull { it.start >= (cur?.end ?: now) }
    }

    /** Popis se čte z disku, až když se otevře detail. */
    fun description(p: Programme?): String = if (p == null) "" else readDesc(epgFile, p)

    // --- přehrávání ---

    fun play(index: Int, group: String = activeGroup) {
        val ch = channels.getOrNull(index) ?: return
        if (current >= 0 && index != current) previous = current
        if (channels.getOrNull(current)?.uri != ch.uri) {
            radio = ch.radio || ch.uri in radios
            levels.active = radio
            song = ""
        }
        current = index
        val own = home(group)
        activeGroup = if (index in indexesOf(own)) own else home(ch.group)
        if (ch.group !in locks)         // po návratu do aplikace se zamčený kanál nespustí
            prefs.edit().putString("lastUri", ch.uri).putString("lastGroup", activeGroup).apply()
        archive = null
        connect()
    }

    /** Naposledy hraný kanál, který není zamčený. Když jsou zamčené všechny, seznam s dotazem na PIN. */
    private fun playLast() {
        val last = prefs.getString("lastUri", null)
        val index = channels.indexOfFirst { it.uri == last }.takeIf { it >= 0 && !locked(it) }
            ?: channels.indices.firstOrNull { !locked(it) }
        if (index != null) play(index, prefs.getString("lastGroup", null) ?: "")
        else {
            archive = null
            current = -1
            showGroup(if (flat) channels.first().group else groups().first())
            listOpen = true
        }
    }

    /** Podle stop ve streamu. Zapamatuje se, aby se příště rádio ukázalo hned po přepnutí. */
    private fun showRadio(on: Boolean) {
        val uri = channels.getOrNull(current)?.uri ?: return
        if (on) radios += uri else radios -= uri
        radio = on
        levels.active = on
    }

    /** Nové spuštění živého vysílání nebo záznamu. */
    private fun connect() {
        seekJob?.cancel()
        seekJob = null
        paused = false
        tracksOpen = false
        epgOpen = false
        peek = false
        if (!visible) return            // playlist se načetl až po odchodu z aplikace
        failed = false
        buffering = true
        started = false
        sources.setReadTracks(true)
        tsAudio = emptyList()
        // nový kanál začíná s výchozími stopami, zapamatované doplní restoreTrack
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, savedTrack(C.TRACK_TYPE_TEXT) == NO_SUBTITLES).build()
        // záznam bývá HLS, i když to z adresy není poznat
        asHls = archive != null && channels[current].catchupSource.orEmpty().let { ".ts" !in it && ".mp4" !in it && ".mpd" !in it }
        startStream()
        startTimers()
        if (!toolsOpen && !streamInfoOpen) showInfo()
    }

    private fun startStream() {
        val channel = channels.getOrNull(current) ?: return
        val programme = archive
        val uri = if (programme == null) channel.uri else catchupUrl(channel, programme, System.currentTimeMillis() / 1000)
        val mime = when {
            asHls || ".m3u8" in uri -> MimeTypes.APPLICATION_M3U8
            ".mpd" in uri -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        sources.setHeaders(channel.headers)
        val no = ++streamNo
        sources.setAudio(savedTrack(C.TRACK_TYPE_AUDIO)) { found, active ->
            viewModelScope.launch {
                if (no != streamNo) return@launch
                val changed = found != tsAudio
                tsAudio = found
                tsActive = active
                if (changed && tracksOpen && trackColumn == 0) showTrackColumn(0)
            }
        }
        val item = MediaItem.Builder().setUri(uri).setMimeType(mime).build()
        if (programme == null) player.setMediaItem(item) else player.setMediaItem(item, archivePos)
        player.prepare()
        player.playWhenReady = !paused
    }

    /** Každých 6 s nové připojení, po 20 s chyba. */
    private fun startTimers() {
        stopTimers()
        timers = viewModelScope.launch {
            launch {
                while (true) {
                    delay(RETRY_MS)
                    // stream může slibovat stopu, která v něm není, a čekat na ni; podruhé stačí stopy z playlistu
                    if (!started) sources.setReadTracks(false)
                    startStream()
                }
            }
            delay(TIMEOUT_MS)
            failed = true
            buffering = false
            player.stop()
            stopTimers()
        }
    }

    private fun stopTimers() {
        timers?.cancel()
        timers = null
    }

    /** Vpravo/vlevo: další/předchozí kanál ve stejné kategorii (i v oblíbených). */
    private fun switchChannel(dir: Int) {
        val items = indexesOf(activeGroup)
        if (items.isEmpty()) return
        play(items[(items.indexOf(current) + dir + items.size) % items.size])
    }

    fun onStart() {
        visible = true
        if (current >= 0) {
            if (locked(current)) playLast()
            else if (archive == null) play(current) else connect()       // záznam pokračuje, kde skončil
            if (System.currentTimeMillis() - playlistChecked > HOUR_MS) viewModelScope.launch { refresh() }
        } else if (channels.isNotEmpty()) playLast()
        updateServer()
        clockJob = viewModelScope.launch {
            while (true) {
                val t = System.currentTimeMillis() / 1000 / 10 * 10     // stačí po 10 s
                if (t != now) {
                    now = t
                    if (epgLoaded && channels.isNotEmpty()) updateEpg(force = false)
                }
                updateArchiveTime()
                delay(1000)
            }
        }
    }

    /** Žádné přehrávání na pozadí. */
    fun onStop() {
        visible = false
        okJob?.cancel()
        clockJob?.cancel()
        updateArchiveTime()
        stopTimers()
        player.stop()
        if (unlocked.isNotEmpty()) {        // po uspání a odchodu z aplikace se kategorie zase zamknou
            closePanels()
            unlocked = emptySet()
        }
        updateServer()
    }

    override fun onCleared() {
        server?.stop()
        player.release()
    }

    // --- záznam ---

    /** Přehraje minulý pořad, nebo běžící od začátku. */
    private fun playArchive(p: Programme) {
        archive = p
        archiveReady = false
        archiveStart = p.start * 1000
        archiveEnd = p.end * 1000
        archivePos = 0
        archiveTime = p.start * 1000
        connect()
    }

    /** Záznam mívá před pořadem rezervu. Podle času vysílání ve streamu se skočí rovnou na začátek pořadu. */
    private fun startOfArchive(w: Timeline.Window) {
        val p = archive ?: return
        if (w.isPlaceholder) return
        val first = !archiveReady
        if (first) {
            archiveReady = true
            archiveTimed = w.windowStartTimeMs != C.TIME_UNSET && abs(w.windowStartTimeMs - p.start * 1000) <= RESERVE_MS
        }
        if (archiveTimed) archiveStart = w.windowStartTimeMs
        // stream bez konce může pokračovat dalšími pořady, tam už se posunout nedá
        archiveEnd = if (w.durationMs == C.TIME_UNSET) p.end * 1000
            else minOf(archiveStart + w.durationMs, p.end * 1000 + RESERVE_MS)
        val offset = p.start * 1000 - archiveStart
        if (first && offset > 0 && (w.durationMs == C.TIME_UNSET || offset < w.durationMs)) {
            archivePos = offset
            player.seekTo(offset)
        }
    }

    private fun updateArchiveTime() {
        if (archive == null || !archiveReady || seekJob != null || player.playbackState != Player.STATE_READY) return
        archivePos = player.currentPosition
        archiveTime = archiveStart + archivePos
    }

    /** Stisk posune o 10 s, držení plynule přes celý záznam. Přehrávač skočí až po puštění. */
    private fun seekArchive(dir: Int, first: Boolean) {
        if (failed || !archiveReady) return
        val time = SystemClock.elapsedRealtime()
        val held = (time - seekFrom).coerceAtMost(200)
        seekFrom = time
        updateArchiveTime()
        val step = if (first) SEEK_STEP_MS else (archiveEnd - archiveStart) * held / SEEK_ALL_MS
        archiveTime = if (dir < 0) (archiveTime - step).coerceAtLeast(archiveStart)
            else (archiveTime + step).coerceAtMost(maxOf(archiveEnd - SEEK_END_MS, archiveTime))
        if (info != Info.DETAIL) showInfo()
        jumpAfter(SEEK_HOLD_MS)
    }

    private fun jumpAfter(wait: Long) {
        seekJob?.cancel()
        seekJob = viewModelScope.launch {
            delay(wait)
            seekJob = null
            archivePos = archiveTime - archiveStart
            player.seekTo(archivePos)
        }
    }

    /** Tlačítka Play a Pauza. Živé vysílání se pauzou zastaví a pak se připojí znovu naživo. */
    private fun onMedia(code: Int) {
        val playIt = when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> true
            KeyEvent.KEYCODE_MEDIA_PAUSE -> false
            else -> paused || failed
        }
        when {
            failed -> if (playIt) connect()
            playIt != paused -> {}
            archive != null -> togglePause()
            paused -> connect()
            else -> {
                paused = true
                stopTimers()
                buffering = false
                player.stop()
                showInfo()
            }
        }
    }

    private fun togglePause() {
        paused = !paused
        player.playWhenReady = !paused
        showInfo()
    }

    // --- nastavení ---

    private fun openSetup() {
        closePanels()
        setupOpen = true
        updateServer()
    }

    fun closeSetup() {
        setupOpen = false
        playlistError = null
        updateServer()
    }

    /** Server pro telefon běží jen při otevřeném nastavení na obrazovce. */
    private fun updateServer() {
        if (setupOpen && visible) {
            if (server != null) return
            newCode()
            val s = SetupServer(
                text = { text(it) },
                code = { setupCode },
                newCode = ::newCode,
                saved = ::savedFields,
                addressOf = ::addressOf,
                isSet = { if (it) account != null else hiddenUrl.isNotEmpty() },
                upload = ::receive,
                prepare = ::prepare,
                submit = { p, e, choice -> runBlocking(Dispatchers.Main) { load(p, e, choice.off, choice.flat) } }
            )
            server = s
            setupAddress = localIp()?.let { "http://$it:${s.port}" }
        } else {
            server?.stop()
            server = null
            draft = null
            draftFile.delete()
            uploaded = null
            uploadFile.delete()
        }
    }

    private fun newCode() { setupCode = "%04d".format(SecureRandom().nextInt(10_000)) }

    // --- panely ---

    private fun closePanels() {
        listOpen = false
        epgOpen = false
        peek = false
        toolsOpen = false
        streamInfoOpen = false
        tracksOpen = false
        hideInfo()
        clearNumber()
    }

    /** Zpět zavře to, co je otevřené. false = není co zavřít. */
    fun closeTop(): Boolean {
        when {
            setupOpen && current >= 0 -> closeSetup()
            helpPage >= 0 -> closeHelp()
            number.isNotEmpty() -> clearNumber()
            peek -> peek = false
            listOpen && pinOpen && pinTarget < 0 -> closePin()
            listOpen -> listOpen = false
            epgOpen -> epgOpen = false
            toolsOpen -> toolsOpen = false
            streamInfoOpen -> streamInfoOpen = false
            tracksOpen -> tracksOpen = false
            archive != null && info != Info.DETAIL -> play(current)     // ze záznamu zpět do živého vysílání
            info != Info.NONE -> hideInfo()
            else -> return false
        }
        return true
    }

    /** Spodní panel na 5 s. U záznamu se čas počítá, až když se načte. */
    private fun showInfo() {
        info = Info.BAR
        infoJob?.cancel()
        if (archive != null && buffering) return
        infoJob = viewModelScope.launch {
            delay(INFO_MS)
            info = Info.NONE
        }
    }

    private fun showDetail() {
        infoJob?.cancel()
        resetDetail()
        info = Info.DETAIL
    }

    /** Popis začíná vždy nahoře, bez dojíždění z minula. */
    fun resetDetail() {
        if (detailTarget == 0 && detailScroll.value == 0) return
        detailTarget = 0
        detailScroll = ScrollState(0)
    }

    /** Stisk posune popis o 3 řádky, držení po jednom. */
    private fun scrollDetail(dir: Int, first: Boolean) {
        val lines = if (first) 3 else 1
        detailTarget = (detailTarget + dir * lines * detailLine).coerceIn(0, detailScroll.maxValue)
    }

    private fun hideInfo() {
        infoJob?.cancel()
        info = Info.NONE
    }

    // --- seznam kanálů a oblíbené ---

    private fun indexesOf(group: String): List<Int> =
        if (group == FAVORITES) channels.indices.filter { channels[it].uri in favorites && !locked(it) }
        else if (flat && group == ALL) channels.indices.filter { !locked(it) }
        else channels.indices.filter { channels[it].group == group }

    private fun groups(): List<String> =
        (if (indexesOf(FAVORITES).isEmpty()) emptyList() else listOf(FAVORITES)) +
            if (flat) listOf(ALL) else channels.map { it.group }.distinct()

    /** Kategorie, ve které se přepíná a listuje: bez zobrazených kategorií jen oblíbené nebo všechno. */
    private fun home(group: String): String = if (flat && group != FAVORITES) ALL else group

    private fun showGroup(group: String) {
        closePin()
        listGroup = group
        listItems = if (listLocked) emptyList() else indexesOf(group)
        listPos = listItems.indexOf(current).coerceAtLeast(0)
        listTop = fitTop(listPos, listPos, listItems.size)      // hraný kanál nahoře, jako v telefonu
    }

    /** Seznam se posune, až když označení vyjede z viditelných řádků. */
    fun fitTop(top: Int, pos: Int, size: Int): Int =
        top.coerceIn(pos - (LIST_ROWS - 1), pos).coerceIn(0, (size - LIST_ROWS).coerceAtLeast(0))

    /** Na konci seznamu skočí na druhý konec jen novým stiskem, ne držením. */
    private fun moveList(dir: Int, first: Boolean) {
        val next = listPos + dir
        if (next in listItems.indices) listPos = next
        else if (first) listPos = if (next < 0) listItems.lastIndex else 0
        listTop = fitTop(listTop, listPos, listItems.size)
    }

    /** Držení se zastaví na kraji, vlevo tedy na oblíbených. Dokola jen novým stiskem. */
    private fun moveGroup(dir: Int, first: Boolean) {
        val groups = groups()
        val next = groups.indexOf(listGroup) + dir
        if (next in groups.indices || first) showGroup(groups[(next + groups.size) % groups.size])
    }

    private fun toggleFavorite(index: Int) {
        val uri = channels[index].uri
        favorites = if (uri in favorites) favorites - uri else favorites + uri
        prefs.edit().putStringSet("favorites", favorites).apply()
        val own = home((channels.getOrNull(current) ?: channels[index]).group)
        if (current !in indexesOf(activeGroup)) activeGroup = own
        if (listGroup == FAVORITES) {
            listItems = indexesOf(FAVORITES)
            if (listItems.isEmpty()) showGroup(own)
            else {
                listPos = listPos.coerceAtMost(listItems.lastIndex)
                listTop = fitTop(listTop, listPos, listItems.size)
            }
        }
    }

    // --- zamčené kategorie ---

    private fun groupLocked(group: String): Boolean = locks[group].let { it != null && it !in unlocked }

    fun locked(channel: Channel): Boolean = groupLocked(channel.group)

    private fun locked(index: Int): Boolean = locked(channels[index])

    /** Zobrazená kategorie je zamčená, místo kanálů je v seznamu zámek. */
    val listLocked: Boolean get() = groupLocked(listGroup)

    val pinLength: Int get() = locks[listGroup]?.length ?: 0

    /** Spustí kanál, u zamčeného si nejdřív řekne o PIN. */
    private fun open(index: Int) {
        if (!locked(index)) {
            play(index)
            return
        }
        closePanels()
        showGroup(channels[index].group)
        pinTarget = index
        pinOpen = true
        pinDigit = 0
        listOpen = true
    }

    private fun closePin() {
        pinOpen = false
        pinTyped = ""
        pinDigit = -1
        pinWrong = false
        pinTarget = -1
    }

    /** Nahoru a dolů mění číslici. */
    private fun movePin(dir: Int) {
        if (!pinOpen) return
        pinWrong = false
        pinDigit = if (pinDigit < 0) 0 else (pinDigit - dir + 10) % 10
    }

    /** OK otevře zadávání, potom potvrzuje vybranou číslici. */
    private fun okPin() {
        if (pinOpen && pinDigit >= 0) typePin(pinDigit)
        else {
            pinOpen = true
            pinWrong = false
        }
        if (pinOpen && !pinWrong) pinDigit = 0
    }

    private fun typePin(digit: Int) {
        pinOpen = true
        pinWrong = false
        pinDigit = -1
        pinTyped += digit
        if (pinTyped.length < pinLength) return
        val pin = pinTyped
        pinTyped = ""
        if (pin != locks[listGroup]) {
            pinWrong = true
            return
        }
        unlocked = unlocked + pin
        val target = pinTarget
        showGroup(home(listGroup))
        if (target >= 0) {
            listOpen = false
            play(target, listGroup)
        }
    }

    // --- program kanálu ---

    /** Začátek dne v místním čase, 0 = dnes. */
    private fun dayStart(day: Int): Long =
        LocalDate.now().plusDays(day.toLong()).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()

    private fun openEpg() {
        hideInfo()
        showEpgDay(archive?.let { p -> EPG_DAYS.lastOrNull { dayStart(it) <= p.start } } ?: 0)
        epgOpen = true
    }

    /** Začíná na hraném pořadu (živě běžícím, jinak ze záznamu), ostatní dny od začátku. Pořad přes půlnoc je v obou dnech. */
    private fun showEpgDay(day: Int) {
        val from = dayStart(day)
        val to = dayStart(day + 1)
        epgDay = day
        epgItems = guide[channels[current]].orEmpty().filter { it.end > from && it.start < to }
        val played = epgItems.indexOfFirst { it.start == archive?.start }
        epgPos = if (played >= 0) played
            else if (day == 0) epgItems.indexOfFirst { it.end > now }.let { if (it < 0) epgItems.lastIndex else it }
                .coerceAtLeast(0) else 0
        epgTop = fitTop(epgPos, epgPos, epgItems.size)
    }

    private fun moveEpg(dir: Int) {
        if (epgPos + dir !in epgItems.indices) return
        epgPos += dir
        epgTop = fitTop(epgTop, epgPos, epgItems.size)
    }

    // --- nápověda ---

    /** Kanál pod nápovědou běží dál, jen je ztlumený. */
    private fun openHelp() {
        closePanels()
        helpPage = 0
        player.volume = 0f
        prefs.edit().putBoolean("helpSeen", true).apply()
    }

    private fun closeHelp() {
        helpPage = -1
        player.volume = 1f
    }

    /** Další ukázka, na poslední stránce se zastaví. */
    fun nextHelp() {
        if (helpPage in 0 until HELP_PAGES - 1) helpPage++
    }

    private fun onHelpKey(code: Int, press: Boolean): Boolean {
        // hlasitost, Zpět a ostatní nechat systému
        if (code !in OK_KEYS && code !in KEYS && digitOf(code) == null && Tool.entries.none { it.key == code }) return false
        if (press) when {
            code == KeyEvent.KEYCODE_DPAD_LEFT -> helpPage = (helpPage - 1).coerceAtLeast(0)
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> nextHelp()
            code in OK_KEYS -> if (helpPage == HELP_PAGES - 1) closeHelp() else nextHelp()
        }
        return true
    }

    // --- zvuk a titulky ---

    private fun trackRows(column: Int): Int = when {
        column == 1 -> textTracks.size + 1
        tsAudio.isNotEmpty() -> tsAudio.size
        else -> audioTracks.size
    }

    /** Řádek s právě použitou stopou. */
    fun activeTrack(column: Int): Int = when {
        column == 1 -> textTracks.indexOfFirst { it.isSelected } + 1
        tsAudio.isNotEmpty() -> tsActive
        else -> audioTracks.indexOfFirst { it.isSelected }
    }

    private fun showTrackColumn(column: Int) {
        trackColumn = column
        trackPos = activeTrack(column).coerceAtLeast(0)
        trackTop = fitTop(0, trackPos, trackRows(column))
    }

    private fun moveTrack(dir: Int) {
        if (trackPos + dir !in 0 until trackRows(trackColumn)) return
        trackPos += dir
        trackTop = fitTop(trackTop, trackPos, trackRows(trackColumn))
    }

    /** Použije označenou stopu a zapamatuje si ji pro kanál, panel zůstane otevřený. */
    private fun selectTrack() {
        if (trackColumn == 0 && tsAudio.isNotEmpty()) {
            selectTsAudio()
            return
        }
        val type = if (trackColumn == 0) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val tracks = if (trackColumn == 0) audioTracks else textTracks
        val group = tracks.getOrNull(if (trackColumn == 0) trackPos else trackPos - 1)
        if (group == null && trackColumn == 0) return
        val saved = if (group == null) NO_SUBTITLES
            else "${trackId(group)}#${tracks.filter { trackId(it) == trackId(group) }.indexOf(group)}"
        trackPrefs.edit().putString(trackKey(type), saved).apply()
        applyTrack(type, group)
    }

    /** Jinou stopu z TS dostane přehrávač jen novým načtením streamu, záznam pokračuje ze stejného místa. */
    private fun selectTsAudio() {
        if (trackPos == tsActive) return
        trackPrefs.edit().putString(trackKey(C.TRACK_TYPE_AUDIO), tsAudio[trackPos].id).apply()
        tsActive = trackPos
        updateArchiveTime()
        buffering = true
        startStream()
        startTimers()
    }

    private fun trackKey(type: Int) = "$type ${channels.getOrNull(current)?.uri}"

    private fun savedTrack(type: Int): String? = trackPrefs.getString(trackKey(type), null)

    /** Stopa se pozná podle jazyka, názvu a určení, číslo v přehrávači se může mezi spuštěními změnit. */
    private fun trackId(group: Tracks.Group): String =
        group.getTrackFormat(0).let { "${it.language}|${it.label}|${it.roleFlags}" }

    /** Vrátí stopu, kterou si uživatel na kanálu dřív zvolil. Když ve streamu není, zůstane výchozí. */
    private fun restoreTrack(type: Int, tracks: List<Tracks.Group>) {
        val saved = savedTrack(type) ?: return
        val same = tracks.filter { trackId(it) == saved.substringBeforeLast('#') }
        val group = same.getOrNull(saved.substringAfterLast('#').toIntOrNull() ?: 0) ?: same.firstOrNull() ?: return
        if (!group.isSelected) applyTrack(type, group)
    }

    private fun applyTrack(type: Int, group: Tracks.Group?) {
        val params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type, group == null)
        if (group != null) params.setOverrideForType(
            TrackSelectionOverride(group.mediaTrackGroup, (0 until group.length).filter { group.isTrackSupported(it) }))
        player.trackSelectionParameters = params.build()
    }

    // --- tlačítko INFO ---

    /** Zobrazí nebo schová detail: v seznamu místo něj, jinak se spodním panelem. */
    private fun toggleDetail() {
        when {
            peek -> peek = false
            listOpen && listItems.isNotEmpty() || epgOpen && epgItems.isNotEmpty() -> {
                resetDetail()
                peek = true
            }
            listOpen || epgOpen || failed -> {}
            info == Info.DETAIL -> hideInfo()
            else -> {
                closePanels()
                showDetail()
            }
        }
    }

    /** Pořad ve spodním panelu a v detailu: běžící nebo ze záznamu, a ten po něm. */
    fun shownProgrammes(channel: Channel): Pair<Programme?, Programme?> {
        val p = archive ?: return programmes(channel)
        val list = guide[channel].orEmpty()
        // po obnově EPG má pořad popis na jiném místě v souboru
        return (list.firstOrNull { it.start == p.start } ?: p) to list.firstOrNull { it.start >= p.end }
    }

    /** Jde pořad přehrát ze záznamu? */
    fun playable(channel: Channel, p: Programme): Boolean = channel.catchupSource != null && p.start <= now

    /** Pořad označený v seznamu a ten po něm. */
    fun peekedProgrammes(): Pair<Programme?, Programme?> {
        if (listOpen) return channels.getOrNull(listItems.getOrElse(listPos) { -1 })?.let { programmes(it) } ?: (null to null)
        val p = epgItems.getOrNull(epgPos) ?: return null to null
        return p to guide[channels[current]]?.firstOrNull { it.start >= p.end }
    }

    // --- číslo kanálu ---

    /** Kanál k rozepsanému číslu, null = neexistuje. */
    fun typedChannel(): Channel? = number.toIntOrNull()?.let { channels.getOrNull(numbers.indexOf(it)) }

    private fun onDigit(d: Int) {
        if (listOpen && listLocked) {
            typePin(d)
            return
        }
        if (number.isEmpty() && d == 0) {       // 0 = předchozí hraný kanál
            closePanels()
            if (previous >= 0) open(previous)
            return
        }
        closePanelsExceptNumber()
        number += d
        numberJob?.cancel()
        if (number.length == NUMBER_DIGITS) confirmNumber()
        else numberJob = viewModelScope.launch {
            delay(NUMBER_MS)
            confirmNumber()
        }
    }

    private fun closePanelsExceptNumber() {
        val n = number
        closePanels()
        number = n
    }

    private fun confirmNumber() {
        val index = numbers.indexOf(number.toInt())
        clearNumber()
        if (index in channels.indices && (index != current || failed || archive != null)) open(index)
    }

    private fun clearNumber() {
        numberJob?.cancel()
        number = ""
    }

    // --- ovladač ---

    /** Klávesy ovladače mimo nastavení. Zpět řeší BackHandler v PlayerScreen. */
    fun onKey(e: KeyEvent): Boolean {
        if (setupOpen || channels.isEmpty()) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = e.repeatCount == 0
        if (current < 0 && !listOpen && helpPage < 0) {     // všechny kanály jsou zamčené, bez PINu není co ovládat
            if (down && first && (e.keyCode in OK_KEYS || e.keyCode in KEYS)) playLast()
            return e.keyCode in OK_KEYS || e.keyCode in KEYS
        }
        if (e.keyCode in MEDIA_KEYS) {
            if (down && first && helpPage < 0 && current >= 0) onMedia(e.keyCode)
            return true
        }
        if (helpPage >= 0) return onHelpKey(e.keyCode, down && first)
        if (e.keyCode in OK_KEYS) {
            if (down && first) {
                okJob?.cancel()
                okJob = viewModelScope.launch {
                    delay(LONG_PRESS_MS)
                    okJob = null
                    onLongOk()
                }
            } else if (!down) okJob?.let {
                it.cancel()
                okJob = null
                onOk()
            }
            return true
        }
        digitOf(e.keyCode)?.let {
            if (down && first) onDigit(it)
            return true
        }
        Tool.entries.firstOrNull { it.key == e.keyCode }?.let {
            if (down && first) useTool(it)
            return true
        }
        if (e.keyCode !in KEYS) return false
        if (!down) {
            if (seekJob != null) jumpAfter(SEEK_WAIT_MS)
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> onVertical(-1, first)
            KeyEvent.KEYCODE_DPAD_DOWN -> onVertical(1, first)
            KeyEvent.KEYCODE_DPAD_LEFT -> onHorizontal(-1, first)
            KeyEvent.KEYCODE_DPAD_RIGHT -> onHorizontal(1, first)
            KeyEvent.KEYCODE_CHANNEL_UP -> if (!listOpen && first) switchChannel(1)
            KeyEvent.KEYCODE_CHANNEL_DOWN -> if (!listOpen && first) switchChannel(-1)
            KeyEvent.KEYCODE_MENU -> if (first) openTools()
            KeyEvent.KEYCODE_INFO -> if (first) toggleDetail()
        }
        return true
    }

    /** Nahoru: spodní panel, podruhé detail. Dolů: program kanálu. V detailu posouvá popis. */
    private fun onVertical(dir: Int, first: Boolean) {
        when {
            peek -> scrollDetail(dir, first)
            listOpen && listLocked -> movePin(dir)
            listOpen -> moveList(dir, first)
            epgOpen -> moveEpg(dir)
            tracksOpen -> moveTrack(dir)
            toolsOpen || streamInfoOpen -> {}
            info == Info.DETAIL -> scrollDetail(dir, first)
            !first -> {}
            dir > 0 -> openEpg()
            info == Info.NONE -> showInfo()
            else -> showDetail()
        }
    }

    private fun onHorizontal(dir: Int, first: Boolean) {
        when {
            peek -> {}
            listOpen -> moveGroup(dir, first)
            epgOpen -> if (first && epgDay + dir in EPG_DAYS) showEpgDay(epgDay + dir)
            toolsOpen -> tool = Tool.entries[(tool.ordinal + dir + Tool.entries.size) % Tool.entries.size]
            tracksOpen -> showTrackColumn(if (dir < 0) 0 else 1)
            archive != null -> seekArchive(dir, first)
            first -> switchChannel(dir)
        }
    }

    private fun onOk() {
        when {
            number.isNotEmpty() -> confirmNumber()
            peek -> {}
            listOpen && listLocked -> okPin()
            listOpen -> {
                listOpen = false
                listItems.getOrNull(listPos)?.let {
                    if (it != current || failed) play(it, listGroup) else if (it in indexesOf(listGroup)) activeGroup = listGroup
                }
            }
            epgOpen -> epgItems.getOrNull(epgPos)?.let {
                if (!playable(channels[current], it)) return
                if (it.start == archive?.start && !failed) epgOpen = false else playArchive(it)
            }
            toolsOpen -> {
                toolsOpen = tool == Tool.LOOK       // vzhled jde přepínat tam a zpátky
                useTool(tool)
            }
            tracksOpen -> selectTrack()
            failed -> if (archive == null) play(current) else connect()
            archive != null -> togglePause()
            else -> {
                hideInfo()
                streamInfoOpen = false
                showGroup(activeGroup)
                listOpen = true
            }
        }
    }

    /** V seznamu přidá/odebere oblíbený, na hlavní obrazovce otevře horní panel. */
    private fun onLongOk() {
        if (peek) return
        if (listOpen) listItems.getOrNull(listPos)?.let { toggleFavorite(it) }
        else if (!epgOpen) openTools()
    }

    private fun openTools() {
        closePanels()
        tool = Tool.CLOCK
        toolsOpen = true
    }

    private fun useTool(t: Tool) {
        when (t) {
            Tool.CLOCK -> {
                clockOn = !clockOn
                prefs.edit().putBoolean("clock", clockOn).apply()
            }
            Tool.TRACKS -> {
                val open = tracksOpen
                closePanels()
                if (!open && !failed) {
                    showTrackColumn(0)
                    tracksOpen = true
                }
            }
            Tool.STREAM_INFO -> {
                val open = streamInfoOpen
                closePanels()
                streamInfoOpen = !open
            }
            Tool.LOOK -> {
                blueLook = !blueLook
                prefs.edit().putBoolean("blue", blueLook).apply()
            }
            Tool.SETTINGS -> openSetup()
            Tool.HELP -> openHelp()
        }
    }
}
