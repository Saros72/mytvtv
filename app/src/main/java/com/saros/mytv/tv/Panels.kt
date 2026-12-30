package com.saros.mytv.tv

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

fun hhmm(sec: Long): String = Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).format(HHMM)

private fun times(p: Programme) = "${hhmm(p.start)} – ${hhmm(p.end)} / ${(p.end - p.start) / 60} min"

fun Modifier.panel(radius: Dp = 12.dp) = this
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

/** Průběh záznamu s posuvníkem. V rezervě před a za pořadem stojí jezdec na kraji. */
@Composable
private fun SeekRow(p: Programme, time: Long, modifier: Modifier) {
    val progress = ((time - p.start).toFloat() / (p.end - p.start)).coerceIn(0f, 1f)
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(hhmm(p.start), color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp)
        Canvas(modifier = Modifier.weight(1f).padding(horizontal = 12.dp).height(14.dp)) {
            val y = size.height / 2
            val r = size.height / 2
            val x = r + (size.width - 2 * r) * progress
            val w = 3.dp.toPx()
            drawLine(Color.White.copy(alpha = 0.2f), Offset(w / 2, y), Offset(size.width - w / 2, y), w, StrokeCap.Round)
            drawLine(Accent, Offset(w / 2, y), Offset(x, y), w, StrokeCap.Round)
            drawCircle(Accent, r, Offset(x, y))
        }
        Text(hhmm(p.end), color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp)
    }
}

