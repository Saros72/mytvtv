package com.saros.mytv.tv

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.exp

/** Místo obrazu, když kanál posílá jen zvuk. Dole zůstává místo na informační panel. */
@Composable
fun RadioScreen(title: String, song: String, levels: AudioLevels) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0B0F15)).padding(bottom = 90.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 640.dp))
        Text(song.ifEmpty { " " }, color = Color.White.copy(alpha = 0.6f), fontSize = 22.sp, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 640.dp).padding(top = 4.dp))
        Bars(levels, Modifier.padding(top = 32.dp).size(640.dp, 140.dp))
    }
}

/** Sloupce podle zvuku: uprostřed hloubky, ke krajům výšky. Rychle vyskočí a pomaleji klesají. */
@Composable
private fun Bars(levels: AudioLevels, modifier: Modifier) {
    val target = remember { FloatArray(BANDS) }
    val shown = remember { FloatArray(BANDS) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(levels) {
        while (true) withFrameNanos { time ->
            val seconds = if (frame == 0L) 0f else (time - frame) / 1e9f
            levels.read(target, SystemClock.elapsedRealtime())
            for (b in 0 until BANDS)
                shown[b] += (target[b] - shown[b]) * (1 - exp(-seconds / if (target[b] > shown[b]) 0.03f else 0.16f))
            frame = time
        }
    }
    Canvas(modifier = modifier) {
        if (frame < 0L) return@Canvas       // čtení času tady znamená překreslení v každém snímku
        val step = size.width / (2 * BANDS)
        val width = step / 2
        for (b in 0 until BANDS) {
            val half = (size.height - width) / 2 * shown[b]
            for (x in listOf(size.width / 2 - (b + 0.5f) * step, size.width / 2 + (b + 0.5f) * step))
                drawLine(Accent, Offset(x, size.height / 2 - half - 0.5f), Offset(x, size.height / 2 + half + 0.5f), width, StrokeCap.Round)
        }
    }
}
