package com.saros.mytv.tv

import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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

    // jako v telefonu: načítání se ukáže až po 1,2 s, do té doby zůstává poslední obraz
    var loaderDue by remember { mutableStateOf(false) }
    LaunchedEffect(vm.buffering, vm.current) {
        loaderDue = false
        if (vm.buffering) {
            delay(1200)
            loaderDue = true
        }
    }

    // Zpět dvakrát do 2 s ukončí aplikaci
    var lastBack by remember { mutableLongStateOf(0L) }
    BackHandler {
        val now = System.currentTimeMillis()
        when {
            vm.setupOpen && channel != null -> vm.closeSetup()
            vm.listOpen -> vm.closeList()
            channel == null || now - lastBack < 2000 -> onExit()
            else -> {
                lastBack = now
                Toast.makeText(context, "Dalším stisknutím Zpět aplikaci ukončíte", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setKeepContentOnPlayerReset(true)   // při přepnutí zůstane poslední obraz
                    player = vm.player
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (!vm.setupOpen) when {
            channel == null -> Loader("Načítám kanály…")
            vm.failed -> ErrorPanel(channel.title)
            vm.buffering && loaderDue -> Loader(channel.title)
        }
        if (channel != null && vm.infoOpen && !vm.listOpen && !vm.setupOpen && !vm.failed) {
            InfoBar(channel.title, Modifier.align(Alignment.BottomCenter))
        }
        if (vm.listOpen) ChannelList(vm)
        if (vm.setupOpen) SetupScreen(vm)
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

/** Spodní panel z telefonu, zatím jen s názvem; pořad přibude s EPG. */
@Composable
private fun InfoBar(title: String, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Text(
        title, color = Teal, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = modifier
            .padding(horizontal = 48.dp, vertical = 27.dp)
            .fillMaxWidth()
            .background(PanelBg, shape)
            .border(1.dp, CardActive, shape)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    )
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
            Text("Stream nedostupný", color = ErrorRed, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(title, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(top = 10.dp))
            Text("OK = zkusit znovu", color = Color.White.copy(alpha = 0.65f), fontSize = 16.sp,
                modifier = Modifier.padding(top = 20.dp))
        }
    }
}
