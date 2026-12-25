package com.saros.mytv.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Zadání playlistu ovladačem. Formulář je nahoře, spodek zakrývá klávesnice TV. */
@Composable
fun SetupScreen(vm: MainViewModel) {
    var url by remember { mutableStateOf(vm.playlistUrl) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF2141922))
            .padding(horizontal = 96.dp, vertical = 40.dp)
    ) {
        Text("Playlist", color = Teal, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Zadejte adresu svého playlistu (M3U)", color = Color.White.copy(alpha = 0.65f), fontSize = 16.sp,
            modifier = Modifier.padding(top = 4.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            singleLine = true,
            placeholder = { Text("http://…") },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { vm.loadPlaylist(url) }),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).focusRequester(focus)
        )
        Button(
            onClick = { vm.loadPlaylist(url) },
            modifier = Modifier.padding(top = 12.dp)
        ) {
            Text(if (vm.loading) "Načítám…" else "Načíst", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        vm.playlistError?.let {
            Text(it, color = ErrorRed, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
