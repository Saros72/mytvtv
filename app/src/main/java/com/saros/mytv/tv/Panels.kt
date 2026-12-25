package com.saros.mytv.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

fun hhmm(sec: Long): String = Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).format(HHMM)

private fun times(p: Programme) = "${hhmm(p.start)} – ${hhmm(p.end)} / ${(p.end - p.start) / 60} min"

private fun Modifier.panel(radius: Dp = 12.dp) = this
    .background(PanelBg, RoundedCornerShape(radius))
    .border(1.dp, CardActive, RoundedCornerShape(radius))

/** Začátek, průběh a konec pořadu. */
@Composable
fun ProgressRow(p: Programme?, now: Long, color: Color, fontSize: Int, modifier: Modifier = Modifier) {
    val progress = if (p == null) 0f else ((now - p.start).toFloat() / (p.end - p.start)).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(2.dp)
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(p?.let { hhmm(it.start) } ?: " ", color = Color.White.copy(alpha = 0.5f), fontSize = fontSize.sp)
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .height(3.dp)
                .background(Color.White.copy(alpha = 0.2f), shape)
        ) {
            Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(progress).background(color, shape))
        }
        Text(p?.let { hhmm(it.end) } ?: " ", color = Color.White.copy(alpha = 0.5f), fontSize = fontSize.sp)
    }
}

