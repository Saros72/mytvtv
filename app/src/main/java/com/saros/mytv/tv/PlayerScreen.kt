package com.saros.mytv.tv

import android.app.Activity
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(vm: MainViewModel, onExit: () -> Unit) {
    val channel = vm.channels.getOrNull(vm.current)
    val context = LocalContext.current

    // jako v telefonu: načítání (i při startu) se ukáže až po 1,2 s, do té doby zůstává poslední obraz
    var loaderDue by remember { mutableStateOf(false) }
    LaunchedEffect(vm.buffering, vm.current) {
        loaderDue = false
        if (vm.buffering || vm.current < 0) {
            delay(1200)
            loaderDue = true
        }
    }

    // při přehrávání a v nápovědě se nespustí spořič
    val window = (context as Activity).window
    val playing = vm.helpPage >= 0 || channel != null && !vm.failed && !vm.setupOpen && !vm.paused
    LaunchedEffect(playing) {
        if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // Zpět dvakrát do 2 s ukončí aplikaci
    var lastBack by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lastBack) {
        if (lastBack > 0) {
            delay(2000)
            lastBack = 0
        }
    }
    BackHandler {
        when {
            vm.closeTop() -> {}
            channel == null || lastBack > 0 -> onExit()
            else -> lastBack = System.currentTimeMillis()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setKeepContentOnPlayerReset(true)   // při přepnutí zůstane poslední obraz
                    player = vm.player
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (vm.radio && channel != null && !vm.failed) RadioScreen(channel.title, vm.song, vm.levels)

        if (!vm.setupOpen) when {
            channel == null -> if (loaderDue && vm.channels.isEmpty()) Loader(stringResource(R.string.loading_channels))
            vm.failed -> ErrorPanel(channel.title)
            vm.buffering && loaderDue -> Loader(channel.title)
        }
        if (channel != null && !vm.setupOpen) Overlays(vm, channel)
        if (vm.peek) Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center
        ) {
            val (programme, next) = vm.peekedProgrammes()
            InfoDetail(vm, programme, next)
        }
        else if (vm.listOpen) ChannelList(vm)
        else if (vm.epgOpen && channel != null) EpgList(vm, channel)
        if (vm.setupOpen) SetupScreen(vm)
        if (vm.helpPage >= 0) HelpScreen(vm.helpPage, vm::nextHelp)
        if (lastBack > 0 && vm.info == Info.NONE) Hint(
            stringResource(R.string.press_back_again),
            Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp)
        )
    }
}

@Composable
private fun Loader(title: String) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp))
        }
    }
}

/** Panely nad obrazem. Okraje 48 × 27 dp, aby je TV neořízla. */
@Composable
private fun Overlays(vm: MainViewModel, channel: Channel) {
    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
        if (vm.clockOn) ClockPanel(vm.now, Modifier.align(Alignment.TopStart))
        if (vm.toolsOpen) ToolsPanel(vm.tool, vm.clockOn, Modifier.align(Alignment.TopCenter))
        if (vm.number.isNotEmpty()) NumberPanel(
            vm.number,
            vm.typedChannel()?.let { if (vm.locked(it)) stringResource(R.string.category_locked) else it.title },
            Modifier.align(Alignment.Center)
        )
        if (vm.tracksOpen) TracksPanel(vm, Modifier.align(Alignment.Center))
        if (vm.paused && !vm.tracksOpen && !vm.buffering && !vm.failed && !vm.listOpen && !vm.epgOpen && !vm.peek && vm.info != Info.DETAIL)
            PauseIcon(Modifier.align(Alignment.Center))
        if (vm.streamInfoOpen) {
            DisposableEffect(Unit) {
                vm.meter.start()
                onDispose { vm.meter.stop() }
            }
            var tick by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(1000)
                    tick++
                }
            }
            val size = remember { intArrayOf(6) }       // počet řádků; při přepínání se panel nezmenšuje
            // klíč: po přepnutí a každou sekundu se údaje načtou znovu
            key(tick, vm.buffering) { StreamInfoPanel(vm.player, vm.meter, size, Modifier.align(Alignment.Center)) }
        }
        if (vm.info != Info.NONE && !vm.listOpen && !vm.epgOpen && !vm.failed) {
            val (programme, next) = vm.shownProgrammes(channel)
            Column(
                modifier = Modifier.align(Alignment.BottomCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (vm.info == Info.DETAIL) InfoDetail(vm, programme, next)
                InfoBar(vm, channel, programme)
            }
        }
    }
}

@Composable
private fun ErrorPanel(title: String) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .background(PanelBg, RoundedCornerShape(10.dp))
                .border(1.dp, CardActive, RoundedCornerShape(10.dp))
                .padding(vertical = 32.dp, horizontal = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.stream_unavailable), color = ErrorRed, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(title, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(top = 10.dp))
            Text(stringResource(R.string.ok_retry), color = Color.White.copy(alpha = 0.65f), fontSize = 16.sp,
                modifier = Modifier.padding(top = 20.dp))
        }
    }
}
