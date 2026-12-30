package com.saros.mytv.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Seznam kanálů. Výběr (listPos) i posun (listTop) drží MainViewModel, klávesy zpracuje onKey. */
@Composable
fun ChannelList(vm: MainViewModel) {
    ListPanel(groupTitle(vm.listGroup)) {
        val rowHeight = if (vm.guide.isEmpty()) 52.dp else ROW_HEIGHT      // bez EPG stačí název
        if (vm.listLocked) Lock(vm, Modifier.fillMaxWidth().height(rowHeight * LIST_ROWS + 12.dp)) else Rows(vm, rowHeight)
    }
}

val ROW_HEIGHT = 70.dp

/** Panel uprostřed s hlavičkou ‹ název ›, společný pro kanály a program. */
@Composable
fun ListPanel(
    title: String,
    subtitle: String? = null,
    subtitleColor: Color = Color.White,
    left: Boolean = true,
    right: Boolean = true,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(460.dp).clip(shape).background(PanelBg).border(1.dp, CardActive, shape)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().background(TopBar).padding(horizontal = 20.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Arrow("‹", left)
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.offset(y = if (subtitle == null) 1.dp else 0.dp))
                    if (subtitle != null) Text(subtitle, color = subtitleColor, fontSize = 14.sp, maxLines = 1)
                }
                Arrow("›", right)
            }
            content()
        }
    }
}

@Composable
private fun Arrow(glyph: String, visible: Boolean) {
    Text(glyph, color = if (visible) Color.White else Color.Transparent, fontSize = 28.sp, fontWeight = FontWeight.Light,
        modifier = Modifier.offset(y = (-1.5).dp))      // znak sedí v řádku níž, než je jeho střed
}

/** Zamčená kategorie: místo kanálů zámek, po OK nebo první číslici políčka na PIN. */
@Composable
private fun Lock(vm: MainViewModel, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        LockIcon(Modifier.size(38.dp))
        if (vm.pinOpen) Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (i in 0 until vm.pinLength) PinCell(
                typed = i < vm.pinTyped.length,
                active = i == vm.pinTyped.length && !vm.pinWrong,
                digit = vm.pinDigit
            )
        }
        else Text(stringResource(R.string.category_locked), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 12.dp))
        Text(
            stringResource(if (vm.pinWrong) R.string.pin_wrong else if (vm.pinOpen) R.string.pin_arrows else R.string.pin_enter),
            color = Color.White.copy(alpha = if (vm.pinWrong) 1f else 0.65f),
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** Zadaná číslice je skrytá, u právě zadávané jsou šipky. */
@Composable
private fun PinCell(typed: Boolean, active: Boolean, digit: Int) {
    val shape = RoundedCornerShape(8.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PinArrow(up = true, active)
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 50.dp)
                .background(if (active) CardSelected else CardBg, shape)
                .border(2.dp, if (active) Accent else CardActive, shape),
            contentAlignment = Alignment.Center
        ) {
            if (typed) Box(modifier = Modifier.size(10.dp).background(Color.White, CircleShape))
            else if (active && digit >= 0) Text("$digit", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        PinArrow(up = false, active)
    }
}

@Composable
private fun PinArrow(up: Boolean, visible: Boolean) {
    Canvas(modifier = Modifier.padding(vertical = 5.dp).size(width = 10.dp, height = 8.dp)) {
        if (!visible) return@Canvas
        val p = Path()
        p.moveTo(size.width / 2, if (up) 0f else size.height)
        p.lineTo(size.width, if (up) size.height else 0f)
        p.lineTo(0f, if (up) size.height else 0f)
        p.close()
        drawPath(p, Accent)
    }
}

/** Jen viditelné řádky, bez animací: každý stisk se projeví hned. */
@Composable
private fun Rows(vm: MainViewModel, rowHeight: Dp) {
    val items = vm.listItems
    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().height(rowHeight * LIST_ROWS)) {
        for (pos in vm.listTop until (vm.listTop + LIST_ROWS).coerceAtMost(items.size)) key(items[pos]) {
            val index = items[pos]
            val channel = vm.channels[index]
            ChannelRow(
                number = vm.numbers[index],
                title = channel.title,
                favorite = channel.uri in vm.favorites,
                playing = index == vm.current,
                programme = vm.programmes(channel).first,
                now = vm.now,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight)
                    .padding(vertical = 3.dp)
                    .background(if (pos == vm.listPos) CardSelected else CardBg, RoundedCornerShape(10.dp))
                    .padding(end = 14.dp)
            )
        }
    }
}

@Composable
private fun groupTitle(group: String): String = when (group) {
    FAVORITES -> stringResource(R.string.favorites)
    ALL -> stringResource(R.string.all_channels)
    NO_GROUP -> stringResource(R.string.other_group)
    else -> group
}

@Composable
private fun ChannelRow(
    number: Int,
    title: String,
    favorite: Boolean,
    playing: Boolean,
    programme: Programme?,
    now: Long,
    modifier: Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("$number", color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp, maxLines = 1,
            textAlign = TextAlign.Center, modifier = Modifier.width(64.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = if (playing) Accent else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Star(favorite, Modifier.padding(start = 8.dp).size(15.dp))
                if (programme != null) InfoIcon(Modifier.padding(start = 10.dp).size(15.dp))
                else Spacer(Modifier.width(25.dp))      // hvězdičky zůstanou pod sebou
            }
            if (programme != null) {
                Text(programme.title, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                // mezery nad pořadem a pod ním vypadají stejně velké
                ProgressRow(programme, now, if (playing) Accent else Color.White.copy(alpha = 0.5f), 11,
                    Modifier.padding(top = 3.5.dp))
            }
        }
    }
}
