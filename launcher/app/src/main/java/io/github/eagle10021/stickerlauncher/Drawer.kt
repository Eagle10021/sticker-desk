package io.github.eagle10021.stickerlauncher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class Command(val title: String, val words: String, val run: (Context) -> Unit)

private fun commands(torch: Torch, openSettings: () -> Unit) = listOfNotNull(
    Command("Change wallpaper and colours", "wallpaper style theme colors colours background") { it.pickWallpaper() },
    Command("Internet", "wifi wi-fi internet data network") { it.openInternet() },
    Command("Bluetooth", "bluetooth headphones") { it.openBluetooth() },
    if (torch.available) Command("Flashlight on or off", "torch flashlight light") { torch.toggle() } else null,
    Command("Do Not Disturb", "dnd do not disturb silent focus") { it.openDoNotDisturb() },
    Command("Alarms and timers", "alarm timer clock stopwatch") { it.openClock() },
    Command("Battery", "battery power charge") { it.openBattery() },
    Command("Phone settings", "settings system") { it.openSystemSettings() },
    Command("Launcher settings", "launcher settings cards home") { openSettings() },
)

@Composable
fun Drawer(store: Store, apps: Apps, torch: Torch, close: () -> Unit, openSettings: () -> Unit, typing: Boolean = false) {
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(typing) { if (typing) runCatching { searchFocus.requestFocus() } }
    val context = LocalContext.current
    val colors = LocalSticker.current
    val intro = rememberIntro()
    // Columns the app grid ends up with (Adaptive 86 dp inside 12 dp side padding), so tiles pop in row by row.
    val columns = maxOf(1, (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 24) / 86)
    var query by remember { mutableStateOf("") }
    val words = query.trim().lowercase()
    val keypad = words == "calc" || words == "calculator"
    val result = Calc.evaluate(query)
    // Names starting with the search come before names that only contain it.
    // Also by initials, so that "ytm" finds YouTube Music.
    fun initials(label: String) = label.lowercase().split(' ', '-', '.').filter { it.isNotEmpty() }.joinToString("") { it.take(1) }
    val found = if (words.isEmpty()) apps.all else apps.all.filter { it.label.lowercase().contains(words) || (words.length >= 2 && initials(it.label).startsWith(words)) }
        .sortedByDescending { it.label.lowercase().startsWith(words) }
    val address = words.takeIf { it.length > 3 && ' ' !in it && '.' in it.trim('.') && !it.startsWith("=") && result == null }
    val matching = if (words.length < 2) emptyList() else commands(torch, openSettings).filter { command ->
        command.words.split(' ').any { it.startsWith(words) } || command.title.lowercase().contains(words)
    }
    // Pulling down at the top of the list, or anywhere outside it, follows the finger and closes the drawer.
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val pulled = remember { Animatable(0f) }
    val far = with(LocalDensity.current) { 110.dp.toPx() }
    fun release(speed: Float) {
        if (pulled.value > far || (speed > 1800f && pulled.value > 0f)) { focus.clearFocus(); close() }
        else scope.launch { pulled.animateTo(0f) }
    }
    // A buzz as the list opens, and a light tick for about every row scrolled and at either end.
    LaunchedEffect(Unit) { Haptics.play(context, Buzz.Click) }
    val row = with(LocalDensity.current) { 96.dp.toPx() }
    val notches = remember { Notches(context, row) }
    val pull = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // While pulled, an upward drag first undoes the pull.
                if (available.y < 0 && pulled.value > 0) {
                    val used = maxOf(available.y, -pulled.value)
                    scope.launch { pulled.snapTo(pulled.value + used) }
                    return Offset(0f, used)
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                notches.scrolled(consumed.y, available.y)
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                scope.launch { pulled.snapTo(pulled.value + available.y) }
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled.value <= 0f) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }
    Column(Modifier.fillMaxSize()
        .offset { IntOffset(0, pulled.value.roundToInt()) }
        .graphicsLayer { alpha = 1f - (pulled.value / (far * 3)).coerceIn(0f, 0.5f) }
        .nestedScroll(pull)
        .draggable(rememberDraggableState { delta -> scope.launch { pulled.snapTo((pulled.value + delta).coerceAtLeast(0f)) } },
            Orientation.Vertical, onDragStopped = { release(it) })
        .background(colors.card.copy(alpha = 0.92f)).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StickerBox(Modifier.weight(1f), radius = 50.dp, lift = 3.dp) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.search, null, Modifier.size(20.dp), tint = colors.faint)
                    Spacer(Modifier.width(10.dp))
                    Entry(query, { query = it.take(80) }, "Search apps and the web", Modifier.weight(1f).focusRequester(searchFocus),
                        keyboard = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        actions = KeyboardActions(onGo = {
                            if (result != null) copy(context, result)
                            else found.firstOrNull()?.let { apps.launch(it); close() } ?: matching.firstOrNull()?.let { it.run(context) }
                                ?: if (words.isNotEmpty()) { openWeb(context, query.trim(), address); close() } else Unit
                        }))
                }
            }
            RoundButton(Icons.close, "Close") { if (query.isEmpty()) close() else query = "" }
        }
        if (keypad) Keypad(Modifier.weight(1f))
        else LazyVerticalGrid(GridCells.Adaptive(86.dp), Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (result != null) item(span = { GridItemSpan(maxLineSpan) }) {
                StickerBox(Modifier.fillMaxWidth().padding(horizontal = 4.dp), fill = colors.accent, onClick = { copy(context, result) }) {
                    Column(Modifier.padding(18.dp)) {
                        Text("= $result", fontSize = 34.sp, fontWeight = FontWeight.Black, color = colors.onAccent)
                        Text("Tap to copy", style = MaterialTheme.typography.labelSmall, color = colors.onAccent)
                    }
                }
            }
            items(matching, span = { GridItemSpan(maxLineSpan) }) { command ->
                StickerBox(Modifier.fillMaxWidth().padding(horizontal = 4.dp), radius = 50.dp, lift = 3.dp,
                    onClick = { command.run(context); if (!command.title.startsWith("Flash")) close() }) {
                    Text(command.title, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = colors.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (words.isNotEmpty() && !keypad) item(span = { GridItemSpan(maxLineSpan) }) {
                val target = if (address != null) "Open $address" else "Search the web for \u201c${query.trim()}\u201d"
                StickerBox(Modifier.fillMaxWidth().padding(horizontal = 4.dp), radius = 50.dp, lift = 3.dp, onClick = {
                    openWeb(context, query.trim(), address); close()
                }) { Text(target, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            itemsIndexed(found, key = { _, it -> it.id }) { index, app -> AppTile(app, store, apps, close, index / columns, index % columns) { intro.value } }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(48.dp)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(app: AppEntry, store: Store, apps: Apps, close: () -> Unit, row: Int = 0, column: Int = 0, intro: () -> Float = { 1f }) {
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current
    if (picking) FolderPicker(app, store, apps) { picking = false }
    Box {
        val spot = remember { Spot() }; val view = androidx.compose.ui.platform.LocalView.current
        Column(Modifier.fillMaxWidth().popIn(row, column, intro).pressBounce(buzz = false).spot(spot).combinedClickable(onClick = { apps.launch(app, view, spot); close() }, onLongClick = {}).dragSource(app.id, app.themed, menu = { menu = true }).padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Image(app.icon, null, Modifier.size(56.dp))
            Spacer(Modifier.height(6.dp))
            Text(app.label, color = LocalSticker.current.text, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        DropdownMenu(menu, { menu = false }) {
            AppShortcuts(app, apps) { menu = false; close() }
            val onHome = store.homeGrid.items.any { it.entry == app.id }
            DropdownMenuItem({ Text(if (onHome) "On the home screen" else "Add to home screen") }, {
                menu = false
                if (addToHome(store, app.id)) { Haptics.play(context, Buzz.Confirm); close() }
                else android.widget.Toast.makeText(context, "The home screen is full", android.widget.Toast.LENGTH_SHORT).show()
            }, enabled = !onHome)
            val docked = app.id in store.dock
            val full = !docked && store.dock.count { store.folder(it) != null || apps.find(it) != null } >= 5
            DropdownMenuItem({ Text(if (docked) "Remove from dock" else if (full) "The dock is full" else "Add to dock") }, {
                menu = false
                store.dock = if (docked) store.dock - app.id else store.dock.filter { store.folder(it) != null || apps.find(it) != null } + app.id
            }, enabled = !full)
            DropdownMenuItem({ Text("Add to a dock folder") }, { menu = false; picking = true })
            DropdownMenuItem({ Text("App info") }, { menu = false; apps.info(app) })
            DropdownMenuItem({ Text("Uninstall") }, { menu = false; apps.uninstall(app) })
        }
    }
}

/** Ticks while the app list scrolls: one per row's worth of travel, and one on reaching an end. */
private class Notches(private val context: Context, private val row: Float) {
    private var travelled = 0f
    private var atEnd = false
    private var last = 0L

    fun scrolled(consumed: Float, leftOver: Float) {
        if (consumed != 0f) {
            atEnd = false
            travelled += kotlin.math.abs(consumed)
            if (travelled >= row) { travelled %= row; tick() }
        } else if (leftOver != 0f && !atEnd) {
            atEnd = true
            travelled = 0f
            tick()
        }
    }

    private fun tick() {
        // A fast fling would otherwise blur the ticks into a buzz.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - last < 45) return
        last = now
        Haptics.play(context, Buzz.Tick)
    }
}

/** Puts an app in the first free cell of the home grid; false when the grid is full. */
fun addToHome(store: Store, entry: String): Boolean {
    val grid = store.homeGrid
    if (grid.items.any { it.entry == entry }) return true
    val taken = grid.items.map { it.x to it.y }.toSet()
    val spot = (0 until grid.rows).flatMap { y -> (0 until grid.cols).map { x -> x to y } }.firstOrNull { it !in taken } ?: return false
    store.homeGrid = grid.copy(items = grid.items + GridItem(entry, spot.first, spot.second))
    store.show(Card.Apps, true)
    return true
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Result", text))
}

@Composable
private fun Keypad(modifier: Modifier) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    var sum by remember { mutableStateOf("") }
    val value = Calc.evaluate(sum)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StickerBox(Modifier.fillMaxWidth().weight(1f), onClick = { value?.let { copy(context, it) } }) {
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.End) {
                Text(sum.ifEmpty { "0" }, fontSize = 26.sp, color = colors.faint, maxLines = 2, textAlign = TextAlign.End)
                Text(value ?: "", fontSize = 44.sp, fontWeight = FontWeight.Black, color = colors.text, maxLines = 1)
            }
        }
        listOf(listOf("C", "(", ")", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"), listOf("1", "2", "3", "+"), listOf("0", ".", "⌫", "="))
            .forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { key ->
                        val operator = key in listOf("÷", "×", "−", "+", "=", "C")
                        StickerBox(Modifier.weight(1f).height(60.dp), fill = if (operator) colors.accent else colors.card, radius = 50.dp, lift = 3.dp,
                            alignment = Alignment.Center, onClick = {
                                sum = when (key) {
                                    "C" -> ""
                                    "⌫" -> sum.dropLast(1)
                                    "=" -> value ?: sum
                                    else -> (sum + key).take(60)
                                }
                            }) {
                            Text(key, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (operator) colors.onAccent else colors.text)
                        }
                    }
                }
            }
        Spacer(Modifier.height(28.dp))
    }
}

/** Opens the address, or searches the web for the text, in the browser. */
private fun openWeb(context: Context, text: String, address: String?) {
    val url = if (address != null) (if ("://" in address) address else "https://$address") else "https://duckduckgo.com/?q=" + android.net.Uri.encode(text)
    context.open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
}
