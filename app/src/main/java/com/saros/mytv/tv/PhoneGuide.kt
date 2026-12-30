package com.saros.mytv.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor

private const val TYPE_MS = 45L
private const val AGAIN_MS = 500L           // pauza, než se ukázka spustí znovu
private const val QR_CELLS = 25             // tolik čtverečků má na šířku kód ukázkové adresy

private val PhoneBg = Color(0xFF0B0F15)
private val Shell = Color(0xFF171C25)
private val Edge = Color(0xFF2C3543)
private val Tile = Color(0xFF1E2530)

// úvod, instalace a playlist, ukázky ovládání, přehled
private val PAGES = 1 + PHONE_STEPS.size + HELP_STEPS.size + 1

/** Návod v telefonu, listuje se prstem. */
@Composable
fun PhoneGuide() {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    fun open(page: Int) { scope.launch { pager.animateScrollToPage(page) } }
    BackHandler(enabled = pager.currentPage > 0) { open(pager.currentPage - 1) }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(PhoneBg).safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        // na tabletu zůstane úzký sloupec
        Column(modifier = Modifier.fillMaxHeight().width(min(maxWidth, maxHeight * 0.62f))) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                val playing = pager.settledPage == page
                val help = page - 1 - PHONE_STEPS.size
                when {
                    page == 0 -> Intro()
                    help < 0 -> PhonePage(PHONE_STEPS[page - 1], playing)
                    help < HELP_STEPS.size -> RemotePage(HELP_STEPS[help], playing)
                    else -> OverviewPage()
                }
            }
            Row(modifier = Modifier.fillMaxWidth().height(60.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(PAGES) {
                    Box(modifier = Modifier.padding(end = 7.dp).size(7.dp)
                        .background(Color.White.copy(alpha = if (it == pager.currentPage) 1f else 0.22f), CircleShape))
                }
                Box(modifier = Modifier.weight(1f))
                val last = pager.currentPage == PAGES - 1
                Text(
                    stringResource(if (last) R.string.phone_restart else if (pager.currentPage == 0) R.string.phone_start else R.string.phone_next),
                    color = Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.clickable { open(if (last) 0 else pager.currentPage + 1) }
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                )
            }
        }
    }
}

@Composable
private fun Intro() {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Logo(Modifier.size(112.dp))
        Text(stringResource(R.string.phone_intro_title), color = Color.White, fontSize = 25.sp, lineHeight = 31.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 34.dp, bottom = 14.dp))
        for (text in listOf(R.string.phone_intro_text, R.string.phone_intro_need))
            Text(stringResource(text), color = Color.White.copy(alpha = 0.78f), fontSize = 17.sp, lineHeight = 25.sp,
                textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun Logo(modifier: Modifier) {
    Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = modifier)
}

// --- stránky s ukázkou ---

/** Ukázka ovládání: nahoře televize, dole ovladač. */
@Composable
private fun RemotePage(step: HelpStep, playing: Boolean) {
    val demo = remember { DemoState(step) }
    LaunchedEffect(playing) {
        while (playing) {
            demo.play()
            delay(AGAIN_MS)
        }
    }
    val frame = demo.frame
    DemoPage(step.title, frame.text, frame.replay, 204, 492, tv = { TvScreen(demo.scene) }) {
        Remote(step.keys, demo.press, Modifier) { demo.hold }
    }
}

/** Instalace a playlist: nahoře televize, dole telefon. */
@Composable
private fun PhonePage(step: PhoneStep, playing: Boolean) {
    var index by remember { mutableIntStateOf(0) }
    var tv by remember { mutableStateOf(step.tv) }
    var phone by remember { mutableStateOf(step.phone) }
    var tap by remember { mutableStateOf<Tap?>(null) }
    LaunchedEffect(playing) {
        while (playing) {
            tv = step.tv
            phone = step.phone
            tap = null
            step.frames.forEachIndexed { k, f ->
                index = k
                delay(if (f.tap != null) READ_MS else 300L)
                tap = f.tap
                if (f.tap != null) delay(220)
                tap = null
                tv = f.tv
                for (count in 1..f.phone.typingLength) {
                    phone = f.phone.typed(count)
                    delay(TYPE_MS)
                }
                phone = f.phone
                delay(LOOK_MS)
            }
            delay(AGAIN_MS)
        }
    }
    DemoPage(step.title, step.frames[index].text, false, 236, 416, tv = { SetupTv(tv) }) { DrawnPhone(phone, tap) }
}

