package com.saros.mytv.tv

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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

private val KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
    KeyEvent.KEYCODE_MENU
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("mytv", Context.MODE_PRIVATE)
    private val playlistFile = File(app.filesDir, "playlist.m3u")

    // playlist
    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var playlistError by mutableStateOf<String?>(null)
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

    // panely
    var setupOpen by mutableStateOf(false)
        private set
    var setupAddress by mutableStateOf<String?>(null)       // http://IP:port, null = TV není v síti
        private set
    var setupCode by mutableStateOf("")
        private set
    var infoOpen by mutableStateOf(false)                   // spodní panel s názvem kanálu
        private set
    var listOpen by mutableStateOf(false)
        private set
    var listGroup by mutableStateOf("")
        private set
    var listItems by mutableStateOf<List<Int>>(emptyList())     // indexy kanálů v zobrazené kategorii
        private set
    var listPos by mutableIntStateOf(0)
        private set

    private var groups: List<String> = emptyList()
    private var asHls = false
    private var visible = false
    private var timers: Job? = null
    private var infoJob: Job? = null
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
        else viewModelScope.launch { load(playlistUrl, epgUrl) }
    }

    // --- playlist ---

    /** Načte a uloží playlist. Vrací text chyby, null = v pořádku. */
    private suspend fun load(playlistInput: String, epgInput: String): String? {
        if (loading) return "Playlist se právě načítá."
        val url = withScheme(playlistInput)
        loading = true
        playlistError = null
        try {
            val list = withContext(Dispatchers.IO) { fetchPlaylist(url) }
            prefs.edit().putString("playlist", url).putString("epg", withScheme(epgInput)).apply()
            useChannels(list)
        } catch (e: Exception) {
            // server zrovna neodpovídá: použije se naposledy stažený playlist
            val saved = if (url == playlistUrl && channels.isEmpty())
                withContext(Dispatchers.IO) { readPlaylist(playlistFile) } else emptyList()
            if (saved.isNotEmpty()) useChannels(saved)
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
        if (playlist.isNotBlank()) viewModelScope.launch { load(playlist, epg) }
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

    private fun useChannels(list: List<Channel>) {
        val last = prefs.getString("lastUri", null)
        channels = list
        groups = list.map { it.group }.distinct()
        closeSetup()
        listOpen = false
        play(list.indexOfFirst { it.uri == last }.coerceAtLeast(0))
    }

    // --- přehrávání ---

    fun play(index: Int) {
        val ch = channels.getOrNull(index) ?: return
        current = index
        prefs.edit().putString("lastUri", ch.uri).apply()
        if (!visible) return            // playlist se načetl až po odchodu z aplikace
        failed = false
        buffering = true
        asHls = false
        startStream()
        startTimers()
        showInfo()
    }

    private fun showInfo() {
        infoOpen = true
        infoJob?.cancel()
        infoJob = viewModelScope.launch {
            delay(INFO_MS)
            infoOpen = false
        }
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

    /** Vpravo/vlevo: další/předchozí kanál ve stejné kategorii. */
    private fun switchChannel(dir: Int) {
        val group = channels.getOrNull(current)?.group ?: return
        val items = indexesOf(group)
        play(items[(items.indexOf(current) + dir + items.size) % items.size])
    }

    fun onStart() {
        visible = true
        if (current >= 0) play(current)
        updateServer()
    }

    /** Žádné přehrávání na pozadí. */
    fun onStop() {
        visible = false
        stopTimers()
        player.stop()
        updateServer()
    }

    override fun onCleared() {
        server?.stop()
        player.release()
    }

    // --- panely a ovladač ---

    private fun openSetup() {
        listOpen = false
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
                submit = { p, e -> runBlocking(Dispatchers.Main) { load(p, e) } }
            )
            server = s
            setupAddress = localIp()?.let { "http://$it:${s.port}" }
        } else {
            server?.stop()
            server = null
        }
    }

    private fun newCode() { setupCode = "%04d".format(SecureRandom().nextInt(10_000)) }

    fun closeList() { listOpen = false }

    private fun indexesOf(group: String) = channels.indices.filter { channels[it].group == group }

    private fun showGroup(group: String) {
        listGroup = group
        listItems = indexesOf(group)
        listPos = listItems.indexOf(current).coerceAtLeast(0)
    }

    /** Klávesy ovladače mimo zadávání playlistu. Zpět řeší BackHandler v PlayerScreen. */
    fun onKey(e: KeyEvent): Boolean {
        if (setupOpen || channels.isEmpty()) return false
        val first = e.repeatCount == 0      // držení tlačítka platí jen pro pohyb v seznamu
        if (e.keyCode !in KEYS) return false
        if (e.action != KeyEvent.ACTION_DOWN) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (listOpen) moveList(-1, first)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (listOpen) moveList(1, first)
            KeyEvent.KEYCODE_CHANNEL_UP -> if (!listOpen && first) switchChannel(1)
            KeyEvent.KEYCODE_CHANNEL_DOWN -> if (!listOpen && first) switchChannel(-1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (listOpen) moveGroup(-1) else if (first) switchChannel(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (listOpen) moveGroup(1) else if (first) switchChannel(1)
            KeyEvent.KEYCODE_MENU -> if (first) openSetup()
            else -> if (first) onOk()
        }
        return true
    }

    private fun onOk() {
        when {
            listOpen -> {
                listOpen = false
                listItems.getOrNull(listPos)?.let { if (it != current || failed) play(it) }
            }
            failed -> play(current)
            else -> {
                showGroup(channels[current].group)
                listOpen = true
            }
        }
    }

    /** Na konci seznamu skočí na druhý konec jen novým stiskem, ne držením. */
    private fun moveList(dir: Int, first: Boolean) {
        val next = listPos + dir
        if (next in listItems.indices) listPos = next
        else if (first) listPos = if (next < 0) listItems.lastIndex else 0
    }

    private fun moveGroup(dir: Int) {
        showGroup(groups[(groups.indexOf(listGroup) + dir + groups.size) % groups.size])
    }
}
