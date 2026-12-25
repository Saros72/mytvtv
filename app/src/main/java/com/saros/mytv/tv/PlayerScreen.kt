package com.saros.mytv.tv

import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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

@Composable
fun PlayerScreen(vm: MainViewModel, onExit: () -> Unit) {
    val channel = vm.channels.getOrNull(vm.current)
    val context = LocalContext.current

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
            vm.buffering -> Loader(channel.title)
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
