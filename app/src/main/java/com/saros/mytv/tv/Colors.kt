package com.saros.mytv.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Barvy panelů a zvýraznění. Písmo je v obou vzhledech bílé. */
class Look(
    val accent: Color,
    val setupBg: Color,
    val panelBg: Color,
    val topBar: Color,
    val cardBg: Color,
    val cardActive: Color,
    val cardSelected: Color      // označený kanál, bez rámečku
)

// barvy z telefonní myTV
private val DARK = Look(
    accent = Color(0xFF02D9C5),
    setupBg = Color(0xF2141922),
    panelBg = Color(0xE6141922),
    topBar = Color(0xCC2A3A52),
    cardBg = Color(0xCC1E2530),
    cardActive = Color(0xCC2A3A52),
    cardSelected = Color(0xFF34486A)
)

private val BLUE = Look(
    accent = Color(0xFFF8CD88),
    setupBg = Color(0xF2202A46),
    panelBg = Color(0xEB202A46),
    topBar = Color(0xCC46547F),
    cardBg = Color(0xD9263052),
    cardActive = Color(0xCC46547F),
    cardSelected = Color(0xFF45568C)
)

/** Modrý vzhled, vybírá se na stránce v telefonu. */
var blueLook by mutableStateOf(false)

private val look: Look get() = if (blueLook) BLUE else DARK

val Accent: Color get() = look.accent
val SetupBg: Color get() = look.setupBg
val PanelBg: Color get() = look.panelBg
val TopBar: Color get() = look.topBar
val CardBg: Color get() = look.cardBg
val CardActive: Color get() = look.cardActive
val CardSelected: Color get() = look.cardSelected
val ErrorRed = Color(0xFFE05555)      // světlejší než v telefonu, na TV je tmavě červená špatně čitelná
