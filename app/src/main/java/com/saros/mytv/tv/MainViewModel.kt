package com.saros.mytv.tv

import android.app.Application
import android.content.Context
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
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.SecureRandom

private const val RETRY_MS = 6_000L
private const val TIMEOUT_MS = 20_000L
private const val INFO_MS = 5_000L
private const val LONG_PRESS_MS = 500L
private const val NUMBER_MS = 2_000L
private const val NUMBER_DIGITS = 5
private const val DAY_MS = 24 * 3600_000L
private const val HOUR_MS = 3600_000L

const val FAVORITES = "Oblíbené"

private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
private val KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
    KeyEvent.KEYCODE_MENU
)

private fun digitOf(code: Int): Int? = when (code) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

/** Horní panel, zleva doprava. */
enum class Tool { CLOCK, STREAM_INFO, SETTINGS }

/** Spodní panel: nic, pořad, pořad s detailem. */
enum class Info { NONE, BAR, DETAIL }

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("mytv", Context.MODE_PRIVATE)
    private val playlistFile = File(app.filesDir, "playlist.m3u")
    private val epgFile = File(app.filesDir, "epg.bin")

    // playlist a EPG
    var channels by mutableStateOf<List<Channel>>(emptyList())      // číslo kanálu = pořadí v playlistu od 1
        private set
    var loading by mutableStateOf(false)
        private set
    var playlistError by mutableStateOf<String?>(null)
        private set
    var epg by mutableStateOf<Epg>(emptyMap())
        private set
    var epgStatus by mutableStateOf<String?>(null)
        private set
    var now by mutableLongStateOf(System.currentTimeMillis() / 1000)
        private set
    val playlistUrl: String get() = prefs.getString("playlist", null) ?: ""
    val epgUrl: String get() = prefs.getString("epg", null) ?: ""

    // přehrávání
    var current by mutableIntStateOf(-1)
        private set
    var buffering by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var favorites by mutableStateOf(prefs.getStringSet("favorites", null)?.toSet() ?: emptySet())   // adresy kanálů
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
    val detailScroll = ScrollState(0)
    var toolsOpen by mutableStateOf(false)
        private set
    var tool by mutableStateOf(Tool.CLOCK)                  // označená ikona
        private set
    var streamInfoOpen by mutableStateOf(false)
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

    private var activeGroup = ""        // kategorie, ve které se přepíná vlevo/vpravo
    private var previous = -1           // předchozí hraný kanál (tlačítko 0)
    private var asHls = false
    private var visible = false
    private var timers: Job? = null
    private var infoJob: Job? = null
    private var numberJob: Job? = null
    private var okJob: Job? = null
    private var clockJob: Job? = null
    private var epgJob: Job? = null
    private var epgTried = 0L
    private var server: SetupServer? = null

    val player: ExoPlayer = ExoPlayer.Builder(app, TunedMediaSourceFactory(app))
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
                }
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
        if (playlistUrl.isEmpty()) setupOpen = true
        else viewModelScope.launch { load(playlistUrl, epgUrl, fresh = false) }
    }

    // --- playlist ---

    /** Načte a uloží playlist. Vrací text chyby, null = v pořádku. */
    private suspend fun load(playlistInput: String, epgInput: String, fresh: Boolean): String? {
        if (loading) return "Playlist se právě načítá."
        val url = withScheme(playlistInput)
        loading = true
        playlistError = null
        try {
            val list = withContext(Dispatchers.IO) { fetchPlaylist(url) }
            prefs.edit().putString("playlist", url).putString("epg", withScheme(epgInput)).apply()
            useChannels(list, fresh)
        } catch (e: Exception) {
            // server zrovna neodpovídá: použije se naposledy stažený playlist
            val saved = if (url == playlistUrl && channels.isEmpty())
                withContext(Dispatchers.IO) { readPlaylist(playlistFile) } else emptyList()
            if (saved.isNotEmpty()) useChannels(saved, fresh)
            else {
                playlistError = "Playlist se nepodařilo načíst (${e.message ?: e.javaClass.simpleName})"
                openSetup()
            }
        } finally {
            loading = false
        }
        return playlistError
    }

    private fun withScheme(address: String): String {
        val a = address.trim()
        return if (a.isEmpty() || "://" in a) a else "http://$a"
    }

    /** Záložní zadání ovladačem. */
    fun submit(playlist: String, epg: String) {
        if (playlist.isNotBlank()) viewModelScope.launch { load(playlist, epg, fresh = true) }
    }

    private fun fetchPlaylist(url: String): List<Channel> {
        val tmp = File(playlistFile.path + ".tmp")
        download(url, tmp)
        val list = readPlaylist(tmp)
        if (list.isEmpty()) throw IOException("nejsou v něm žádné kanály")
        tmp.renameTo(playlistFile)
        return list
    }

    private fun readPlaylist(file: File): List<Channel> =
        if (file.exists()) file.useLines { parseM3u(it) } else emptyList()

    private fun useChannels(list: List<Channel>, fresh: Boolean) {
        val last = prefs.getString("lastUri", null)
        channels = list
        previous = -1
        activeGroup = prefs.getString("lastGroup", null) ?: ""
        closeSetup()
        listOpen = false
        play(list.indexOfFirst { it.uri == last }.coerceAtLeast(0))
        viewModelScope.launch {
            if (!fresh) {
                epg = withContext(Dispatchers.IO) { readEpg(epgFile) }
                if (epg.isNotEmpty()) epgStatus = epgSummary()
            }
            updateEpg(force = fresh)
        }
    }

    // --- EPG ---

    /** Stáhne EPG jednou denně, po chybě to zkusí znovu za hodinu. */
    private fun updateEpg(force: Boolean) {
        val time = System.currentTimeMillis()
        if (epgUrl.isEmpty()) {
            if (force) { epgJob?.cancel(); epgFile.delete(); epg = emptyMap(); epgStatus = null }
            return
        }
        if (!force) {
            if (epgJob?.isActive == true || time - epgTried < HOUR_MS) return
            if (time - epgFile.lastModified() in 0 until DAY_MS) return
        }
        epgJob?.cancel()
        epgTried = time
        epgStatus = "EPG se stahuje…"
        val wanted = channels.mapNotNull { it.epgId?.lowercase() }.toSet()
        epgJob = viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { fetchEpg(epgUrl, wanted, time / 1000) }
                epg = data
                epgStatus = epgSummary()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                epgStatus = "EPG se nepodařilo načíst (${e.message ?: e.javaClass.simpleName})"
            }
        }
    }

    private fun epgSummary() =
        "EPG: program má ${channels.count { epg.containsKey(it.epgId?.lowercase()) }} z ${channels.size} kanálů"

    private fun fetchEpg(url: String, wanted: Set<String>, from: Long): Epg {
        val tmp = File(epgFile.path + ".download")
        try {
            download(url, tmp)
            val data = parseXmltv(tmp, wanted, from - 3600, from + 3 * 24 * 3600)
            if (data.isEmpty()) throw IOException("není v něm žádný kanál z playlistu")
            saveEpg(data, epgFile)
            return data
        } finally {
            tmp.delete()
        }
    }

    /** Právě běžící a následující pořad. */
    fun programmes(channel: Channel): Pair<Programme?, Programme?> {
        val list = epg[channel.epgId?.lowercase()] ?: return null to null
        val cur = list.firstOrNull { it.start <= now && now < it.end }
        return cur to list.firstOrNull { it.start >= (cur?.end ?: now) }
    }

    // --- přehrávání ---

    fun play(index: Int, group: String = activeGroup) {
        val ch = channels.getOrNull(index) ?: return
        if (current >= 0 && index != current) previous = current
        current = index
        activeGroup = if (index in indexesOf(group)) group else ch.group
        prefs.edit().putString("lastUri", ch.uri).putString("lastGroup", activeGroup).apply()
        if (!visible) return            // playlist se načetl až po odchodu z aplikace
        failed = false
        buffering = true
        asHls = false
        startStream()
        startTimers()
        if (!toolsOpen && !streamInfoOpen) showInfo()
    }

    private fun startStream() {
        val uri = channels.getOrNull(current)?.uri ?: return
        val mime = when {
            asHls || ".m3u8" in uri -> MimeTypes.APPLICATION_M3U8
            ".mpd" in uri -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        player.setMediaItem(MediaItem.Builder().setUri(uri).setMimeType(mime).build())
        player.prepare()
        player.play()
    }

    /** Každých 6 s nové připojení, po 20 s chyba. */
    private fun startTimers() {
        stopTimers()
        timers = viewModelScope.launch {
            launch {
                while (true) {
                    delay(RETRY_MS)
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
        if (current >= 0) play(current)
        updateServer()
        clockJob = viewModelScope.launch {
            while (true) {
                val t = System.currentTimeMillis() / 1000 / 10 * 10     // stačí po 10 s
                if (t != now) {
                    now = t
                    if (channels.isNotEmpty()) updateEpg(force = false)
                }
                delay(1000)
            }
        }
    }

    /** Žádné přehrávání na pozadí. */
    fun onStop() {
        visible = false
        okJob?.cancel()
        clockJob?.cancel()
        stopTimers()
        player.stop()
        updateServer()
    }

    override fun onCleared() {
        server?.stop()
        player.release()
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
                code = { setupCode },
                newCode = ::newCode,
                saved = { playlistUrl to epgUrl },
                submit = { p, e -> runBlocking(Dispatchers.Main) { load(p, e, fresh = true) } }
            )
            server = s
            setupAddress = localIp()?.let { "http://$it:${s.port}" }
        } else {
            server?.stop()
            server = null
        }
    }

    private fun newCode() { setupCode = "%04d".format(SecureRandom().nextInt(10_000)) }

    // --- panely ---

    private fun closePanels() {
        listOpen = false
        toolsOpen = false
        streamInfoOpen = false
        hideInfo()
        clearNumber()
    }

    /** Zpět zavře to, co je otevřené. false = není co zavřít. */
    fun closeTop(): Boolean {
        when {
            setupOpen && current >= 0 -> closeSetup()
            number.isNotEmpty() -> clearNumber()
            listOpen -> listOpen = false
            toolsOpen -> toolsOpen = false
            streamInfoOpen -> streamInfoOpen = false
            info != Info.NONE -> hideInfo()
            else -> return false
        }
        return true
    }

    private fun showInfo() {
        info = Info.BAR
        infoJob?.cancel()
        infoJob = viewModelScope.launch {
            delay(INFO_MS)
            info = Info.NONE
        }
    }

    private fun showDetail() {
        infoJob?.cancel()
        detailScroll.dispatchRawDelta(-detailScroll.value.toFloat())
        info = Info.DETAIL
    }

    private fun hideInfo() {
        infoJob?.cancel()
        info = Info.NONE
    }

    // --- seznam kanálů a oblíbené ---

    private fun indexesOf(group: String): List<Int> =
        if (group == FAVORITES) channels.indices.filter { channels[it].uri in favorites }
        else channels.indices.filter { channels[it].group == group }

    private fun groups(): List<String> =
        (if (indexesOf(FAVORITES).isEmpty()) emptyList() else listOf(FAVORITES)) + channels.map { it.group }.distinct()

    private fun showGroup(group: String) {
        listGroup = group
        listItems = indexesOf(group)
        listPos = listItems.indexOf(current).coerceAtLeast(0)
    }

    /** Na konci seznamu skočí na druhý konec jen novým stiskem, ne držením. */
    private fun moveList(dir: Int, first: Boolean) {
        val next = listPos + dir
        if (next in listItems.indices) listPos = next
        else if (first) listPos = if (next < 0) listItems.lastIndex else 0
    }

    private fun moveGroup(dir: Int) {
        val groups = groups()
        showGroup(groups[(groups.indexOf(listGroup) + dir + groups.size) % groups.size])
    }

    private fun toggleFavorite(index: Int) {
        val uri = channels[index].uri
        favorites = if (uri in favorites) favorites - uri else favorites + uri
        prefs.edit().putStringSet("favorites", favorites).apply()
        val own = channels[current].group
        if (current !in indexesOf(activeGroup)) activeGroup = own
        if (listGroup == FAVORITES) {
            listItems = indexesOf(FAVORITES)
            if (listItems.isEmpty()) showGroup(own) else listPos = listPos.coerceAtMost(listItems.lastIndex)
        }
    }

    // --- číslo kanálu ---

    private fun onDigit(d: Int) {
        if (number.isEmpty() && d == 0) {       // 0 = předchozí hraný kanál
            closePanels()
            if (previous >= 0) play(previous)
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
        val index = number.toInt() - 1
        clearNumber()
        if (index in channels.indices && (index != current || failed)) play(index)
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
        if (e.keyCode !in KEYS) return false
        if (!down) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> onVertical(-1, first)
            KeyEvent.KEYCODE_DPAD_DOWN -> onVertical(1, first)
            KeyEvent.KEYCODE_DPAD_LEFT -> onHorizontal(-1, first)
            KeyEvent.KEYCODE_DPAD_RIGHT -> onHorizontal(1, first)
            KeyEvent.KEYCODE_CHANNEL_UP -> if (!listOpen && first) switchChannel(1)
            KeyEvent.KEYCODE_CHANNEL_DOWN -> if (!listOpen && first) switchChannel(-1)
            KeyEvent.KEYCODE_MENU -> if (first) openTools()
        }
        return true
    }

    /** Nahoru: spodní panel, podruhé detail. V detailu nahoru/dolů posouvá popis. */
    private fun onVertical(dir: Int, first: Boolean) {
        when {
            listOpen -> moveList(dir, first)
            toolsOpen || streamInfoOpen -> {}
            info == Info.DETAIL -> detailScroll.dispatchRawDelta(dir * 60f)
            dir < 0 && first -> if (info == Info.NONE) showInfo() else showDetail()
        }
    }

    private fun onHorizontal(dir: Int, first: Boolean) {
        when {
            listOpen -> moveGroup(dir)
            toolsOpen -> tool = Tool.entries[(tool.ordinal + dir + Tool.entries.size) % Tool.entries.size]
            first -> switchChannel(dir)
        }
    }

    private fun onOk() {
        when {
            number.isNotEmpty() -> confirmNumber()
            listOpen -> {
                listOpen = false
                listItems.getOrNull(listPos)?.let {
                    if (it != current || failed) play(it, listGroup) else if (it in indexesOf(listGroup)) activeGroup = listGroup
                }
            }
            toolsOpen -> useTool()
            streamInfoOpen -> streamInfoOpen = false
            failed -> play(current)
            else -> {
                hideInfo()
                showGroup(activeGroup)
                listOpen = true
            }
        }
    }

    /** V seznamu přidá/odebere oblíbený, na hlavní obrazovce otevře horní panel. */
    private fun onLongOk() {
        if (listOpen) listItems.getOrNull(listPos)?.let { toggleFavorite(it) }
        else openTools()
    }

    private fun openTools() {
        closePanels()
        tool = Tool.CLOCK
        toolsOpen = true
    }

    private fun useTool() {
        toolsOpen = false
        when (tool) {
            Tool.CLOCK -> {
                clockOn = !clockOn
                prefs.edit().putBoolean("clock", clockOn).apply()
            }
            Tool.STREAM_INFO -> streamInfoOpen = true
            Tool.SETTINGS -> openSetup()
        }
    }
}