/** [width] × [height] je velikost nakresleného ovladače nebo telefonu, zmenší se podle místa. */
@Composable
private fun DemoPage(
    title: Int, text: Int, replay: Boolean, width: Int, height: Int,
    tv: @Composable () -> Unit, device: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(top = 16.dp)) {
        Text(stringResource(title), color = Dim, fontSize = 15.sp, maxLines = 1)
        BoxWithConstraints(
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth().aspectRatio(16f / 9f)
                .background(Color(0xFF20262F), RoundedCornerShape(12.dp)).padding(4.dp).clip(RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) { Scaled(480, 270, maxWidth.value / 480, tv) }
        Row(modifier = Modifier.padding(top = 12.dp, bottom = 9.dp).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(text), color = Color.White, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f, fill = false))
            if (replay) ReplayIcon(Modifier.padding(start = 10.dp).size(22.dp))
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            Scaled(width, height, minOf(maxWidth.value * 0.8f / width, maxHeight.value / height, 1.15f), device)
        }
    }
}

/** Obsah nakreslený pro [width] × [height] dp, celý zvětšený nebo zmenšený. */
@Composable
private fun Scaled(width: Int, height: Int, scale: Float, content: @Composable () -> Unit) {
    if (scale > 0f) CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density * scale)) {
        Box(modifier = Modifier.requiredSize(width.dp, height.dp)) { content() }
    }
}

// --- nakreslená televize, 480 × 270 dp ---

@Composable
private fun SetupTv(show: TvShow) {
    when (show) {
        TvShow.CHANNELS -> TvScreen(Scene(0, bar = true))
        TvShow.SETUP -> TvSetup()
        else -> TvHome(show)
    }
}

