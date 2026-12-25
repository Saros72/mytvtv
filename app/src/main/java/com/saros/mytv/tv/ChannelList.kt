package com.saros.mytv.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Seznam kanálů. Výběr (listPos) i posun (listTop) drží MainViewModel, klávesy zpracuje onKey. */
@Composable
fun ChannelList(vm: MainViewModel) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(540.dp).clip(shape).background(PanelBg).border(1.dp, CardActive, shape)
        ) {
            // ‹  kategorie  ›
            Row(
                modifier = Modifier.fillMaxWidth().background(TopBar).padding(horizontal = 20.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
                Text(groupTitle(vm.listGroup), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                Text("›", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
            }
            Rows(vm, rowHeight = if (vm.guide.isEmpty()) 52.dp else 70.dp)      // bez EPG stačí název
        }
    }
}

/**
 * Vlastní posouvání místo LazyColumn: posun i označení jedou na pružině, která při dalším stisku
 * plynule pokračuje. Karty a označení se jen překreslují, řádky se při pohybu neskládají znovu.
 */
@Composable
private fun Rows(vm: MainViewModel, rowHeight: Dp) {
    val row = with(LocalDensity.current) { rowHeight.roundToPx() }.toFloat()
    val items = vm.listItems
    val scroll = remember(vm.listGroup, row) { Animatable(vm.listTop * row) }
    val marker = remember(vm.listGroup, row) { Animatable(vm.listPos * row) }
    LaunchedEffect(scroll, vm.listTop) { scroll.glideTo(vm.listTop * row, row) }
    LaunchedEffect(marker, vm.listPos) { marker.glideTo(vm.listPos * row, row) }
    val first by remember(scroll) { derivedStateOf { (scroll.value / row).toInt() } }

    Box(
        modifier = Modifier
            .padding(vertical = 6.dp)
            .fillMaxWidth()
            .height(rowHeight * LIST_ROWS)
            .clipToBounds()
            .drawBehind {
                val side = 8.dp.toPx()
                val gap = 3.dp.toPx()
                val line = 2.dp.toPx()
                val card = Size(size.width - 2 * side, row - 2 * gap)
                val round = CornerRadius(10.dp.toPx())
                for (i in first..(first + LIST_ROWS).coerceAtMost(items.lastIndex))
                    drawRoundRect(CardBg, Offset(side, i * row - scroll.value + gap), card, round)
                val y = marker.value - scroll.value + gap
                drawRoundRect(CardActive, Offset(side, y), card, round)
                drawRoundRect(Teal, Offset(side + line / 2, y + line / 2), Size(card.width - line, card.height - line),
                    round, style = Stroke(line))
            }
    ) {
        // dva řádky navíc na každé straně, aby byly připravené dřív, než přijedou
        for (i in (first - 2).coerceAtLeast(0)..(first + LIST_ROWS + 2).coerceAtMost(items.lastIndex)) key(i) {
            val index = items[i]
            val channel = vm.channels[index]
            ChannelRow(
                number = index + 1,
                title = channel.title,
                favorite = channel.uri in vm.favorites,
                playing = index == vm.current,
                programme = vm.programmes(channel).first,
                now = vm.now,
                modifier = Modifier
                    .offset { IntOffset(0, (i * row - scroll.value).roundToInt()) }
                    .fillMaxWidth()
                    .height(rowHeight)
                    .padding(horizontal = 22.dp)
            )
        }
    }
}

private suspend fun Animatable<Float, AnimationVector1D>.glideTo(target: Float, row: Float) {
    if (abs(target - value) > LIST_ROWS * row) snapTo(target)       // skok na druhý konec seznamu
    else animateTo(target, spring(stiffness = 600f))
}

@Composable
private fun groupTitle(group: String): String = when (group) {
    FAVORITES -> stringResource(R.string.favorites)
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
            modifier = Modifier.width(48.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = if (playing) Teal else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (favorite) Star(Modifier.padding(start = 8.dp).size(14.dp))
            }
            if (programme != null) {
                Text(programme.title, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                ProgressRow(programme, now, if (playing) Teal else Color.White.copy(alpha = 0.5f), 11)
            }
        }
    }
}
