package com.saros.mytv.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
            .padding(horizontal = 72.dp, vertical = 40.dp)
    ) {
        if (manual) ManualForm(vm) else PhoneGuide(vm, onManual = { manual = true })
        when {
            vm.loading -> Text("Načítám playlist…", color = Color.White, fontSize = 18.sp,
                modifier = Modifier.padding(top = 14.dp))
            vm.playlistError != null -> Text(vm.playlistError ?: "", color = ErrorRed, fontSize = 16.sp,
                modifier = Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
private fun PhoneGuide(vm: MainViewModel, onManual: () -> Unit) {
    val address = vm.setupAddress
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Text("Nastavení z telefonu", color = Teal, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (address == null) {
                Info("TV není připojená k síti. Připojte ji a aplikaci spusťte znovu.")
            } else {
                Info("1. Připojte telefon ke stejné síti jako TV.")
                Info("2. Naskenujte QR kód, nebo v prohlížeči otevřete:")
                Text(address, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 22.dp, bottom = 14.dp))
                Info("3. Zadejte playlist, EPG a tento kód:")
                Text(vm.setupCode, color = Teal, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 22.dp, bottom = 14.dp))
            }
            TvButton("Zadat ovladačem", Modifier.focusRequester(focus), onManual)
        }
        if (address != null) QrCode("$address/?k=${vm.setupCode}")
    }
}

@Composable
private fun Info(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.8f), fontSize = 18.sp, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun QrCode(content: String) {
    val matrix = remember(content) {
        QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    }
    Box(modifier = Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(18.dp)) {
        Canvas(modifier = Modifier.size(210.dp)) {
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

    UrlField("Playlist (M3U)", playlist, ImeAction.Next, Modifier.focusRequester(focus), {}) { playlist = it }
    UrlField("EPG (XMLTV), nepovinné", epg, ImeAction.Done, Modifier, { vm.submit(playlist, epg) }) { epg = it }
    TvButton("Uložit a spustit", Modifier.padding(top = 14.dp)) { vm.submit(playlist, epg) }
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