/** Plocha televize s dlaždicemi, na druhé se objeví myTV. */
@Composable
private fun TvHome(show: TvShow) {
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141A24)).padding(start = 26.dp, top = 22.dp, end = 26.dp)) {
        Box(modifier = Modifier.fillMaxWidth().height(120.dp).background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp)))
        Row(modifier = Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) {
                val app = it == 1 && show != TvShow.HOME
                val done = app && show == TvShow.INSTALLED
                Box(
                    modifier = Modifier.size(101.dp, 68.dp)
                        .border(3.dp, if (done) Color.White else Color.Transparent, RoundedCornerShape(12.dp)).padding(5.dp)
                        .background(if (app) Color.Black else Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (app) Logo(Modifier.size(42.dp).alpha(if (done) 1f else 0.35f))
                    if (app && !done) Canvas(modifier = Modifier.align(Alignment.BottomCenter).padding(9.dp).fillMaxWidth().height(3.dp)) {
                        drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round)
                        drawLine(Accent, Offset(0f, center.y), Offset(size.width * 0.6f, center.y), size.height, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

/** Zmenšené nastavení z televize: QR kód a adresa s kódem. */
@Composable
private fun TvSetup() {
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141922)), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.setup_title), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 12.dp))
        Text(stringResource(R.string.setup_same_network), color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TvCard(R.string.setup_scan) { SampleQr() }
            TvCard(R.string.setup_open) {
                Text(SAMPLE_ADDRESS, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(stringResource(R.string.setup_enter_code), color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 9.dp))
                Text(SAMPLE_CODE, color = Accent, fontSize = 36.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TvCard(title: Int, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.size(208.dp, 172.dp).background(Tile, RoundedCornerShape(12.dp))
            .border(1.dp, CardActive, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(title), color = Color.White, fontSize = 13.sp, maxLines = 1)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** Strana je přesný násobek čtverečku, jinak by mezi nimi byly vidět čárky. */
@Composable
private fun SampleQr() {
    val density = LocalDensity.current.density
    val cell = floor(96 * density / QR_CELLS)
    QrCode("http://$SAMPLE_ADDRESS/?k=$SAMPLE_CODE", (cell * QR_CELLS / density).dp)
}

// --- nakreslený telefon, 236 × 416 dp ---

@Composable
private fun DrawnPhone(s: PhoneScene, tap: Tap?) {
    val shape = RoundedCornerShape(30.dp)
    Box(modifier = Modifier.fillMaxSize().background(if (s.screen == PhoneScreen.CAMERA) Color(0xFF0A0D12) else Shell, shape)
        .border(5.dp, Edge, shape).padding(start = 19.dp, top = 30.dp, end = 19.dp, bottom = 19.dp)) {
        when (s.screen) {
            PhoneScreen.OFF -> Text("20:41", color = Dim, fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            PhoneScreen.STORE -> Store(s, tap)
            PhoneScreen.CAMERA -> Camera(tap)
            PhoneScreen.FORM -> Form(s, tap)
            PhoneScreen.CATEGORIES -> Categories(tap)
            PhoneScreen.DONE -> Column(modifier = Modifier.align(Alignment.Center)) {
                Text(stringResource(R.string.form_done), color = Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.form_done_text), color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, lineHeight = 22.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun Store(s: PhoneScene, tap: Tap?) {
    Column {
        Text(stringResource(R.string.phone_store), color = Dim, fontSize = 12.sp)
        Row(modifier = Modifier.padding(top = 12.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(58.dp).background(Color.Black, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Logo(Modifier.size(38.dp))
            }
            Text(stringResource(R.string.app_name), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 13.dp))
        }
        Text(stringResource(R.string.phone_store_where), color = Dim, fontSize = 12.sp)
        Device(R.string.phone_store_phone, checked = false, tapped = false)
        Device(R.string.phone_store_tv, checked = s.tvPicked, tapped = tap == Tap.TV)
        PhoneButton(stringResource(if (s.installing) R.string.phone_store_installing else R.string.phone_store_install),
            tap == Tap.INSTALL, Modifier.padding(top = 18.dp))
    }
}

@Composable
private fun Device(name: Int, checked: Boolean, tapped: Boolean) {
    Row(
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(52.dp)
            .background(if (tapped) CardSelected else Tile, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(name), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        val shape = RoundedCornerShape(5.dp)
        Canvas(modifier = Modifier.size(20.dp).background(if (checked) Accent else Color.Transparent, shape)
            .border(2.dp, if (checked) Accent else Color.White.copy(alpha = 0.5f), shape)) {
            if (checked) {
                val corner = Offset(size.width * 0.43f, size.height * 0.7f)
                drawLine(Color.Black, Offset(size.width * 0.24f, size.height * 0.51f), corner, 2.dp.toPx(), StrokeCap.Round)
                drawLine(Color.Black, corner, Offset(size.width * 0.77f, size.height * 0.31f), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun BoxScope.Camera(tap: Tap?) {
    Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.size(152.dp), contentAlignment = Alignment.Center) {
            SampleQr()
            // rohy hledáčku
            Canvas(modifier = Modifier.fillMaxSize()) {
                val arm = 26.dp.toPx()
                val line = 3.dp.toPx()
                for (x in listOf(line, size.width - line)) for (y in listOf(line, size.height - line)) {
                    drawLine(Accent, Offset(x, y), Offset(if (x > arm) x - arm else x + arm, y), line, StrokeCap.Round)
                    drawLine(Accent, Offset(x, y), Offset(x, if (y > arm) y - arm else y + arm), line, StrokeCap.Round)
                }
            }
        }
        PhoneButton(SAMPLE_ADDRESS, tap == Tap.LINK, Modifier.padding(top = 40.dp), quiet = true)
    }
}

@Composable
private fun Form(s: PhoneScene, tap: Tap?) {
    Column {
        Text(stringResource(R.string.form_title), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Field(R.string.playlist_label, s.playlist, s.typing && s.epg.isEmpty())
        Field(R.string.epg_label, s.epg, s.typing && s.epg.isNotEmpty())
        Field(R.string.form_code, SAMPLE_CODE, false)
        PhoneButton(stringResource(R.string.form_load), tap == Tap.LOAD, Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun Categories(tap: Tap?) {
    Column {
        Text(stringResource(R.string.form_title), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.form_categories), color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
        Device(R.string.help_group_general, checked = true, tapped = false)
        Device(R.string.help_group_movies, checked = true, tapped = false)
        Device(R.string.other_group, checked = false, tapped = false)
        PhoneButton(stringResource(R.string.save), tap == Tap.SAVE, Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun Field(label: Int, value: String, active: Boolean) {
    val shape = RoundedCornerShape(8.dp)
    Text(stringResource(label), color = Dim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    Row(
        modifier = Modifier.fillMaxWidth().height(36.dp).background(Color(0xFF0F141C), shape)
            .border(1.dp, if (active) Accent else CardActive, shape).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(value, color = Color.White, fontSize = 13.sp, maxLines = 1)
        if (active) Box(modifier = Modifier.padding(start = 1.dp).size(2.dp, 17.dp).background(Accent))
    }
}

@Composable
private fun PhoneButton(text: String, tapped: Boolean, modifier: Modifier, quiet: Boolean = false) {
    Box(
        modifier = modifier.fillMaxWidth().height(42.dp)
            .background(if (tapped) Color.White else if (quiet) CardSelected else Accent, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (quiet && !tapped) Color.White else Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// --- přehled ---

@Composable
private fun OverviewPage() {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 16.dp)) {
        Text(stringResource(R.string.help_overview), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 6.dp))
        for (r in HELP_ROWS) Row(modifier = Modifier.heightIn(min = 44.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.width(136.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (b in r.keys) KeyCap(b)
                if (r.hold) Text(stringResource(R.string.help_hold), color = Dim, fontSize = 14.sp, maxLines = 1)
            }
            Text(stringResource(r.text), color = Color.White, fontSize = 16.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f, fill = false))
            if (r.replay) ReplayIcon(Modifier.padding(start = 9.dp).size(18.dp))
        }
        Text(stringResource(R.string.help_note), color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
}
