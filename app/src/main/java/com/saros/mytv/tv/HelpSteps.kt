package com.saros.mytv.tv

/** Tlačítka nakresleného ovladače. CH, DIGITS a PLAY jsou jen popisky do přehledu. */
enum class Btn(val label: String = "") {
    RED, GREEN, YELLOW, BLUE,
    UP, LEFT, OK("OK"), RIGHT, DOWN,
    BACK, INFO("INFO"), CH_UP("CH +"), CH_DOWN("CH –"),
    N1("1"), N2("2"), N3("3"), N4("4"), N5("5"), N6("6"), N7("7"), N8("8"), N9("9"), N0("0"),
    CH("CH ±"), DIGITS("0–9"), PLAY
}

/** Délka záznamu v ukázce v sekundách. */
const val HELP_LENGTH = 3000

/** Co je na nakreslené obrazovce. Kanály i pořady jsou vymyšlené, čísla jsou jejich pořadí v ukázce. */
data class Scene(
    val channel: Int = 1,
    val bar: Boolean = false,
    val detail: Boolean = false,
    val list: Int? = null,              // označený řádek seznamu kanálů
    val movies: Boolean = false,        // seznam v jiné kategorii
    val favorite: Int? = null,
    val number: String = "",
    val guide: Int? = null,             // označený řádek programu
    val archive: Float? = null,         // místo v záznamu 0–1
    val paused: Boolean = false,
    val tool: Tool? = null,
    val clock: Boolean = false
)

/** Jeden stisk: [scene] se ukáže po něm. [replay] = za textem je ikona zpětného přehrávání. */
class Frame(val press: Btn?, val text: Int, val scene: Scene, val hold: Boolean = false, val replay: Boolean = false)

/** Ukázka jedné funkce. [keys] na ovladači svítí, [start] je obrazovka před prvním stiskem. */
class HelpStep(val title: Int, val keys: Set<Btn>, val start: Scene, val frames: List<Frame>)

class HelpRow(val keys: List<Btn>, val text: Int, val hold: Boolean = false, val replay: Boolean = false)

private val DIGIT_KEYS = Btn.entries.filter { it.name.length == 2 && it.name[0] == 'N' }.toSet()
private val LIVE = Scene()
private val LONG = Scene(bar = true, archive = 0.6f)