/** 5:30 nebo 1:05:30, před začátkem pořadu -2:30 */
private fun position(sec: Long): String {
    val s = abs(sec)
    return (if (sec < 0) "-" else "") +
        if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

/**
 * Spodní panel: číslo, kanál, pořad s délkou a průběh. Vpravo nad délkou hvězdička a ikona tlačítka INFO.
 * Při záznamu místo hvězdičky štítek, posuvník a ikona tlačítka Zpět (do živého vysílání).
 */
@Composable
fun InfoBar(vm: MainViewModel, channel: Channel, programme: Programme?) {
    val archive = vm.archive != null
    val time = vm.archiveTime / 1000
    Column(modifier = Modifier.fillMaxWidth().panel().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${vm.numbers[vm.current]}", color = Color.White.copy(alpha = 0.5f), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 12.dp))
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(channel.title, color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (archive) Text(stringResource(R.string.from_archive), color = Accent, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.padding(start = 12.dp).border(1.dp, Accent, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp))
            }
            if (archive) {
                BackIcon(Modifier.padding(start = 12.dp).size(18.dp))
                Text(stringResource(R.string.live), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, modifier = Modifier.padding(start = 6.dp, end = 8.dp))
            }
            if (!archive && channel.uri in vm.favorites) Star(true, Modifier.padding(start = 12.dp).size(18.dp))
            if (programme != null) InfoIcon(Modifier.padding(start = 12.dp).size(18.dp), Color.White)
        }
        Row(modifier = Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(programme?.title ?: " ", color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (programme != null) Text(
                (if (archive) "${position(time - programme.start)} / " else "") + "${(programme.end - programme.start) / 60} min",
                color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp, modifier = Modifier.padding(start = 24.dp))
        }
        if (archive && programme != null) SeekRow(programme, time, Modifier.padding(top = 6.dp))
        else ProgressRow(programme, vm.now, Accent, 14, Modifier.padding(top = 6.dp))
    }
}

/** Detail pořadu nad spodním panelem. Název a následující pořad stojí, posouvá se jen popis. */
@Composable
fun InfoDetail(vm: MainViewModel, programme: Programme?, next: Programme?) {
    val scroll = vm.detailScroll
    val desc = remember(programme) { vm.description(programme) }
    val density = LocalDensity.current
    val line = with(density) { ceil(DESC_LINE.toPx()).toInt() }
    SideEffect { vm.detailLine = line }
    LaunchedEffect(scroll, vm.detailTarget) { scroll.animateScrollTo(vm.detailTarget, tween(180, easing = LinearOutSlowInEasing)) }
    LaunchedEffect(programme?.start) { vm.resetDetail() }       // začal další pořad

    Column(
        modifier = Modifier
            .fillMaxWidth(0.67f)
            .panel()
            .padding(start = 20.dp, top = 14.dp, bottom = 14.dp, end = 14.dp)
    ) {
        if (programme != null) {
            Text(programme.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(times(programme), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp,
                modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // jen celé řádky, aby poslední nebyl oříznutý při žádné velikosti písma
                .heightIn(max = with(density) { (line * DESC_ROWS).toDp() })
                .scrollbar(scroll)
                .padding(end = 18.dp)
                .verticalScroll(scroll)
        ) {
            if (desc.isEmpty()) Text(stringResource(R.string.no_description),
                color = Color.White.copy(alpha = 0.5f), style = DESC_STYLE, fontStyle = FontStyle.Italic)
            else Text(desc, color = Color.White.copy(alpha = 0.85f), style = DESC_STYLE)
        }
        if (next != null) {
            Box(modifier = Modifier.padding(top = 12.dp, bottom = 10.dp).fillMaxWidth().height(1.dp)
                .background(Color.White.copy(alpha = 0.15f)))
            Text(stringResource(R.string.up_next), color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
            Text(next.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(times(next), color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp,
                modifier = Modifier.padding(top = 3.dp))
        }
    }
}

private const val DESC_ROWS = 6         // viditelné řádky popisu
private val DESC_LINE = 22.sp
private val DESC_STYLE = TextStyle(
    fontSize = 16.sp,
    lineHeight = DESC_LINE,
    // všechny řádky stejně vysoké, i první a poslední
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
)

/** Posuvník vpravo, jen když se text nevejde. */
private fun Modifier.scrollbar(state: ScrollState) = drawWithContent {
    drawContent()
    val max = state.maxValue
    if (max in 1 until Int.MAX_VALUE) {
        val w = 4.dp.toPx()
        val x = size.width - w
        val thumb = (size.height * size.height / (size.height + max)).coerceAtLeast(24.dp.toPx())
        val y = (size.height - thumb) * state.value / max
        drawRoundRect(Color.White.copy(alpha = 0.15f), Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
        drawRoundRect(Accent, Offset(x, y), Size(w, thumb), CornerRadius(w / 2))
    }
}

/** Horní panel s ikonami z telefonu (bez Chromecastu) a nápovědou. */
@Composable
fun ToolsPanel(selected: Tool, clockOn: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Row(modifier = modifier.panel(14.dp).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in Tool.entries) {
            val color = if (t == Tool.CLOCK && clockOn) Accent else Color.White
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(if (t == selected) CardActive else Color.Transparent, shape)
                    .border(2.dp, if (t == selected) Accent else Color.Transparent, shape),
                contentAlignment = Alignment.Center
            ) {
                ToolIcon(t, color, Modifier.size(28.dp))
            }
        }
    }
}

@Composable
fun ClockPanel(now: Long, modifier: Modifier) {
    Text(hhmm(now), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.panel(10.dp).padding(horizontal = 14.dp, vertical = 6.dp))
}

/** Rozepsané číslo kanálu, pod ním název, na který se přepne. */
@Composable
fun NumberPanel(number: String, title: String?, modifier: Modifier) {
    Column(
        modifier = modifier.widthIn(min = 170.dp, max = 320.dp).panel().padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(number, color = Accent, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text(title ?: stringResource(R.string.no_channel), color = Color.White.copy(alpha = if (title == null) 0.5f else 0.85f),
            fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Krátká zpráva dole uprostřed. */
@Composable
fun Hint(text: String, modifier: Modifier) {
    Text(text, color = Color.White, fontSize = 16.sp,
        modifier = modifier.panel(22.dp).padding(horizontal = 22.dp, vertical = 10.dp))
}

/** Zvukové stopy a titulky vedle sebe, použitá stopa tyrkysově. */
@Composable
fun TracksPanel(vm: MainViewModel, modifier: Modifier) {
    val audio = if (vm.tsAudio.isEmpty()) vm.audioTracks.mapIndexed { i, g -> trackName(g, i) }
        else vm.tsAudio.mapIndexed { i, t ->
            val name = languageName(t.language) ?: stringResource(R.string.track, i + 1)
            "$name, ${if (t.described) stringResource(R.string.audio_description) else t.codec}"
        }
    val text = listOf(stringResource(R.string.subtitles_off)) + vm.textTracks.mapIndexed { i, g -> trackName(g, i) }
    Row(modifier = modifier.panel().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TrackColumn(vm, 0, stringResource(R.string.audio), audio)
        TrackColumn(vm, 1, stringResource(R.string.subtitles), text)
    }
}

@Composable
private fun TrackColumn(vm: MainViewModel, column: Int, title: String, names: List<String>) {
    val active = vm.activeTrack(column)
    val focused = column == vm.trackColumn
    val top = if (focused) vm.trackTop else vm.fitTop(0, active.coerceAtLeast(0), names.size)
    Column(modifier = Modifier.width(280.dp)) {
        Text(title, color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp,
            modifier = Modifier.padding(start = 14.dp, top = 2.dp, bottom = 6.dp))
        for (i in top until (top + LIST_ROWS).coerceAtMost(names.size)) Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(vertical = 3.dp)
                .background(if (focused && i == vm.trackPos) CardSelected else CardBg, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(names[i], color = if (i == active) Accent else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** „Čeština, 5.1“: jazyk nebo název ze streamu, u zvuku navíc kanály nebo popis pro nevidomé. */
@Composable
private fun trackName(group: Tracks.Group, index: Int): String {
    val f = group.getTrackFormat(0)
    val name = languageName(f.language) ?: f.label ?: stringResource(R.string.track, index + 1)
    if (group.type != C.TRACK_TYPE_AUDIO) return name
    val detail = if (f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0) stringResource(R.string.audio_description)
        else channelsName(f.channelCount)
    return listOfNotNull(name, detail).joinToString(", ")
}

/** Název jazyka v řeči aplikace, null = neuvedený nebo neznámý kód. */
private fun languageName(code: String?): String? {
    val tag = Util.normalizeLanguageCode(code ?: return null)
    val name = Locale.forLanguageTag(tag).displayLanguage
    return if (tag == C.LANGUAGE_UNDETERMINED || name.isEmpty() || name == tag) null else name.replaceFirstChar { it.uppercase() }
}

private fun channelsName(count: Int): String? = when (count) {
    in Int.MIN_VALUE..0 -> null
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$count"
}

@Composable
fun StreamInfoPanel(player: ExoPlayer, meter: VideoMeter, size: IntArray, modifier: Modifier) {
    val rows = streamRows(player, meter.read(), stringResource(R.string.stream_direct))
    size[0] = maxOf(size[0], rows.size)
    Column(modifier = modifier.width(440.dp).panel().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text(stringResource(R.string.stream_info), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp))
        for (i in 0 until size[0]) {
            val row = rows.getOrNull(i)
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(row?.let { stringResource(it.first) } ?: "", color = Color.White.copy(alpha = 0.6f), fontSize = 16.sp,
                    modifier = Modifier.weight(1f))
                Text(row?.second ?: "", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            }
        }
    }
}

/** [measured] = změřený datový tok a snímky, null = ještě se měří. Datový tok uvedený ve streamu bývá i se zvukem nebo chybí. */
private fun streamRows(player: ExoPlayer, measured: Pair<Int, Int>?, direct: String): List<Pair<Int, String>> {
    val video = playing(player, C.TRACK_TYPE_VIDEO, player.videoFormat)
    val audio = playing(player, C.TRACK_TYPE_AUDIO, player.audioFormat)
    if (video == null && audio == null) return emptyList()
    val rows = ArrayList<Pair<Int, String>>()
    rows += R.string.stream_type to when (player.currentMediaItem?.localConfiguration?.mimeType) {
        MimeTypes.APPLICATION_M3U8 -> "HLS"
        MimeTypes.APPLICATION_MPD -> "MPEG-DASH"
        else -> direct
    }
    video?.let { f ->
        val w = if (f.width > 0) f.width else player.videoSize.width
        val h = if (f.height > 0) f.height else player.videoSize.height
        if (w > 0 && h > 0) rows += R.string.resolution to "$w × $h"
        val fps = measured?.second ?: f.frameRate.roundToInt()
        rows += R.string.frame_rate to if (fps > 0) "$fps fps" else "…"
        codecName(f.sampleMimeType)?.let { rows += R.string.video_codec to it }
        rows += R.string.video_bitrate to (measured?.let { bitrate(it.first) } ?: "…")
    }
    audio?.let { f ->
        codecName(f.sampleMimeType)?.let { rows += R.string.audio_codec to it }
        channelsName(f.channelCount)?.let { rows += R.string.audio_channels to it }
        if (f.sampleRate > 0) rows += R.string.sample_rate to "${f.sampleRate / 1000.0} kHz"
        bitrate(if (f.averageBitrate > 0) f.averageBitrate else f.peakBitrate)?.let { rows += R.string.audio_bitrate to it }
    }
    return rows
}

/** U adaptivního streamu je vybraných kvalit víc, platí ta, která právě hraje ([now]). */
private fun playing(player: Player, type: Int, now: Format?): Format? {
    val selected = player.currentTracks.groups.filter { it.type == type }
        .flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { g.getTrackFormat(it) } }
    return if (selected.size > 1) now ?: selected.last() else selected.firstOrNull()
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

private fun bitrate(b: Int): String? = when {
    b <= 0 -> null
    b >= 1_000_000 -> String.format(Locale.US, "%.1f Mb/s", b / 1_000_000.0)
    else -> "${b / 1000} kb/s"
}

@Composable
fun ToolIcon(tool: Tool, color: Color, modifier: Modifier) {
    Canvas(modifier = modifier) {
        when (tool) {
            Tool.CLOCK -> drawClock(color)
            Tool.TRACKS -> drawTracks(color)
            Tool.STREAM_INFO -> drawInfo(color)
            Tool.LOOK -> drawDrop(color)
            Tool.SETTINGS -> drawSliders(color)
            Tool.HELP -> drawHelp(color)
        }
    }
}

/** Vzhled: kapka barvy, pravá půlka vyplněná. */
private fun DrawScope.drawDrop(c: Color) {
    val w = size.width
    val right = Path().apply {
        moveTo(w * 0.5f, w * 0.08f)
        cubicTo(w * 0.63f, w * 0.28f, w * 0.82f, w * 0.43f, w * 0.82f, w * 0.625f)
        cubicTo(w * 0.82f, w * 0.8f, w * 0.68f, w * 0.94f, w * 0.5f, w * 0.94f)
    }
    val left = Path().apply {
        moveTo(w * 0.5f, w * 0.08f)
        cubicTo(w * 0.37f, w * 0.28f, w * 0.18f, w * 0.43f, w * 0.18f, w * 0.625f)
        cubicTo(w * 0.18f, w * 0.8f, w * 0.32f, w * 0.94f, w * 0.5f, w * 0.94f)
    }
    val line = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(left, c, style = line)
    drawPath(right, c, style = line)
    drawPath(right.apply { close() }, c)
}

/** Hvězdička: oblíbený bílá, jinak jen obrys stejný jako u ikony info. */
@Composable
fun Star(favorite: Boolean, modifier: Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val p = Path()
        for (k in 0 until 10) {
            val r = if (k % 2 == 0) w * 0.5f else w * 0.22f
            val a = Math.toRadians(-90.0 + k * 36.0)
            val x = w / 2 + r * cos(a).toFloat()
            val y = w * 0.51f + r * sin(a).toFloat()
            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        if (favorite) drawPath(p, Color.White)
        drawPath(p, Color.White.copy(alpha = if (favorite) 1f else 0.65f),
            style = Stroke(width = w * 0.09f, join = StrokeJoin.Round))
    }
}

/** Ikona tlačítka INFO, písmeno i v kruhu. */
@Composable
fun InfoIcon(modifier: Modifier, color: Color = Color.White.copy(alpha = 0.65f)) {
    Canvas(modifier = modifier) { drawInfo(color) }
}

/** Ikona tlačítka Zpět: šipka doleva s ohybem. */
@Composable
fun BackIcon(modifier: Modifier, color: Color = Color.White) {
    Canvas(modifier = modifier) {
        val w = size.width
        val p = Path()
        p.moveTo(w * 0.36f, w * 0.1f)
        p.lineTo(w * 0.1f, w * 0.36f)
        p.lineTo(w * 0.36f, w * 0.62f)
        p.moveTo(w * 0.1f, w * 0.36f)
        p.lineTo(w * 0.62f, w * 0.36f)
        p.cubicTo(w * 0.98f, w * 0.36f, w * 0.98f, w * 0.88f, w * 0.62f, w * 0.88f)
        p.lineTo(w * 0.36f, w * 0.88f)
        drawPath(p, color, style = Stroke(w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Zámek u zamčené kategorie. */
@Composable
fun LockIcon(modifier: Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val c = Color.White.copy(alpha = 0.75f)
        val p = Path()
        p.moveTo(w * 0.32f, w * 0.44f)
        p.lineTo(w * 0.32f, w * 0.3f)
        p.cubicTo(w * 0.32f, w * 0.06f, w * 0.68f, w * 0.06f, w * 0.68f, w * 0.3f)
        p.lineTo(w * 0.68f, w * 0.44f)
        drawPath(p, c, style = Stroke(w * 0.07f))
        drawRoundRect(c, Offset(w * 0.2f, w * 0.44f), Size(w * 0.6f, w * 0.44f), CornerRadius(w * 0.08f), style = Stroke(w * 0.07f))
        drawLine(c, Offset(w / 2, w * 0.61f), Offset(w / 2, w * 0.71f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
    }
}

/** Pozastavený záznam, stejná ikona jako v telefonu. */
@Composable
fun PauseIcon(modifier: Modifier) {
    Box(modifier = modifier.size(76.dp).panel(16.dp), contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            repeat(2) { Box(modifier = Modifier.size(width = 8.dp, height = 28.dp).background(Accent, RoundedCornerShape(2.dp))) }
        }
    }
}

/** Zpětné sledování ⏪, stejná ikona jako v telefonu. */
@Composable
fun ReplayIcon(modifier: Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        for (x in listOf(0.05f, 0.5f)) {
            val p = Path()
            p.moveTo(w * (x + 0.45f), w * 0.22f)
            p.lineTo(w * x, w * 0.5f)
            p.lineTo(w * (x + 0.45f), w * 0.78f)
            p.close()
            drawPath(p, Color.White.copy(alpha = 0.8f))
        }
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

/** Zvuk a titulky: reproduktor a pod ním řádek titulků. */
private fun DrawScope.drawTracks(c: Color) {
    val w = size.width
    val stroke = Stroke(w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val speaker = Path()
    speaker.moveTo(w * 0.08f, w * 0.25f)
    speaker.lineTo(w * 0.22f, w * 0.25f)
    speaker.lineTo(w * 0.42f, w * 0.09f)
    speaker.lineTo(w * 0.42f, w * 0.61f)
    speaker.lineTo(w * 0.22f, w * 0.45f)
    speaker.lineTo(w * 0.08f, w * 0.45f)
    speaker.close()
    drawPath(speaker, c, style = stroke)
    val waves = Path()
    waves.moveTo(w * 0.57f, w * 0.23f)
    waves.cubicTo(w * 0.63f, w * 0.31f, w * 0.63f, w * 0.39f, w * 0.57f, w * 0.47f)
    waves.moveTo(w * 0.72f, w * 0.12f)
    waves.cubicTo(w * 0.84f, w * 0.27f, w * 0.84f, w * 0.43f, w * 0.72f, w * 0.58f)
    drawPath(waves, c, style = stroke)
    drawLine(c, Offset(w * 0.08f, w * 0.86f), Offset(w * 0.56f, w * 0.86f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    drawLine(c, Offset(w * 0.74f, w * 0.86f), Offset(w * 0.92f, w * 0.86f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
}

private fun DrawScope.drawHelp(c: Color) {
    val w = size.width
    drawCircle(c, radius = w * 0.45f, style = Stroke(w * 0.09f))
    val p = Path()
    p.moveTo(w * 0.36f, w * 0.4f)
    p.cubicTo(w * 0.36f, w * 0.2f, w * 0.65f, w * 0.2f, w * 0.65f, w * 0.4f)
    p.cubicTo(w * 0.65f, w * 0.5f, w * 0.5f, w * 0.48f, w * 0.5f, w * 0.6f)
    drawPath(p, c, style = Stroke(w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(c, radius = w * 0.055f, center = Offset(w / 2, w * 0.75f))
}

/** Nastavení: tři posuvníky. */
private fun DrawScope.drawSliders(c: Color) {
    val w = size.width
    val r = w * 0.11f
    for ((y, x) in listOf(0.18f to 0.68f, 0.5f to 0.32f, 0.82f to 0.6f)) {
        drawCircle(c, radius = r, center = Offset(w * x, w * y), style = Stroke(w * 0.09f))
        drawLine(c, Offset(w * 0.08f, w * y), Offset(w * x - r, w * y), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        drawLine(c, Offset(w * x + r, w * y), Offset(w * 0.92f, w * y), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    }
}
