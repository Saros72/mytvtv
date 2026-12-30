package com.saros.mytv.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val DAY_NAMES = listOf(R.string.yesterday, R.string.today, R.string.tomorrow, R.string.after_tomorrow)

/** Program hraného kanálu po dnech, stejně velký jako seznam kanálů. Vlevo/vpravo mění den. */
@Composable
fun EpgList(vm: MainViewModel, channel: Channel) {
    val date = LocalDate.now().plusDays(vm.epgDay.toLong())
        .format(DateTimeFormatter.ofPattern(stringResource(R.string.date_format)))
    ListPanel(
        title = channel.title,
        subtitle = "${stringResource(DAY_NAMES[vm.epgDay - EPG_DAYS.first])}, $date",
        subtitleColor = if (vm.epgDay == 0) Accent else Color.White.copy(alpha = 0.7f),
        left = vm.epgDay > EPG_DAYS.first,
        right = vm.epgDay < EPG_DAYS.last
    ) {
        val items = vm.epgItems
        if (items.isEmpty()) Box(
            modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth().height(ROW_HEIGHT * LIST_ROWS),
            contentAlignment = Alignment.Center
        ) {
            Text(stringResource(R.string.no_programme), color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp,
                fontStyle = FontStyle.Italic)
        }
        else Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth().height(ROW_HEIGHT * LIST_ROWS)
        ) {
            for (pos in vm.epgTop until (vm.epgTop + LIST_ROWS).coerceAtMost(items.size)) key(items[pos].start) {
                val p = items[pos]
                ProgrammeRow(
                    p, vm.now,
                    selected = pos == vm.epgPos,
                    played = vm.archive?.let { it.start == p.start } ?: (p.start <= vm.now && vm.now < p.end),
                    playable = vm.playable(channel, p)
                )
            }
        }
    }
}

/** Hraný pořad tyrkysově. Minulé jsou ztlumené, pokud nejdou přehrát zpětně. */
@Composable
private fun ProgrammeRow(p: Programme, now: Long, selected: Boolean, played: Boolean, playable: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(vertical = 3.dp)
            .background(if (selected) CardSelected else CardBg, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp)
            .alpha(if (p.end <= now && !playable) 0.45f else 1f),
        verticalArrangement = Arrangement.Center
    ) {
        Text(p.title, color = if (played) Accent else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        // ikony jsou u času, aby neubíraly místo názvu
        Row(modifier = Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${hhmm(p.start)} – ${hhmm(p.end)}", color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp,
                modifier = Modifier.weight(1f))
            if (playable) ReplayIcon(Modifier.size(18.dp))
            InfoIcon(Modifier.padding(start = 12.dp).size(15.dp))
        }
    }
}
