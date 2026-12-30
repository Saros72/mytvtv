package com.saros.mytv.tv

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** Aplikace v telefonu: jen návod, nic nepřehrává. */
class PhoneActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // některé launchery v TV nabízejí i ikonu pro telefon
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        val bars = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, onPrimary = Color.Black)) {
                CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) { PhoneGuide() }
            }
        }
    }
}