/** Spodní panel: číslo, kanál, pořad a průběh. */
@Composable
fun InfoBar(number: Int, channel: Channel, favorite: Boolean, programme: Programme?, now: Long, modifier: Modifier) {
    Column(modifier = modifier.fillMaxWidth().panel().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$number", color = Color.White.copy(alpha = 0.5f), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 12.dp))
            Text(channel.title, color = Teal, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (favorite) Star(Modifier.padding(start = 10.dp).size(16.dp))
        }
        Text(programme?.title ?: " ", color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        ProgressRow(programme, now, Teal, 14, Modifier.padding(top = 6.dp))
    }
}

/** Detail pořadu nad spodním panelem; dlouhý popis se posouvá nahoru/dolů. */
@Composable
fun InfoDetail(vm: MainViewModel, programme: Programme?, next: Programme?) {
    Column(
        modifier = Modifier
            .fillMaxWidth(0.67f)
            .heightIn(max = 280.dp)
            .panel()
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .verticalScroll(vm.detailScroll)
    ) {
        if (programme == null) {
            Text("Popis není k dispozici", color = Color.White.copy(alpha = 0.5f), fontSize = 18.sp,
                fontStyle = FontStyle.Italic, modifier = Modifier.padding(vertical = 16.dp))
        } else {
            Text(programme.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(times(programme), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp,
                modifier = Modifier.padding(top = 3.dp))
            if (programme.desc.isNotEmpty()) Text(programme.desc, color = Color.White.copy(alpha = 0.85f),
                fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (next != null) {
            Text("NÁSLEDUJE", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp,
                modifier = Modifier.padding(top = 14.dp, bottom = 3.dp))
            Text(next.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(times(next), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp,
                modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** Horní panel s ikonami z telefonu (bez Chromecastu). */
@Composable
fun ToolsPanel(selected: Tool, clockOn: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Row(modifier = modifier.panel(14.dp).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in Tool.entries) {
            val color = if (t == Tool.CLOCK && clockOn) Teal else Color.White
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(if (t == selected) CardActive else Color.Transparent, shape)
                    .border(2.dp, if (t == selected) Teal else Color.Transparent, shape),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(28.dp)) {
                    when (t) {
                        Tool.CLOCK -> drawClock(color)
                        Tool.STREAM_INFO -> drawInfo(color)
                        Tool.SETTINGS -> drawGear(color)
                    }
                }
            }
        }
    }
}

@Composable
fun ClockPanel(now: Long, modifier: Modifier) {
    Text(hhmm(now), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.panel(10.dp).padding(horizontal = 14.dp, vertical = 6.dp))
}

/** Rozepsané číslo kanálu s názvem, na který se přepne. */
@Composable
fun NumberPanel(number: String, title: String?, modifier: Modifier) {
    Column(
        modifier = modifier.width(240.dp).panel().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(number, color = Teal, fontSize = 40.sp, fontWeight = FontWeight.Bold)
        Text(title ?: "Kanál neexistuje", color = Color.White.copy(alpha = if (title == null) 0.5f else 0.85f),
            fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun StreamInfoPanel(player: Player, modifier: Modifier) {
    val rows = streamRows(player)
    Column(modifier = modifier.width(440.dp).panel().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text("Informace o streamu", color = Teal, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp))
        if (rows.isEmpty()) Text("Údaje zatím nejsou k dispozici", color = Color.White.copy(alpha = 0.5f),
            fontSize = 16.sp, fontStyle = FontStyle.Italic)
        for ((label, value) in rows) {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(label, color = Color.White.copy(alpha = 0.6f), fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            }
        }
    }
}

private fun streamRows(player: Player): List<Pair<String, String>> {
    var video: Format? = null
    var audio: Format? = null
    for (g in player.currentTracks.groups) for (i in 0 until g.length) {
        if (!g.isTrackSelected(i)) continue
        if (g.type == C.TRACK_TYPE_VIDEO) video = g.getTrackFormat(i)
        if (g.type == C.TRACK_TYPE_AUDIO) audio = g.getTrackFormat(i)
    }
    if (video == null && audio == null) return emptyList()
    val rows = ArrayList<Pair<String, String>>()
    rows += "Typ streamu" to when (player.currentMediaItem?.localConfiguration?.mimeType) {
        MimeTypes.APPLICATION_M3U8 -> "HLS"
        MimeTypes.APPLICATION_MPD -> "MPEG-DASH"
        else -> "Přímý stream"
    }
    video?.let { f ->
        val w = if (f.width > 0) f.width else player.videoSize.width
        val h = if (f.height > 0) f.height else player.videoSize.height
        if (w > 0 && h > 0) rows += "Rozlišení" to "$w × $h"
        if (f.frameRate > 0) rows += "Snímková frekvence" to "${f.frameRate.roundToInt()} fps"
        codecName(f.sampleMimeType)?.let { rows += "Video kodek" to it }
        bitrate(f)?.let { rows += "Video datový tok" to it }
    }
    audio?.let { f ->
        codecName(f.sampleMimeType)?.let { rows += "Audio kodek" to it }
        if (f.channelCount > 0) rows += "Zvukové kanály" to when (f.channelCount) {
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${f.channelCount}"
        }
        if (f.sampleRate > 0) rows += "Vzorkování" to "${f.sampleRate / 1000.0} kHz"
        bitrate(f)?.let { rows += "Audio datový tok" to it }
    }
    return rows
}

private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    MimeTypes.VIDEO_H264 -> "H.264 (AVC)"
    MimeTypes.VIDEO_H265 -> "H.265 (HEVC)"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_AC3 -> "AC-3"
    MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
    MimeTypes.AUDIO_OPUS -> "Opus"
    else -> mime.substringAfter('/')
}

private fun bitrate(f: Format): String? {
    val b = if (f.averageBitrate > 0) f.averageBitrate else f.peakBitrate
    return when {
        b <= 0 -> null
        b >= 1_000_000 -> String.format(Locale.US, "%.1f Mb/s", b / 1_000_000.0)
        else -> "${b / 1000} kb/s"
    }
}

/** Žlutá hvězdička oblíbeného kanálu. */
@Composable
fun Star(modifier: Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val p = Path()
        for (k in 0 until 10) {
            val r = if (k % 2 == 0) w * 0.5f else w * 0.22f
            val a = Math.toRadians(-90.0 + k * 36.0)
            val x = w / 2 + r * cos(a).toFloat()
            val y = w * 0.54f + r * sin(a).toFloat()
            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        drawPath(p, StarColor)
        drawPath(p, StarColor, style = Stroke(width = w * 0.08f, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawClock(c: Color) {
    val w = size.width
    drawCircle(c, radius = w * 0.45f, style = Stroke(w * 0.09f))
    drawLine(c, center, Offset(w / 2, w * 0.2f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    drawLine(c, center, Offset(w * 0.7f, w * 0.58f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
}

private fun DrawScope.drawInfo(c: Color) {
    val w = size.width
    drawCircle(c, radius = w * 0.45f, style = Stroke(w * 0.09f))
    drawCircle(c, radius = w * 0.055f, center = Offset(w / 2, w * 0.3f))
    drawLine(c, Offset(w / 2, w * 0.45f), Offset(w / 2, w * 0.73f), strokeWidth = w * 0.1f, cap = StrokeCap.Round)
}

private fun DrawScope.drawGear(c: Color) {
    val w = size.width
    drawCircle(c, radius = w * 0.2f, style = Stroke(w * 0.09f))
    for (k in 0 until 8) {
        val a = Math.toRadians(k * 45.0)
        val d = Offset(cos(a).toFloat(), sin(a).toFloat())
        drawLine(c, center + d * (w * 0.32f), center + d * (w * 0.45f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
    }
    drawCircle(c, radius = w * 0.34f, style = Stroke(w * 0.08f))
}
