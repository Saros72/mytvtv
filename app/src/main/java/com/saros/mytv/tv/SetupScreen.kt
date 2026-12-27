package com.saros.mytv.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.floor

/** Nastavení playlistu a EPG z telefonu, záložně ovladačem. */
@Composable
fun SetupScreen(vm: MainViewModel) {
    var manual by remember { mutableStateOf(false) }
    BackHandler(enabled = manual) { manual = false }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF2141922))
            .padding(horizontal = 48.dp, vertical = 27.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (manual) Arrangement.Top else Arrangement.Center
    ) {
        if (manual) ManualForm(vm) else PhoneGuide(vm, onManual = { manual = true })
        val error = vm.playlistError
        Text(
            if (vm.loading) stringResource(R.string.loading_playlist) else error ?: vm.epgStatus ?: " ",
            color = if (error != null && !vm.loading) ErrorRed else Color.White.copy(alpha = 0.65f),
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp)
        )
    }
}

/** Dvě stejně velké karty vedle sebe: QR kód a adresa s kódem. */
@Composable
private fun PhoneGuide(vm: MainViewModel, onManual: () -> Unit) {
    val address = vm.setupAddress
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Text(stringResource(R.string.setup_title), color = Teal, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Text(
        if (address == null) stringResource(R.string.setup_no_network)
        else stringResource(R.string.setup_same_network),
        color = Color.White.copy(alpha = 0.65f), fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp)
    )
    if (address != null) Row(
        modifier = Modifier.padding(top = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Card(stringResource(R.string.setup_scan)) { QrCode("$address/?k=${vm.setupCode}") }
        Card(stringResource(R.string.setup_open)) {
            Text(address, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(stringResource(R.string.setup_enter_code), color = Color.White.copy(alpha = 0.8f), fontSize = 18.sp,
                modifier = Modifier.padding(top = 22.dp))
            Text(vm.setupCode, color = Teal, fontSize = 54.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp)
        }
    }
    TvButton(stringResource(R.string.setup_manual), Modifier.padding(top = 22.dp).focusRequester(focus), onManual)
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .size(width = 360.dp, height = 290.dp)
            .background(CardBg, RoundedCornerShape(16.dp))
            .border(1.dp, CardActive, RoundedCornerShape(16.dp))
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = Color.White.copy(alpha = 0.8f), fontSize = 18.sp)
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) { content() }
    }
}

@Composable
fun QrCode(content: String, side: Dp = 180.dp) {
    val matrix = remember(content) {
        QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    }
    Box(modifier = Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Canvas(modifier = Modifier.size(side)) {
            val cell = floor(size.width / matrix.width)
            val start = (size.width - cell * matrix.width) / 2
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) drawRect(Color.Black, Offset(start + x * cell, start + y * cell), Size(cell, cell))
            }
        }
    }
}

/** Pole jsou nahoře, spodek zakrývá klávesnice TV. */
@Composable
private fun ManualForm(vm: MainViewModel) {
    var playlist by remember { mutableStateOf(vm.playlistUrl) }
    var epg by remember { mutableStateOf(vm.epgUrl) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    UrlField(stringResource(R.string.playlist_label), playlist, ImeAction.Next, Modifier.focusRequester(focus), {}) { playlist = it }
    UrlField(stringResource(R.string.epg_label), epg, ImeAction.Done, Modifier, { vm.submit(playlist, epg) }) { epg = it }
    TvButton(stringResource(R.string.save), Modifier.padding(top = 14.dp)) { vm.submit(playlist, epg) }
}

@Composable
private fun UrlField(
    label: String,
    value: String,
    action: ImeAction,
    modifier: Modifier,
    onDone: () -> Unit,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = action
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.fillMaxWidth().padding(top = 6.dp)
    )
}

/** Tlačítko s výrazným označením pro ovladač. */
@Composable
private fun TvButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (focused) Teal else CardActive,
            contentColor = if (focused) Color.Black else Color.White
        ),
        modifier = modifier.onFocusChanged { focused = it.isFocused }
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