val HELP_STEPS = listOf(
    HelpStep(R.string.help_zap, setOf(Btn.LEFT, Btn.RIGHT, Btn.CH_UP, Btn.CH_DOWN), LIVE, listOf(
        Frame(Btn.RIGHT, R.string.help_zap_next, Scene(2, bar = true)),
        Frame(Btn.LEFT, R.string.help_zap_previous, Scene(1, bar = true)),
        Frame(Btn.CH_UP, R.string.help_zap_ch, Scene(2, bar = true))
    )),
    HelpStep(R.string.help_list, setOf(Btn.OK, Btn.UP, Btn.DOWN, Btn.LEFT, Btn.RIGHT), LIVE, listOf(
        Frame(Btn.OK, R.string.help_list_open, Scene(list = 1)),
        Frame(Btn.DOWN, R.string.help_list_move, Scene(list = 2)),
        Frame(Btn.RIGHT, R.string.help_list_group, Scene(list = 0, movies = true)),
        Frame(Btn.OK, R.string.help_list_play, Scene(2, bar = true))
    )),
    HelpStep(R.string.favorites, setOf(Btn.OK, Btn.UP, Btn.DOWN), Scene(list = 2), listOf(
        Frame(Btn.DOWN, R.string.help_favorite_pick, Scene(list = 3)),
        Frame(Btn.OK, R.string.help_favorite_add, Scene(list = 3, favorite = 3), hold = true)
    )),
    HelpStep(R.string.help_number, DIGIT_KEYS, LIVE, listOf(
        Frame(Btn.N1, R.string.help_number_go, Scene(number = "1")),
        Frame(Btn.N3, R.string.help_number_go, Scene(number = "13")),
        Frame(null, R.string.help_number_go, Scene(2, bar = true)),
        Frame(Btn.N0, R.string.help_number_zero, Scene(1, bar = true))
    )),
    HelpStep(R.string.help_info, setOf(Btn.UP, Btn.INFO, Btn.BACK), LIVE, listOf(
        Frame(Btn.UP, R.string.help_info_bar, Scene(bar = true)),
        Frame(Btn.UP, R.string.help_info_detail, Scene(bar = true, detail = true)),
        Frame(Btn.BACK, R.string.help_info_close, LIVE),
        Frame(Btn.INFO, R.string.help_info_key, Scene(bar = true, detail = true))
    )),
    HelpStep(R.string.help_guide, setOf(Btn.DOWN, Btn.UP, Btn.LEFT, Btn.RIGHT, Btn.OK), LIVE, listOf(
        Frame(Btn.DOWN, R.string.help_guide_open, Scene(guide = 2)),
        Frame(Btn.UP, R.string.help_guide_replay, Scene(guide = 1), replay = true),
        Frame(Btn.OK, R.string.help_guide_play, Scene(bar = true, archive = 0f))
    )),
    HelpStep(R.string.help_archive, setOf(Btn.LEFT, Btn.RIGHT, Btn.OK, Btn.BACK),
        Scene(bar = true, archive = 0f), listOf(
        Frame(Btn.RIGHT, R.string.help_archive_step, Scene(bar = true, archive = 10f / HELP_LENGTH)),
        Frame(Btn.RIGHT, R.string.help_archive_hold, LONG, hold = true),
        Frame(Btn.OK, R.string.help_archive_pause, LONG.copy(paused = true)),
        Frame(Btn.BACK, R.string.help_archive_live, Scene(bar = true))
    )),
    HelpStep(R.string.help_tools, setOf(Btn.OK, Btn.RED, Btn.GREEN, Btn.YELLOW, Btn.BLUE), LIVE, listOf(
        Frame(Btn.OK, R.string.help_tools_open, Scene(tool = Tool.CLOCK), hold = true),
        Frame(Btn.RED, R.string.help_tools_red, Scene(tool = Tool.CLOCK, clock = true)),
        Frame(Btn.GREEN, R.string.help_tools_green, Scene(tool = Tool.TRACKS)),
        Frame(Btn.YELLOW, R.string.help_tools_yellow, Scene(tool = Tool.STREAM_INFO)),
        Frame(Btn.BLUE, R.string.help_tools_blue, Scene(tool = Tool.SETTINGS))
    ))
)

/** Poslední stránka: všechna tlačítka pohromadě. */
val HELP_ROWS = listOf(
    HelpRow(listOf(Btn.LEFT, Btn.RIGHT, Btn.CH), R.string.help_row_zap),
    HelpRow(listOf(Btn.OK), R.string.help_row_ok),
    HelpRow(listOf(Btn.OK), R.string.help_row_hold, hold = true),
    HelpRow(listOf(Btn.UP), R.string.help_row_up),
    HelpRow(listOf(Btn.DOWN), R.string.help_row_down, replay = true),
    HelpRow(listOf(Btn.INFO), R.string.help_row_info),
    HelpRow(listOf(Btn.DIGITS), R.string.help_row_digits),
    HelpRow(listOf(Btn.PLAY), R.string.help_row_play),
    HelpRow(listOf(Btn.RED), R.string.help_row_red),
    HelpRow(listOf(Btn.GREEN), R.string.help_row_green),
    HelpRow(listOf(Btn.YELLOW), R.string.stream_info),
    HelpRow(listOf(Btn.BLUE), R.string.help_row_blue),
    HelpRow(listOf(Btn.BACK), R.string.help_row_back)
)

val HELP_PAGES = HELP_STEPS.size + 1
