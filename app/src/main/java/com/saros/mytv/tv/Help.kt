package com.saros.mytv.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

const val READ_MS = 700L            // na přečtení věty, než se tlačítko stiskne
private const val HOLD_MS = 900
const val LOOK_MS = 2400L           // na prohlédnutí výsledku

private val Background = Color(0xFF0B0F15)
private val Dark = Color(0xFF0B0F15)
val Dim = Color.White.copy(alpha = 0.6f)
private val KeyColor = Color(0xFF29313E)
private val KeyUsed = Color(0xFF374356)

private fun Modifier.at(x: Int, y: Int, w: Int, h: Int) = offset(x.dp, y.dp).size(w.dp, h.dp)

/** Nápověda: vlevo nakreslená TV s ukázkou, vpravo ovladač s tlačítkem, které ji ovládá. */
@Composable
fun HelpScreen(page: Int, onNext: () -> Unit) {
    // rozvržení je pro 960 × 540, na jinou velikost se celé zmenší nebo zvětší
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
        val scale = min(maxWidth / 960, maxHeight / 540).value
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density * scale)) {
            Box(modifier = Modifier.requiredSize(960.dp, 540.dp)) {
                key(page) {
                    if (page < HELP_STEPS.size) Demo(HELP_STEPS[page], onNext) else Overview()
                }
                Row(modifier = Modifier.at(44, 496, 620, 22), verticalAlignment = Alignment.CenterVertically) {
                    repeat(HELP_PAGES) {
                        Box(modifier = Modifier.padding(end = 8.dp).size(7.dp)
                            .background(Color.White.copy(alpha = if (it == page) 1f else 0.22f), CircleShape))
                    }
                    Text(stringResource(R.string.help_footer), color = Dim, fontSize = 13.sp, maxLines = 1,
                        textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** Přehrávání jedné ukázky, společné pro televizi i telefon. */
class DemoState(private val step: HelpStep) {
    private var index by mutableIntStateOf(0)
    private var current by mutableStateOf(step.start)
    private var pressed by mutableStateOf(false)
    private val progress = Animatable(0f)

    val frame: Frame get() = step.frames[index]
    val press: Btn? get() = if (pressed) frame.press else null
    val hold: Float get() = if (pressed && frame.hold) progress.value else 0f

    /** Obrazovka TV. Při držení šipky se záznam posouvá plynule. */
    val scene: Scene get() {
        val from = current.archive
        val to = frame.scene.archive
        return if (pressed && frame.hold && from != null && to != null) current.copy(archive = from + (to - from) * progress.value)
        else current
    }

    suspend fun play() {
        current = step.start
        pressed = false
        progress.snapTo(0f)
        step.frames.forEachIndexed { k, f ->
            index = k
            if (f.press != null) {
                delay(READ_MS)
                pressed = true
                if (f.hold) progress.animateTo(1f, tween(HOLD_MS, easing = LinearEasing)) else delay(200)
            }
            current = f.scene
            delay(250)
            pressed = false
            progress.snapTo(0f)
            delay(LOOK_MS)
        }
    }
}

@Composable
private fun Demo(step: HelpStep, onNext: () -> Unit) {
    val demo = remember { DemoState(step) }
    LaunchedEffect(Unit) {
        demo.play()
        onNext()
    }

    val frame = demo.frame
    MiniTv(demo.scene)
    Text(stringResource(step.title), color = Dim, fontSize = 15.sp, maxLines = 1,
        modifier = Modifier.offset(44.dp, 392.dp))
    Row(modifier = Modifier.offset(44.dp, 416.dp).width(630.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(frame.text), color = Color.White, fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f, fill = false))
        if (frame.replay) ReplayIcon(Modifier.padding(start = 12.dp).size(26.dp))
    }
    Remote(step.keys, demo.press, Modifier.offset(706.dp, 24.dp)) { demo.hold }
}

// --- ovladač ---

private class Key(val btn: Btn, val x: Int, val y: Int, val w: Int, val h: Int)

private val REMOTE = listOf(
    Key(Btn.RED, 22, 18, 34, 16), Key(Btn.GREEN, 64, 18, 34, 16),
    Key(Btn.YELLOW, 106, 18, 34, 16), Key(Btn.BLUE, 148, 18, 34, 16),
    Key(Btn.UP, 77, 52, 50, 42), Key(Btn.LEFT, 25, 100, 46, 50), Key(Btn.OK, 75, 98, 54, 54),
    Key(Btn.RIGHT, 133, 100, 46, 50), Key(Btn.DOWN, 77, 156, 50, 42),
    Key(Btn.BACK, 22, 236, 48, 34), Key(Btn.INFO, 78, 236, 48, 34),
    Key(Btn.CH_UP, 134, 216, 48, 34), Key(Btn.CH_DOWN, 134, 256, 48, 34)
) + (0 until 9).map { Key(Btn.entries[Btn.N1.ordinal + it], 22 + 56 * (it % 3), 306 + 42 * (it / 3), 48, 34) } +
    Key(Btn.N0, 78, 432, 48, 34)

private fun colorOf(b: Btn): Color? = when (b) {
    Btn.RED -> Color(0xFFC94A45)
    Btn.GREEN -> Color(0xFF3E9A56)
    Btn.YELLOW -> Color(0xFFD6B23C)
    Btn.BLUE -> Color(0xFF3F78C4)
    else -> null
}

/** [used] = tlačítka ukázky, null = svítí všechna. [hold] = 0–1, jak dlouho už se tlačítko drží. */
@Composable
fun Remote(used: Set<Btn>?, pressed: Btn?, modifier: Modifier, hold: () -> Float) {
    val shape = RoundedCornerShape(34.dp)
    Box(modifier = modifier.size(204.dp, 492.dp).background(Color(0xFF171C25), shape).border(1.dp, Color(0xFF2C3543), shape)) {
        Box(modifier = Modifier.at(17, 44, 170, 162).background(Color(0xFF11151C), RoundedCornerShape(81.dp)))
        for (k in REMOTE) {
            val lit = used == null || k.btn in used
            val down = k.btn == pressed
            val color = colorOf(k.btn)
            val keyShape = RoundedCornerShape(if (k.btn == Btn.OK) 27.dp else if (color != null) 6.dp else 10.dp)
            Box(
                modifier = Modifier.at(k.x, k.y, k.w, k.h).background(
                    when {
                        down -> Color.White
                        color != null -> color.copy(alpha = if (lit) 1f else 0.3f)
                        lit -> KeyUsed
                        else -> KeyColor
                    }, keyShape),
                contentAlignment = Alignment.Center
            ) {
                // stisknuté barevné tlačítko: bílý okraj, barva zůstane vidět
                if (down && color != null) Box(modifier = Modifier.fillMaxSize().padding(3.dp).background(color, RoundedCornerShape(3.dp)))
                KeyFace(k.btn, if (down) Dark else if (lit) Color.White else Color.White.copy(alpha = 0.45f), 13)
            }
        }
        val held = REMOTE.firstOrNull { it.btn == pressed }
        if (held != null) Canvas(modifier = Modifier.at(held.x + held.w / 2 - 39, held.y + held.h / 2 - 39, 78, 78)) {
            val width = 5.dp.toPx()
            if (hold() > 0f) drawArc(Accent, -90f, 360f * hold(), false, Offset(width, width),
                Size(size.width - 2 * width, size.height - 2 * width), style = Stroke(width, cap = StrokeCap.Round))
        }
    }
}

/** Popisek tlačítka: šipka, Zpět nebo text. Barevná tlačítka popisek nemají. */
@Composable
private fun KeyFace(btn: Btn, color: Color, fontSize: Int) {
    when (btn) {
        Btn.UP -> Arrow(270f, color)
        Btn.RIGHT -> Arrow(0f, color)
        Btn.DOWN -> Arrow(90f, color)
        Btn.LEFT -> Arrow(180f, color)
        Btn.BACK -> BackIcon(Modifier.size(17.dp), color)
        Btn.PLAY -> Row {
            Arrow(0f, color)
            Canvas(modifier = Modifier.padding(start = 5.dp).size(10.dp, 14.dp)) {
                for (x in listOf(0.2f, 0.8f))
                    drawLine(color, Offset(size.width * x, size.height * 0.15f), Offset(size.width * x, size.height * 0.85f), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        else -> if (btn.label.isNotEmpty())
            Text(btn.label, color = color, fontSize = fontSize.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Arrow(degrees: Float, color: Color) {
    Canvas(modifier = Modifier.size(14.dp)) {
        val w = size.width
        val points = when (degrees) {
            0f -> listOf(0.25f to 0.1f, 0.85f to 0.5f, 0.25f to 0.9f)
            90f -> listOf(0.1f to 0.25f, 0.9f to 0.25f, 0.5f to 0.85f)
            180f -> listOf(0.75f to 0.1f, 0.15f to 0.5f, 0.75f to 0.9f)
            else -> listOf(0.1f to 0.75f, 0.9f to 0.75f, 0.5f to 0.15f)
        }
        val p = Path()
        points.forEachIndexed { k, (x, y) -> if (k == 0) p.moveTo(w * x, w * y) else p.lineTo(w * x, w * y) }
        p.close()
        drawPath(p, color)
        drawPath(p, color, style = Stroke(w * 0.08f, join = StrokeJoin.Round))
    }
}

// --- nakreslená TV, vnitřek má v televizi 590 × 328 dp, v telefonu 480 × 270 dp ---

private val SHOWS = listOf(R.string.help_show_1, R.string.help_show_2, R.string.help_show_3, R.string.help_show_4)

private class Guide(val title: Int, val time: String, val replay: Boolean)

private val GUIDE = listOf(
    Guide(R.string.help_show_5, "18:00 – 19:10", true),
    Guide(R.string.help_show_6, "19:10 – 20:00", true),
    Guide(R.string.help_show_2, "20:00 – 21:35", true),
    Guide(R.string.help_show_7, "21:35 – 22:30", false)
)

@Composable
private fun channelName(channel: Int) = stringResource(R.string.help_channel, 11 + channel)

@Composable
private fun MiniTv(s: Scene) {
    val shape = RoundedCornerShape(12.dp)
    Box(modifier = Modifier.at(44, 36, 600, 338).background(Color(0xFF20262F), shape).padding(5.dp).clip(RoundedCornerShape(7.dp))) {
        TvScreen(s)
    }
}

@Composable
fun TvScreen(s: Scene) {
    Box(modifier = Modifier.fillMaxSize()) {
        Picture(s.channel)
        if (s.clock) Text("20:41", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp).panel(8.dp).padding(horizontal = 11.dp, vertical = 5.dp))
        if (s.list != null) MiniList(s, Modifier.align(Alignment.Center))
        if (s.guide != null) MiniGuide(s.channel, s.guide, Modifier.align(Alignment.Center))
        if (s.detail) MiniDetail(s.channel, Modifier.align(Alignment.TopCenter).padding(top = 18.dp))
        if (s.bar) MiniBar(s, Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp, vertical = 14.dp))
        if (s.tool != null) MiniTools(s.tool, s.clock, Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
        if (s.number.isNotEmpty()) Column(
            modifier = Modifier.align(Alignment.Center).widthIn(min = 120.dp).panel(9.dp).padding(horizontal = 24.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(s.number, color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(if (s.number == "13") channelName(2) else " ", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
        }
        if (s.paused) PauseIcon(Modifier.align(Alignment.Center).padding(bottom = 40.dp))
    }
}

/** Obraz kanálu: krajina, každý kanál má jinou barvu a slunce jinde. */
@Composable
private fun Picture(channel: Int) {
    val sky = listOf(0xFF355A6B, 0xFF4D5F86, 0xFF4F6B57, 0xFF6B5566)[channel]
    val hills = listOf(0xFF1B3442, 0xFF26324D, 0xFF263A30, 0xFF38293A)[channel]
    val sun = listOf(0.24f, 0.7f, 0.46f, 0.6f)[channel]
    Canvas(modifier = Modifier.fillMaxSize().background(Color(sky))) {
        val w = size.width
        val h = size.height
        drawCircle(Color.White.copy(alpha = 0.22f), radius = h * 0.1f, center = Offset(w * sun, h * 0.27f))
        val far = Path()
        far.moveTo(0f, h * 0.68f)
        for ((x, y) in listOf(0.18f to 0.38f, 0.32f to 0.61f, 0.5f to 0.28f, 0.72f to 0.65f, 0.85f to 0.47f, 1f to 0.67f))
            far.lineTo(w * x, h * y)
        far.lineTo(w, h)
        far.lineTo(0f, h)
        far.close()
        drawPath(far, Color(hills))
        val near = Path()
        near.moveTo(0f, h * 0.81f)
        near.cubicTo(w * 0.2f, h * 0.68f, w * 0.38f, h * 0.7f, w * 0.55f, h * 0.8f)
        near.cubicTo(w * 0.7f, h * 0.88f, w * 0.85f, h * 0.78f, w, h * 0.76f)
        near.lineTo(w, h)
        near.lineTo(0f, h)
        near.close()
        drawPath(near, Color.Black.copy(alpha = 0.28f))
    }
}

@Composable
private fun MiniBar(s: Scene, modifier: Modifier) {
    val seconds = ((s.archive ?: 0f) * HELP_LENGTH).toInt()
    Column(modifier = modifier.fillMaxWidth().panel(9.dp).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${11 + s.channel}", color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(channelName(s.channel), color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 9.dp))
            if (s.archive != null) Text(stringResource(R.string.from_archive), color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 9.dp).border(1.dp, Accent, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            Box(modifier = Modifier.weight(1f))
            if (s.archive != null) {
                BackIcon(Modifier.size(15.dp))
                Text(stringResource(R.string.live), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 5.dp, end = 10.dp))
            }
            InfoIcon(Modifier.size(15.dp), Color.White)
        }
        Row(modifier = Modifier.padding(top = 2.dp, bottom = 3.dp)) {
            Text(stringResource(if (s.archive != null) R.string.help_show_6 else SHOWS[s.channel]),
                color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(if (s.archive != null) "%d:%02d / 50 min".format(seconds / 60, seconds % 60) else "95 min",
                color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (s.archive != null) "19:10" else "20:00", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
            Canvas(modifier = Modifier.weight(1f).padding(horizontal = 10.dp).height(12.dp)) {
                val y = size.height / 2
                val r = size.height / 2
                val x = r + (size.width - 2 * r) * (s.archive ?: 0.43f)
                drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(Accent, Offset(0f, y), Offset(x, y), 3.dp.toPx(), StrokeCap.Round)
                if (s.archive != null) drawCircle(Accent, r, Offset(x, y))
            }
            Text(if (s.archive != null) "20:00" else "21:35", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
        }
    }
}

@Composable
private fun MiniDetail(channel: Int, modifier: Modifier) {
    Column(modifier = modifier.width(330.dp).panel(9.dp).padding(horizontal = 16.dp, vertical = 11.dp)) {
        Text(stringResource(SHOWS[channel]), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("20:00 – 21:35 / 95 min", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
        Text(stringResource(R.string.help_description), color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
        Box(modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.18f)))
        Text(stringResource(R.string.up_next), color = Dim, fontSize = 10.sp)
        Text(stringResource(R.string.help_show_7), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MiniTools(selected: Tool, clockOn: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(9.dp)
    Row(modifier = modifier.panel(11.dp).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (t in Tool.entries) Box(
            modifier = Modifier.size(44.dp)
                .background(if (t == selected) CardActive else Color.Transparent, shape)
                .border(2.dp, if (t == selected) Accent else Color.Transparent, shape),
            contentAlignment = Alignment.Center
        ) {
            ToolIcon(t, if (t == Tool.CLOCK && clockOn) Accent else Color.White, Modifier.size(22.dp))
        }
    }
}

@Composable
private fun MiniHeader(title: String) {
    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp).background(TopBar, RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("‹", color = Color.White, fontSize = 16.sp)
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            maxLines = 1, modifier = Modifier.weight(1f))
        Text("›", color = Color.White, fontSize = 16.sp)
    }
}

private fun Modifier.miniRow(selected: Boolean) = padding(start = 7.dp, end = 7.dp, top = 5.dp).fillMaxWidth().height(41.dp)
    .background(if (selected) CardSelected else CardBg, RoundedCornerShape(7.dp)).padding(horizontal = 11.dp)

@Composable
private fun MiniList(s: Scene, modifier: Modifier) {
    Column(modifier = modifier.width(320.dp).panel(9.dp).padding(bottom = 7.dp)) {
        MiniHeader(stringResource(if (s.movies) R.string.help_group_movies else R.string.help_group_general))
        (if (s.movies) listOf(2, 0) else listOf(0, 1, 2, 3)).forEachIndexed { row, channel ->
            Row(modifier = Modifier.miniRow(row == s.list), verticalAlignment = Alignment.CenterVertically) {
                Text("${11 + channel}", color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp, modifier = Modifier.width(32.dp))
                Text(channelName(channel), color = if (channel == s.channel) Accent else Color.White, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Star(channel == s.favorite, Modifier.size(16.dp))
                InfoIcon(Modifier.padding(start = 9.dp).size(16.dp))
            }
        }
    }
}

@Composable
private fun MiniGuide(channel: Int, selected: Int, modifier: Modifier) {
    Column(modifier = modifier.width(350.dp).panel(9.dp).padding(bottom = 7.dp)) {
        MiniHeader("${channelName(channel)}  ·  ${stringResource(R.string.today)}")
        GUIDE.forEachIndexed { row, g ->
            Row(modifier = Modifier.miniRow(row == selected), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(g.title), color = if (row == 2) Accent else Color.White, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(g.time, color = Dim, fontSize = 11.sp, modifier = Modifier.padding(end = 9.dp))
                if (g.replay) ReplayIcon(Modifier.size(17.dp)) else Box(modifier = Modifier.width(17.dp))
            }
        }
    }
}

// --- přehled ---

@Composable
private fun Overview() {
    Column(modifier = Modifier.offset(44.dp, 22.dp).width(640.dp)) {
        Text(stringResource(R.string.help_overview), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 6.dp))
        for (r in HELP_ROWS) Row(modifier = Modifier.height(31.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.width(176.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (b in r.keys) KeyCap(b)
                if (r.hold) Text(stringResource(R.string.help_hold), color = Dim, fontSize = 14.sp, maxLines = 1)
            }
            Text(stringResource(r.text), color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (r.replay) ReplayIcon(Modifier.padding(start = 9.dp).size(18.dp))
        }
        Text(stringResource(R.string.help_note), color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
    Remote(null, null, Modifier.offset(706.dp, 24.dp)) { 0f }
}

@Composable
fun KeyCap(btn: Btn) {
    val color = colorOf(btn)
    if (color != null) Box(modifier = Modifier.size(30.dp, 15.dp).background(color, RoundedCornerShape(5.dp)))
    else Box(
        modifier = Modifier.height(26.dp).widthIn(min = 34.dp).background(KeyUsed, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) { KeyFace(btn, Color.White, 13) }
}
