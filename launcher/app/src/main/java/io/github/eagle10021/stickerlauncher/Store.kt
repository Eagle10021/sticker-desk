package io.github.eagle10021.stickerlauncher

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.eagle10021.stickerlauncher.capsule.Press
import org.json.JSONArray
import org.json.JSONObject

data class Todo(val text: String, val done: Boolean)

/** An app or folder at a cell of the first page's grid. */
data class GridItem(val entry: String, val x: Int, val y: Int)
data class HomeGrid(val cols: Int = 4, val rows: Int = 6, val items: List<GridItem> = emptyList()) {
    /** Tablets get a wider grid, which keeps every phone position valid. */
    fun on(context: Context): HomeGrid =
        if (context.resources.configuration.smallestScreenWidthDp >= 600) copy(cols = maxOf(cols, 6), rows = maxOf(rows, 6)) else this
}

/** A named group of apps that sits on the dock. */
data class Folder(val id: String, val name: String, val apps: List<String>) {
    val entry: String get() = FOLDER + id
    companion object { const val FOLDER = "folder:" }
}

/** The home screen cards that can be switched off. */
enum class Card(val title: String) {
    Greeting("Greeting"), Clock("Clock"), Weather("Weather"), Music("Now playing"),
    Calendar("Calendar"), Todo("To-do"), Note("Sticky note"), Palette("Palette"), Buddy("Desk buddy"), Doodle("Doodle board"), Apps("App grid"), Server("Widgets page"),
}

