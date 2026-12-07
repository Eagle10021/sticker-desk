package io.github.eagle10021.stickerlauncher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class Overlay { None, Drawer, Panel, Settings }

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private lateinit var apps: Apps
    private lateinit var torch: Torch
    private lateinit var widgets: WidgetFlow

    private var overlay by mutableStateOf(Overlay.None)
    /** Set when an app carried out of the list is let go, so the closing list is not drawn again. */
    private var dropped by mutableStateOf(false)
    private var resumed by mutableIntStateOf(0)
    private var editingStickers by mutableStateOf(false)
    private var typing by mutableStateOf(false)
    private val drag = DragState()
    private var homePresses by mutableIntStateOf(0)
    private var onScreen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        store = Store(this)
        Store.live = store
        apps = Apps(this).also { it.start() }
        torch = Torch(this)
        widgets = WidgetFlow(this, store)
        setContent { StickerTheme { Launcher() } }
    }

    override fun onStart() {
        super.onStart()
        onScreen = true
        widgets.start()
    }

    override fun onStop() {
        onScreen = false
        widgets.stop()
        super.onStop()
    }

    @Deprecated("Widget set-up results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        widgets.result(requestCode, resultCode == RESULT_OK)
    }

    override fun onResume() {
        super.onResume()
        resumed++
        Updater.maybeCheck(this, store)
    }

    override fun onDestroy() {
        if (Store.live === store) Store.live = null
        apps.stop()
        super.onDestroy()
    }

    /** The home button while the launcher is already in front returns to the first page. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) {
            overlay = Overlay.None
            editingStickers = false
            homePresses++
        }
    }

    @Composable
    private fun Launcher() {
        val focus = LocalFocusManager.current
        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
        val tablet = configuration.smallestScreenWidthDp >= 600
        val pages = homePages(store, tablet, configuration.screenWidthDp > configuration.screenHeightDp, drag.active)
        val homeIndex = if (store.shows(Card.Server)) 1 else 0
        val pager = rememberPagerState(initialPage = homeIndex) { pages.size }
        // The sheets are always light.
        val dark = false

        // Over the wallpaper the status icons follow its brightness; on a sheet they follow the theme.
        val paleWallpaper = remember(resumed) {
            val hints = getSystemService(WallpaperManager::class.java).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.colorHints ?: 0
            hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        }
        LaunchedEffect(overlay, dark, paleWallpaper) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val darkIcons = if (overlay == Overlay.None) paleWallpaper else !dark
            controller.isAppearanceLightStatusBars = darkIcons
            controller.isAppearanceLightNavigationBars = darkIcons
        }
        LaunchedEffect(homePresses) { if (homePresses > 0 && pages.isNotEmpty()) { focus.clearFocus(); pager.animateScrollToPage(homeIndex) } }
        LaunchedEffect(overlay) { focus.clearFocus() }
        LaunchedEffect(apps.all) { if (!store.dockChosen && apps.all.isNotEmpty()) store.dock = apps.suggestedDock() }

        // The forecast is refreshed only while the launcher is visible, when it is over an hour old.
        LaunchedEffect(onScreen, resumed, store.city, store.fahrenheit) {
            while (onScreen && store.city.isNotBlank() && store.shows(Card.Weather)) {
                val wanted = "${store.city}|${store.fahrenheit}"
                val age = System.currentTimeMillis() - (Forecast.decode(store.weather)?.fetchedAt ?: 0)
                var wait = Weather.MAXIMUM_AGE - age
                if (store.weatherFor != wanted || wait <= 0) {
                    val city = store.city
                    val fahrenheit = store.fahrenheit
                    val forecast = withContext(Dispatchers.IO) { Weather.fetch(city, fahrenheit) }
                    if (forecast != null) {
                        store.weather = forecast.encode()
                        store.weatherFor = wanted
                        wait = Weather.MAXIMUM_AGE
                    } else wait = 10 * 60 * 1000L
                }
                delay(wait)
            }
        }

        BackHandler { overlay = Overlay.None }
        BackHandler(editingStickers && overlay == Overlay.None) { editingStickers = false }
        // On the server page the wallpaper is blurred (where the phone allows it) and washed with the card colour.
        val serverShown = if (store.shows(Card.Server) && pages.size > 1) {
            val p = pager.currentPage + pager.currentPageOffsetFraction
            (1f - p).coerceIn(0f, 1f)
        } else 0f
        val blurOk = remember { getSystemService(android.view.WindowManager::class.java).isCrossWindowBlurEnabled }
        LaunchedEffect(Unit) { if (blurOk) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)) }
        LaunchedEffect(serverShown, overlay) {
            if (blurOk) window.setBackgroundBlurRadius(if (overlay == Overlay.None) (serverShown * 60).toInt() else 0)
        }
        LaunchedEffect(drag.active) { if (drag.active && pages.isNotEmpty()) pager.scrollToPage(homeIndex) }
        drag.onEnd = { if (overlay == Overlay.Drawer) { dropped = true; overlay = Overlay.None } }
        LaunchedEffect(overlay) { if (overlay == Overlay.Drawer) dropped = false }
        drag.onDrop = { entry, from, at -> place(entry, from, at) }
        androidx.compose.runtime.CompositionLocalProvider(LocalDrag provides drag, LocalFeel provides store.feel, LocalWidgetFlow provides widgets) {
        Box(Modifier.fillMaxSize()) {
            val wash = LocalSticker.current.card
            if (serverShown > 0f && overlay == Overlay.None) Box(Modifier.fillMaxSize().background(wash.copy(alpha = serverShown * if (blurOk) 0.3f else 0.55f)))
            // The home screen is not drawn behind a full-screen sheet.
            AnimatedVisibility(overlay == Overlay.None || drag.active, enter = fadeIn(), exit = fadeOut()) {
                Home(store, apps, pager, pages, { typing = false; overlay = Overlay.Drawer }, { if (store.ownPanel || !openShade()) overlay = Overlay.Panel }, { overlay = Overlay.Settings }, editingStickers, { editingStickers = false }, { typing = true; overlay = Overlay.Drawer })
            }
            AnimatedVisibility(overlay == Overlay.Drawer, enter = slideInVertically(Bounce.sheet()) { it / 3 } + fadeIn(), exit = slideOutVertically { it / 4 } + fadeOut()) {
                // While an app is carried out of the list, the list stays (it holds the finger) but is not drawn.
                Box(Modifier.graphicsLayer { alpha = if (drag.active || dropped) 0f else 1f }) { Sheet { Drawer(store, apps, torch, { overlay = Overlay.None }, { overlay = Overlay.Settings }, typing) } }
            }
            AnimatedVisibility(overlay == Overlay.Panel, enter = slideInVertically(Bounce.sheet()) { -it / 3 } + fadeIn(), exit = slideOutVertically { -it / 4 } + fadeOut()) {
                Sheet { PullToClose(upward = true, close = { overlay = Overlay.None }) { QuickPanel(store, torch, resumed, { overlay = Overlay.None }, { overlay = Overlay.Settings }) } }
            }
            AnimatedVisibility(overlay == Overlay.Settings, enter = slideInVertically(Bounce.sheet()) { it / 3 } + fadeIn(), exit = slideOutVertically { it / 4 } + fadeOut()) {
                Sheet { SettingsScreen(store, resumed, { overlay = Overlay.None }, { overlay = Overlay.None; editingStickers = true }) }
            }
            drag.icon?.let { icon ->
                val half = with(androidx.compose.ui.platform.LocalDensity.current) { 32.dp.toPx() }
                androidx.compose.foundation.Image(icon, null, Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((drag.pos.x - half).toInt(), (drag.pos.y - half * 1.4f).toInt()) }
                    .size(64.dp).graphicsLayer { scaleX = 1.12f; scaleY = 1.12f; shadowElevation = 12f; shape = Circle; clip = true })
            }
        }
        }
    }

    /** Puts a carried app on the dock, or on the home grid at the cell under the finger (the nearest free one). */
    private fun place(entry: String, from: GridItem?, at: androidx.compose.ui.geometry.Offset) {
        val dock = drag.dockRect
        val grid = store.homeGrid.on(this)
        val dockRoom = entry in store.dock || store.dock.count { store.folder(it) != null || apps.find(it) != null } < 5
        if (dock != null && dock.contains(at) && store.showDock && dockRoom) {
            if (from != null) store.homeGrid = grid.copy(items = grid.items - from)
            if (entry !in store.dock) store.dock = store.dock.filter { store.folder(it) != null || apps.find(it) != null } + entry
            return
        }
        // Without a grid on screen to aim at, the app takes the first free cell.
        val area = drag.gridRect ?: run { if (!addToHome(store, entry)) full(); return }
        val cx = ((at.x - area.left) / (area.width / grid.cols)).toInt().coerceIn(0, grid.cols - 1)
        val cy = ((at.y - area.top) / (area.height / grid.rows)).toInt().coerceIn(0, grid.rows - 1)
        val others = grid.items.filter { it != from && it.entry != entry }
        // Dropped on an icon: the two become a folder; dropped on a folder: it joins it.
        val under = others.firstOrNull { it.x == cx && it.y == cy }
        if (under != null && !entry.startsWith(Folder.FOLDER)) {
            val folder = store.folder(under.entry)
            if (folder != null) store.change(folder.copy(apps = (folder.apps + entry).distinct()))
            else if (!under.entry.startsWith(Folder.FOLDER)) {
                val made = Folder(System.currentTimeMillis().toString(36), "Folder", listOf(under.entry, entry))
                store.folders = store.folders + made
                store.justMade = made.id
                Haptics.play(this, Buzz.Confirm)
                store.homeGrid = grid.copy(items = others - under + GridItem(made.entry, cx, cy))
                return
            }
            store.homeGrid = grid.copy(items = others)
            return
        }
        val taken = others.map { it.x to it.y }.toSet()
        val spot = (0 until grid.cols).flatMap { x -> (0 until grid.rows).map { y -> x to y } }
            .filter { it !in taken }
            .minByOrNull { (x, y) -> (x - cx) * (x - cx) + (y - cy) * (y - cy) } ?: run { full(); return }
        store.homeGrid = grid.copy(items = others + GridItem(entry, spot.first, spot.second))
        store.show(Card.Apps, true)
    }

    private fun full() = android.widget.Toast.makeText(this, "The home screen is full", android.widget.Toast.LENGTH_SHORT).show()

    /** Keeps taps on a sheet's empty parts from reaching anything beneath it. */
    @Composable
    private fun Sheet(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures() }) { content() }
    }
}
