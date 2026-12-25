package com.saros.mytv.tv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs


/** Seznam kanálů. Výběr drží MainViewModel (listPos), klávesy zpracuje onKey. */
@Composable
fun ChannelList(vm: MainViewModel) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.45f)
                .fillMaxHeight(0.9f)
                .clip(shape)
                .background(PanelBg)
                .border(1.dp, CardActive, shape)
        ) {
            // ‹  kategorie  ›
            Row(
                modifier = Modifier.fillMaxWidth().background(TopBar).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("‹", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
                Text(groupTitle(vm.listGroup), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                Text("›", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(vertical = 6.dp)) {
                val density = LocalDensity.current
                val rowHeight = if (vm.guide.isEmpty()) 52.dp else 76.dp      // bez EPG stačí název
                val row = with(density) { rowHeight.roundToPx() }
                val viewport = with(density) { maxHeight.roundToPx() }
                // při otevření a změně kategorie je hraný kanál čtvrtý odshora
                val state = remember(vm.listGroup, rowHeight) { LazyListState((vm.listPos - 3).coerceAtLeast(0)) }
                // označení chodí po obrazovce, seznam se posune až u okraje (řádky mají stejnou výšku)
                LaunchedEffect(state, vm.listPos, vm.listItems) {
                    val top = state.firstVisibleItemIndex * row + state.firstVisibleItemScrollOffset
                    val y = vm.listPos * row
                    val delta = when {
                        y < top -> y - top
                        y + row > top + viewport -> y + row - top - viewport
                        else -> 0
                    }
                    when {
                        delta == 0 -> {}
                        abs(delta) > viewport -> state.scrollToItem(vm.listPos)      // skok na druhý konec
                        else -> state.animateScrollBy(delta.toFloat(), tween(110, easing = LinearEasing))
                    }
                }

                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    itemsIndexed(vm.listItems) { pos, index ->
                        val channel = vm.channels[index]
                        ChannelRow(
                            number = index + 1,
                            title = channel.title,
                            favorite = channel.uri in vm.favorites,
                            playing = index == vm.current,
                            selected = pos == vm.listPos,
                            height = rowHeight,
                            programme = if (vm.guide.isEmpty()) null else vm.programmes(channel).first,
                            now = vm.now
                        )
                    }
                }
            }
        }
    }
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
    selected: Boolean,
    height: Dp,
    programme: Programme?,
    now: Long
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .padding(vertical = 3.dp)
            .background(if (selected) CardActive else CardBg, shape)
            .border(2.dp, if (selected) Teal else Color.Transparent, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$number", color = Color.White.copy(alpha = 0.5f), fontSize = 14.sp, maxLines = 1,
            modifier = Modifier.width(40.dp))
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