/** Everything the launcher remembers, kept on the phone only. */
class Store(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private val long = { key: String, fallback: Long -> Persisted(prefs.getLong(key, fallback)) { prefs.edit().putLong(key, it).apply() } }
    private val number = { key: String, fallback: Int -> Persisted(prefs.getInt(key, fallback)) { prefs.edit().putInt(key, it).apply() } }
    var name by stored("name", "")
    /** Hours between update checks; 0 checks only when asked. */
    var updateEvery by number("updateEvery", 24)
    var updateChecked by long("updateChecked", 0L)
    /** A newer version found by the last check, or empty. */
    var updateReady by stored("updateReady", "")
    var note by stored("note", "")
    var city by stored("city", "")
    var fahrenheit by flag("fahrenheit", false)
    var clock24 by flag("clock24", android.text.format.DateFormat.is24HourFormat(context))
    var weather by stored("weather", "")
    var weatherFor by stored("weatherFor", "")

    var capsuleIdle by flag("capsuleIdle", false)
    var capsuleCharging by flag("capsuleCharging", true)
    var capsuleMusic by flag("capsuleMusic", true)
    var capsuleNotices by flag("capsuleNotices", true)
    var capsuleDevices by flag("capsuleDevices", true)
    var capsuleRinger by flag("capsuleRinger", true)
    var capsuleTorch by flag("capsuleTorch", true)
    var capsuleMusicStay by flag("capsuleMusicStay", false)
    var capsuleColour by stored("capsuleColour", "black")
    var capsuleSize by stored("capsuleSize", "normal")
    var capsuleSeconds by number("capsuleSeconds", 3)
    var capsuleNudge by number("capsuleNudge", 0)
    var capsuleShiftX by number("capsuleShiftX", 0)
    var capsuleWidth by number("capsuleWidth", 0)
    var capsuleHeight by number("capsuleHeight", 0)
    var capsuleRound by number("capsuleRound", 32)
    var capsuleOutline by flag("capsuleOutline", true)
    var capsuleMotion by stored("capsuleMotion", "expressive")
    var capsuleChargingCard by flag("capsuleChargingCard", false)
    var capsuleDownloads by flag("capsuleDownloads", true)
    var capsuleTimers by flag("capsuleTimers", true)
    var capsuleCalls by flag("capsuleCalls", true)
    var capsuleNavigation by flag("capsuleNavigation", true)
    var capsuleMessageText by flag("capsuleMessageText", true)
    /** Apps whose notifications the capsule leaves alone, one package a line. */
    var capsuleMuted by stored("capsuleMuted", "")
    var capsuleSliders by flag("capsuleSliders", true)
    var capsuleButtons by flag("capsuleButtons", true)
    /** Apps and contacts on the quick card, and barcode cards, as JSON lists. */
    var capsuleShortcuts by stored("capsuleShortcuts", "[]")
    var capsuleCards by stored("capsuleCards", "[]")
    var gestureTap by stored(Press.Tap.key, Press.Tap.usual)
    var gestureDouble by stored(Press.Double.key, Press.Double.usual)
    var gestureHold by stored(Press.Hold.key, Press.Hold.usual)
    var gestureLeft by stored(Press.Left.key, Press.Left.usual)
    var gestureRight by stored(Press.Right.key, Press.Right.usual)
    var gestureDown by stored(Press.Down.key, Press.Down.usual)
    var gestureUp by stored(Press.Up.key, Press.Up.usual)
    var ownPanel by flag("ownPanel", false)
    var themedIcons by flag("themedIcons", true)
    var wallpaperPastel by flag("wallpaperPastel", true)
    var cleanPage by flag("cleanPage", false)
    var showDock by flag("showDock", true)
    var classicDock by flag("classicDock", context.resources.configuration.smallestScreenWidthDp < 600)
    var tapEffect by stored("tapEffect", "None")
    var squish by flag("squish", true)
    var tapBuzz by flag("tapBuzz", false)
    var haptics by stored("haptics", "full")
    var hapticStrength by number("hapticStrength", 80)
    var animPopIn by flag("animPopIn", true)
    var animWobble by flag("animWobble", true)
    var animFlip by flag("animFlip", true)
    val feel: Feel get() = Feel(when (haptics) { "off" -> 0; "light" -> 1; else -> 2 }, animPopIn, squish, animWobble, animFlip)
    var fingerDoodle by flag("fingerDoodle", context.resources.configuration.smallestScreenWidthDp < 600)
    var buddyName by stored("buddyName", "Buddy")
    var avatar by stored("avatar", "")
    var haUrl by stored("haUrl", "")
    /** The id of a folder just made on the home screen, so that it pops in once. Not saved. */
    var justMade by mutableStateOf("")
    var glanceId by number("glanceId", -1)
    var glanceNative by flag("glanceNative", false)
    var glanceInk by stored("glanceInk", "auto")
    var iconPack by stored("iconPack", "")
    var haAgent by stored("haAgent", "")
    /** Title of the Home Assistant card; empty uses the name set in Home Assistant. */
    var haName by stored("haName", "")
    /** What the assistant is called on its chat card; empty says "your assistant". */
    var haAssistantName by stored("haAssistantName", "")
    var haToken by stored("haToken", "")
    private var buddyUsual by stored("buddyUsual", "")
    private var buddySleepy by stored("buddySleepy", "")
    private var buddyCharging by stored("buddyCharging", "")
    private var buddyLow by stored("buddyLow", "")

    fun buddyArt(mood: Mood): String = when (mood) { Mood.Usual -> buddyUsual; Mood.Sleepy -> buddySleepy; Mood.Charging -> buddyCharging; Mood.Low -> buddyLow }
    fun setBuddyArt(mood: Mood, name: String) {
        when (mood) { Mood.Usual -> buddyUsual = name; Mood.Sleepy -> buddySleepy = name; Mood.Charging -> buddyCharging = name; Mood.Low -> buddyLow = name }
    }

    private var styleState by mutableStateOf(readStyles())
    fun style(card: Card): CardStyle = styleState[card.name] ?: defaultStyle(card)
    fun resetStyles() {
        styleState = emptyMap()
        prefs.edit().remove("cardStyles").apply()
    }
    fun setAllStyles(style: CardStyle) {
        styleState = Card.entries.associate { it.name to style }
        prefs.edit().putString("cardStyles", JSONObject(styleState.mapValues { it.value.encode() }).toString()).apply()
    }
    fun setStyle(card: Card, style: CardStyle) {
        styleState = styleState + (card.name to style)
        prefs.edit().putString("cardStyles", JSONObject(styleState.mapValues { it.value.encode() }).toString()).apply()
    }
    private fun readStyles(): Map<String, CardStyle> = runCatching {
        val json = JSONObject(prefs.getString("cardStyles", "{}")!!)
        json.keys().asSequence().associateWith { CardStyle.decode(json.getString(it)) }
    }.getOrDefault(emptyMap())

    private var stickerState by mutableStateOf(readStickers())
    var stickers: List<Sticker>
        get() = stickerState
        set(value) {
            stickerState = value
            val array = JSONArray()
            value.forEach {
                array.put(JSONObject().put("id", it.id).put("page", it.page).put("x", it.x.toDouble()).put("y", it.y.toDouble())
                    .put("size", it.size.toDouble()).put("angle", it.angle.toDouble()).put("art", it.art))
            }
            prefs.edit().putString("stickers", array.toString()).apply()
        }
    private fun readStickers(): List<Sticker> = runCatching {
        val array = JSONArray(prefs.getString("stickers", "[]"))
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Sticker(o.getString("id"), o.getInt("page"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
                o.getDouble("size").toFloat(), o.getDouble("angle").toFloat(), o.getString("art"))
        }
    }.getOrDefault(emptyList())

    private var hiddenState by mutableStateOf(prefs.getStringSet("hidden", emptySet())!!.toSet())
    private var dockState by mutableStateOf(readList("dock"))
    private var todoState by mutableStateOf(readTodos())
    private var folderState by mutableStateOf(readFolders())
    private var gridState by mutableStateOf(readGrid())
    private var widgetState by mutableStateOf(WidgetFlow.decode(prefs.getString("widgets", "[]") ?: "[]"))
    private var pinState by mutableStateOf(
        readList("haPins")
    )

    var homeGrid: HomeGrid
        get() = gridState
        set(value) {
            gridState = value
            val items = JSONArray()
            value.items.forEach { items.put(JSONObject().put("entry", it.entry).put("x", it.x).put("y", it.y)) }
            prefs.edit().putString("homeGrid", JSONObject().put("cols", value.cols).put("rows", value.rows).put("items", items).toString()).apply()
        }

    private fun readGrid(): HomeGrid = runCatching {
        val json = JSONObject(prefs.getString("homeGrid", "{}")!!)
        val items = json.optJSONArray("items") ?: JSONArray()
        HomeGrid(json.optInt("cols", 4), json.optInt("rows", 6), List(items.length()) { i ->
            val o = items.getJSONObject(i); GridItem(o.getString("entry"), o.getInt("x"), o.getInt("y"))
        })
    }.getOrDefault(HomeGrid())

    /**
     * Replaces the dock, the folders and the first page's grid with a layout read from another
     * launcher. Folders are referred to as "folder#<index>" in the dock and grid.
     */
    fun importLayout(json: JSONObject) {
        val list = json.getJSONArray("folders")
        val stamp = System.currentTimeMillis().toString(36)
        val made = List(list.length()) { i ->
            val o = list.getJSONObject(i); val apps = o.getJSONArray("apps")
            Folder("$stamp$i", o.getString("name"), List(apps.length()) { apps.getString(it) })
        }
        fun resolve(entry: String) = if (entry.startsWith("folder#")) made[entry.removePrefix("folder#").toInt()].entry else entry
        folders = made
        val dockList = json.getJSONArray("dock")
        dock = List(dockList.length()) { resolve(dockList.getString(it)) }
        val grid = json.getJSONObject("grid"); val items = grid.getJSONArray("items")
        homeGrid = HomeGrid(grid.getInt("cols"), grid.getInt("rows"), List(items.length()) { i ->
            val o = items.getJSONObject(i); GridItem(resolve(o.getString("entry")), o.getInt("x"), o.getInt("y"))
        })
        show(Card.Apps, true)
    }

    companion object {
        /** The launcher's own copy while it runs, so that an import shows at once. */
        var live: Store? = null
    }

    var folders: List<Folder>
        get() = folderState
        set(value) {
            folderState = value
            val array = JSONArray()
            value.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("apps", JSONArray(it.apps))) }
            prefs.edit().putString("folders", array.toString()).apply()
        }

    fun folder(entry: String): Folder? =
        if (entry.startsWith(Folder.FOLDER)) folderState.firstOrNull { it.entry == entry } else null

    /** A new folder holding one app, placed on the dock. */
    fun newFolder(name: String, app: String) {
        val folder = Folder(System.currentTimeMillis().toString(36), name.ifBlank { "Folder" }, listOf(app))
        folders = folders + folder
        dock = dock - app + folder.entry
    }

    fun change(folder: Folder) { folders = folders.map { if (it.id == folder.id) folder else it } }

    fun removeFolder(folder: Folder) {
        folders = folders.filter { it.id != folder.id }
        dock = dock - folder.entry
        homeGrid = homeGrid.copy(items = homeGrid.items.filter { it.entry != folder.entry })
    }
    val dockChosen: Boolean get() = prefs.contains("dock")

    fun shows(card: Card) = card.name !in hiddenState
    fun show(card: Card, visible: Boolean) {
        hiddenState = if (visible) hiddenState - card.name else hiddenState + card.name
        prefs.edit().putStringSet("hidden", hiddenState).apply()
    }

    var widgets: List<WidgetSlot>
        get() = widgetState
        set(value) {
            widgetState = value
            prefs.edit().putString("widgets", WidgetFlow.encode(value)).apply()
        }

    /** Home Assistant entities pinned to the widgets page. */
    var pinned: List<String>
        get() = pinState
        set(value) {
            pinState = value
            prefs.edit().putString("haPins", JSONArray(value).toString()).apply()
        }

    var dock: List<String>
        get() = dockState
        set(value) {
            dockState = value
            prefs.edit().putString("dock", JSONArray(value).toString()).apply()
        }

    var todos: List<Todo>
        get() = todoState
        set(value) {
            todoState = value
            val array = JSONArray()
            value.forEach { array.put(JSONObject().put("text", it.text).put("done", it.done)) }
            prefs.edit().putString("todos", array.toString()).apply()
        }

    private fun readList(key: String): List<String> = runCatching {
        val array = JSONArray(prefs.getString(key, "[]"))
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())

    private fun readFolders(): List<Folder> = runCatching {
        val array = JSONArray(prefs.getString("folders", "[]"))
        List(array.length()) { i ->
            val item = array.getJSONObject(i)
            val apps = item.getJSONArray("apps")
            Folder(item.getString("id"), item.getString("name"), List(apps.length()) { apps.getString(it) })
        }
    }.getOrDefault(emptyList())

    private fun readTodos(): List<Todo> = runCatching {
        val array = JSONArray(prefs.getString("todos", "[]"))
        List(array.length()) { array.getJSONObject(it).let { item -> Todo(item.getString("text"), item.getBoolean("done")) } }
    }.getOrDefault(emptyList())

    private fun stored(key: String, fallback: String) = Persisted(prefs.getString(key, fallback) ?: fallback) { prefs.edit().putString(key, it).apply() }
    private fun flag(key: String, fallback: Boolean) = Persisted(prefs.getBoolean(key, fallback)) { prefs.edit().putBoolean(key, it).apply() }

    /** Compose state that writes through to the preferences. */
    class Persisted<T>(initial: T, private val write: (T) -> Unit) {
        private var state by mutableStateOf(initial)
        operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>): T = state
        operator fun setValue(owner: Any?, property: kotlin.reflect.KProperty<*>, value: T) {
            state = value
            write(value)
        }
    }
}
