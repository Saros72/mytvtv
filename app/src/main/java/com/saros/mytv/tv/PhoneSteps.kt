package com.saros.mytv.tv

/** Co je na nakreslené televizi, než se spustí kanály. */
enum class TvShow { HOME, INSTALLING, INSTALLED, SETUP, CHANNELS }

/** Co je na nakresleném telefonu. */
enum class PhoneScreen { STORE, OFF, CAMERA, FORM, CATEGORIES, DONE }

/** Na co se v nakresleném telefonu klepne. */
enum class Tap { TV, INSTALL, LINK, LOAD, SAVE }

const val SAMPLE_ADDRESS = "192.168.1.20:8585"
const val SAMPLE_CODE = "4821"

data class PhoneScene(
    val screen: PhoneScreen,
    val tvPicked: Boolean = false,
    val installing: Boolean = false,
    val playlist: String = "",
    val epg: String = "",
    val typing: Boolean = false         // poslední vyplněné pole se píše po písmenech
) {
    /** Scéna ve chvíli, kdy je napsaných prvních [count] písmen. */
    fun typed(count: Int): PhoneScene = when {
        !typing -> this
        epg.isNotEmpty() -> copy(epg = epg.take(count))
        else -> copy(playlist = playlist.take(count))
    }

    val typingLength: Int get() = if (!typing) 0 else if (epg.isNotEmpty()) epg.length else playlist.length
}

/** Jeden krok: [tv] a [phone] se ukážou po klepnutí. */
class PhoneFrame(val text: Int, val tv: TvShow, val phone: PhoneScene, val tap: Tap? = null)

class PhoneStep(val title: Int, val tv: TvShow, val phone: PhoneScene, val frames: List<PhoneFrame>)

private val STORE = PhoneScene(PhoneScreen.STORE)
private val FORM = PhoneScene(PhoneScreen.FORM)
private const val PLAYLIST = "http://example.com/tv.m3u"
private const val EPG = "http://example.com/epg.xml"

val PHONE_STEPS = listOf(
    PhoneStep(R.string.phone_install, TvShow.HOME, STORE, listOf(
        PhoneFrame(R.string.phone_install_pick, TvShow.HOME, STORE.copy(tvPicked = true), Tap.TV),
        PhoneFrame(R.string.phone_install_tap, TvShow.INSTALLING, STORE.copy(tvPicked = true, installing = true), Tap.INSTALL),
        PhoneFrame(R.string.phone_install_done, TvShow.INSTALLED, STORE.copy(tvPicked = true, installing = true))
    )),
    PhoneStep(R.string.phone_setup, TvShow.INSTALLED, PhoneScene(PhoneScreen.OFF), listOf(
        PhoneFrame(R.string.phone_setup_open, TvShow.SETUP, PhoneScene(PhoneScreen.OFF)),
        PhoneFrame(R.string.phone_setup_scan, TvShow.SETUP, PhoneScene(PhoneScreen.CAMERA)),
        PhoneFrame(R.string.phone_setup_link, TvShow.SETUP, FORM, Tap.LINK),
        PhoneFrame(R.string.phone_setup_playlist, TvShow.SETUP, FORM.copy(playlist = PLAYLIST, typing = true)),
        PhoneFrame(R.string.phone_setup_epg, TvShow.SETUP, FORM.copy(playlist = PLAYLIST, epg = EPG, typing = true)),
        PhoneFrame(R.string.phone_setup_load, TvShow.SETUP, PhoneScene(PhoneScreen.CATEGORIES), Tap.LOAD),
        PhoneFrame(R.string.phone_setup_save, TvShow.CHANNELS, PhoneScene(PhoneScreen.DONE), Tap.SAVE)
    ))
)
