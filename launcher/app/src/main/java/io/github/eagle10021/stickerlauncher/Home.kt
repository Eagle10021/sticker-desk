package io.github.eagle10021.stickerlauncher

import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The cards on each home page; a page with nothing switched on is left out. */
/** Pages of columns of cards: one column on a phone, two or three on a tablet. */
typealias Page = List<List<Card>>

fun homePages(store: Store, tablet: Boolean, landscape: Boolean, dragging: Boolean = false): List<Page> {
    val layout: List<Page> = when {
        !tablet -> listOf(
            listOf(listOf(Card.Greeting, Card.Clock, Card.Weather, Card.Music)),
            listOf(listOf(Card.Calendar, Card.Note, Card.Palette)),
            listOf(listOf(Card.Buddy, Card.Todo)),
            listOf(listOf(Card.Doodle)),
        )
        landscape -> listOf(
            listOf(listOf(Card.Greeting, Card.Clock, Card.Palette), listOf(Card.Weather, Card.Music, Card.Calendar), listOf(Card.Buddy, Card.Note, Card.Todo)),
            listOf(listOf(Card.Doodle)),
        )
        else -> listOf(
            listOf(listOf(Card.Greeting, Card.Clock, Card.Weather, Card.Music, Card.Palette, Card.Note), listOf(Card.Calendar, Card.Buddy, Card.Todo)),
            listOf(listOf(Card.Doodle)),
        )
    }
    val rest = layout.map { page -> page.map { column -> column.filter(store::shows) }.filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }
    // The app grid, when there is one, is the first page and stands in for the clean page.
    val first: List<Page> = when {
        dragging || ((store.homeGrid.items.isNotEmpty() || store.glanceId >= 0 || store.glanceNative) && store.shows(Card.Apps)) -> listOf(listOf(listOf(Card.Apps)))
        store.cleanPage -> listOf(emptyList())
        else -> emptyList()
    }
    val left: List<Page> = if (store.shows(Card.Server)) listOf(listOf(listOf(Card.Server))) else emptyList()
    return left + (first + rest).ifEmpty { listOf(emptyList()) }
}

@Composable
fun Home(
    store: Store, apps: Apps, pager: PagerState, pages: List<Page>,
    openDrawer: () -> Unit, openPanel: () -> Unit, openSettings: () -> Unit,
    editing: Boolean = false, stopEditing: () -> Unit = {}, openSearch: () -> Unit = openDrawer,
) {
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    // Sticker changes are kept here while editing and saved on Done.
    var draft by remember(editing) { mutableStateOf(store.stickers) }
    val shown = if (editing) draft else store.stickers
    val addSticker = rememberPicker { name -> draft = draft + Sticker(java.util.UUID.randomUUID().toString(), pager.currentPage, 0.3f, 0.25f, 140f, 0f, name) }
    val buzz = rememberBuzz()
    // A tick as the page passes the halfway mark, like a notch under the finger, not after it settles.
    LaunchedEffect(pager) {
        var last = pager.currentPage
        androidx.compose.runtime.snapshotFlow { pager.currentPage }.collect { if (it != last) { last = it; buzz(Buzz.Tick) } }
    }
    CompositionLocalProvider(LocalSquish provides store.squish) { TapEffects(store.tapEffect, store.tapBuzz, !editing) {
    Column(
        Modifier.fillMaxSize()
            // Swipe up for the apps, down for the quick panel.
            .pointerInput(editing) {
                if (editing) return@pointerInput
                var travelled = 0f
                detectVerticalDragGestures(
                    onDragStart = { travelled = 0f },
                    onDragEnd = {
                        val enough = 70.dp.toPx()
                        if (travelled < -enough) openDrawer() else if (travelled > enough) openPanel()
                    },
                ) { change, amount -> travelled += amount; change.consume() }
            }
            .pointerInput(editing) { if (!editing) detectTapGestures(onTap = { focus.clearFocus() }, onLongPress = { openSettings() }) }
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        if (editing) StickerToolbar(addSticker) {
            store.stickers.filter { old -> draft.none { it.id == old.id } }.forEach { Art.delete(context, it.art) }
            store.stickers = draft
            stopEditing()
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { index ->
            val columns = pages.getOrNull(index).orEmpty()
            val wobble = LocalFeel.current.wobble
            Box(Modifier.fillMaxSize().graphicsLayer {
                if (wobble) {
                    val offset = ((pager.currentPage - index) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                    rotationZ = offset * 3.5f
                    val shrink = 1f - kotlin.math.abs(offset) * 0.08f
                    scaleX = shrink; scaleY = shrink
                    alpha = 1f - kotlin.math.abs(offset) * 0.35f
                    // Fading through an offscreen layer would clip tape that hangs past the page edge.
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                }
            }) {
            Row(Modifier.fillMaxSize().padding(horizontal = if (columns.size > 1) 24.dp else 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            columns.forEach { cards ->
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                if (Card.Greeting in cards) Styled(store, Card.Greeting) { GreetingCard(store, openSettings) }
                if (Card.Clock in cards) Styled(store, Card.Clock) { ClockCard(store) }
                if (Card.Weather in cards || Card.Music in cards) Row(Modifier.fillMaxWidth().height(184.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (Card.Weather in cards) { val half = Modifier.weight(1f).fillMaxHeight(); Styled(store, Card.Weather) { WeatherCard(store, openSettings, half) } }
                    if (Card.Music in cards) { val half = Modifier.weight(1f).fillMaxHeight(); Styled(store, Card.Music) { MusicCard(half) } }
                }
                if (Card.Calendar in cards) Styled(store, Card.Calendar) { CalendarCard() }
                if (Card.Note in cards) Styled(store, Card.Note) { NoteCard(store) }
                if (Card.Palette in cards) Styled(store, Card.Palette) { PaletteCard() }
                if (Card.Buddy in cards) Styled(store, Card.Buddy) { BuddyCard(store) }
                if (Card.Todo in cards) { val rest = Modifier.weight(1f); Styled(store, Card.Todo) { TodoCard(store, rest) } }
                if (Card.Server in cards) { val rest = Modifier.weight(1f); WidgetsPage(store, pager.currentPage == index && pager.settledPage == index, openSettings, rest) }
                if (Card.Apps in cards) { GlanceStrip(store); val rest = Modifier.weight(1f); AppGrid(store, apps, rest) }
                if (Card.Doodle in cards) { val rest = Modifier.weight(1f); Styled(store, Card.Doodle) { DoodleCard(store, rest) } }
            }
            }
            }
            if (editing || shown.any { it.page == index }) StickerLayer(shown, index, editing, { s -> draft = draft.map { if (it.id == s.id) s else it } }, { s -> draft = draft - s })
            }
        }
        if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
            val colors = LocalSticker.current
            repeat(pages.size) { index ->
                val current = pager.currentPage == index
                val width by androidx.compose.animation.core.animateDpAsState(if (current) 24.dp else 10.dp, Bounce.popDp(), label = "dot")
                Box(Modifier.padding(horizontal = 3.dp).size(width, 10.dp).clip(Circle)
                    .background(if (current) colors.accent else colors.card).border(1.5.dp, colors.ink, Circle))
            }
        }
        if (store.showDock) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Dock(store, apps, openDrawer, openSearch) } else Spacer(Modifier.height(12.dp))
    }
    } }
}

@Composable
private fun Dock(store: Store, apps: Apps, openDrawer: () -> Unit, openSearch: () -> Unit) {
    val entries = store.dock.filter { store.folder(it) != null || apps.find(it) != null }.take(5)
    @Composable
    fun Entries(size: androidx.compose.ui.unit.Dp, round: Boolean) = entries.forEach { entry ->
        val folder = store.folder(entry)
        if (folder != null) { FolderIcon(folder, store, apps, round, size); return@forEach }
        val app = apps.find(entry)!!
        var menu by remember { mutableStateOf(false) }
        Box {
            @OptIn(ExperimentalFoundationApi::class)
            val spot = remember { Spot() }; val view = androidx.compose.ui.platform.LocalView.current
            Image(app.themed, app.label, Modifier.size(size).pressBounce().spot(spot).combinedClickable(onClick = { apps.launch(app, view, spot) }, onLongClick = { menu = true }))
            DropdownMenu(menu, { menu = false }) {
                AppShortcuts(app, apps) { menu = false }
                DropdownMenuItem({ Text("Remove from dock") }, { menu = false; store.dock = store.dock - app.id })
                DropdownMenuItem({ Text("App info") }, { menu = false; apps.info(app) })
            }
        }
    }
    if (store.classicDock) {
        // Like the Pixel launcher: a plain row of icons over the wallpaper and a search bar below.
        val colors = LocalSticker.current
        val drag = LocalDrag.current
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp).trackRect { drag.dockRect = it }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { Entries(58.dp, true) }
            Row(Modifier.fillMaxWidth().height(54.dp).pressBounce(0.95f).clip(RoundedCornerShape(50)).background(colors.card).clickable(onClick = openSearch).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.search, null, Modifier.size(22.dp), tint = colors.text)
                Spacer(Modifier.width(14.dp))
                Text("Search apps and the web", Modifier.weight(1f), color = colors.faint, style = MaterialTheme.typography.bodyLarge)
                Icon(Icons.grid, "All apps", Modifier.size(34.dp).clip(Circle).clickable(onClick = openDrawer).padding(6.dp), tint = colors.text)
            }
        }
    } else StickerBox(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), radius = 32.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Entries(52.dp, false)
            RoundButton(Icons.grid, "All apps", size = 50.dp, selected = true, onClick = openDrawer)
        }
    }
}

@Composable
private fun CardTitle(text: String, color: Color = LocalSticker.current.faint) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
private fun GreetingCard(store: Store, openSettings: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val now = rememberMinute()
    val battery = rememberBattery()
    val free = remember(now.hour) { StatFs(Environment.getDataDirectory().path).availableBytes / 1_000_000_000 }
    val greeting = when (now.hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Good night" }
    StickerBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pick = rememberPicker { name -> Art.delete(context, store.avatar); store.avatar = name }
                Avatar(store.name, 56.dp, store.avatar, onClick = pick)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f).clickable(onClick = openSettings)) {
                    CardTitle(greeting)
                    Text(store.name.ifBlank { "Add your name" }, style = MaterialTheme.typography.headlineMedium, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("${battery.percent}%" + if (battery.charging) " charging" else " battery", icon = Icons.bolt, selected = true) { context.openBattery() }
                Pill("$free GB free") { context.openSystemSettings() }
            }
        }
    }
}

@Composable
private fun ClockCard(store: Store) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val now = rememberMinute()
    val hour = if (store.clock24) now.hour else (now.hour % 12).let { if (it == 0) 12 else it }
    StickerBox(Modifier.fillMaxWidth(), onClick = { context.openClock() }) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), style = MaterialTheme.typography.titleMedium, color = colors.text)
                if (!store.clock24) CardTitle(if (now.hour < 12) "AM" else "PM")
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(hour / 10); Tile(hour % 10)
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(2) { Box(Modifier.size(10.dp).clip(Circle).background(colors.ink)) }
                }
                Tile(now.minute / 10); Tile(now.minute % 10)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                // Sunday first.
                listOf("S", "M", "T", "W", "T", "F", "S").forEachIndexed { index, day ->
                    val today = now.dayOfWeek.value % 7 == index
                    Box(Modifier.size(30.dp).clip(Circle).background(if (today) colors.accent else colors.soft.copy(alpha = 0.5f))
                        .border(if (today) 2.dp else 0.dp, if (today) colors.ink else colors.soft, Circle), contentAlignment = Alignment.Center) {
                        Text(day, style = MaterialTheme.typography.labelSmall, color = if (today) colors.onAccent else colors.text)
                    }
                }
            }
        }
    }
}

/** One digit of the split-flap clock: on a change the top flap falls to show the new digit. */
@Composable
private fun Tile(digit: Int) {
    val colors = LocalSticker.current
    val flips = LocalFeel.current.flip
    var before by remember { mutableStateOf(digit) }
    val fall = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(digit) {
        if (digit != before) {
            if (flips) {
                fall.snapTo(0f)
                fall.animateTo(1f, androidx.compose.animation.core.tween(560, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            before = digit
        }
    }
    val t = fall.value
    val old = if (t < 1f) before else digit
    StickerBox(Modifier.size(62.dp, 80.dp), fill = colors.accent, radius = 16.dp, lift = 3.dp, alignment = Alignment.TopCenter) {
        Column {
            Half(digit, top = true)
            Half(old, top = false)
        }
        // First the old top half folds down over the hinge, then the new bottom half lands.
        if (t < 0.5f) Half(old, top = true, Modifier.graphicsLayer {
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            rotationX = -180f * t
            cameraDistance = 10f * density
        }, shade = t)
        else if (t < 1f) Half(digit, top = false, Modifier.padding(top = 40.dp).graphicsLayer {
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
            rotationX = 180f * (1f - t)
            cameraDistance = 10f * density
        }, shade = 1f - t)
        Box(Modifier.padding(top = 39.25.dp).fillMaxWidth().height(1.5.dp).background(colors.ink.copy(alpha = 0.35f)))
    }
}

/** The top or bottom half of a digit card. */
@Composable
private fun Half(digit: Int, top: Boolean, modifier: Modifier = Modifier, shade: Float = 0f) {
    val colors = LocalSticker.current
    Box(modifier.size(62.dp, 40.dp).clipToBounds().background(colors.accent)) {
        Box(Modifier.fillMaxWidth().wrapContentHeight(if (top) Alignment.Top else Alignment.Bottom, unbounded = true).height(80.dp), contentAlignment = Alignment.Center) {
            Text(digit.toString(), fontSize = 50.sp, fontWeight = FontWeight.Black, color = colors.onAccent)
        }
        if (shade > 0f) Box(Modifier.matchParentSize().background(colors.ink.copy(alpha = shade * 0.35f)))
    }
}

@Composable
private fun WeatherCard(store: Store, openSettings: () -> Unit, modifier: Modifier) {
    val colors = LocalSticker.current
    val forecast = remember(store.weather) { Forecast.decode(store.weather) }
    StickerBox(modifier, fill = colors.soft, onClick = openSettings) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            if (store.city.isBlank()) {
                CardTitle("Weather", colors.onSoft.copy(alpha = 0.75f))
                Text("Set your city to see the forecast", color = colors.onSoft, style = MaterialTheme.typography.bodyLarge)
                Pill("Choose city", onClick = openSettings)
            } else if (forecast == null) {
                CardTitle(store.city, colors.onSoft.copy(alpha = 0.75f))
                Text("No forecast yet", color = colors.onSoft, style = MaterialTheme.typography.bodyLarge)
                Text("It is fetched when the phone is online", color = colors.onSoft.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium)
            } else {
                CardTitle(forecast.condition, colors.onSoft.copy(alpha = 0.75f))
                Text("${forecast.temperature}°", fontSize = 46.sp, fontWeight = FontWeight.Black, color = colors.onSoft)
                Text("H ${forecast.high}°  L ${forecast.low}°\n${forecast.humidity}% humidity", style = MaterialTheme.typography.bodyMedium, color = colors.onSoft.copy(alpha = 0.75f))
                Text(forecast.place, style = MaterialTheme.typography.labelLarge, color = colors.onSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MusicCard(modifier: Modifier) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val track = NotificationFeed.track
    val granted = NotificationFeed.granted(context)
    StickerBox(modifier, fill = colors.warm) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            if (!granted) {
                CardTitle("Now playing", colors.onWarm.copy(alpha = 0.75f))
                Text("Needs notification access", color = colors.onWarm, style = MaterialTheme.typography.bodyLarge)
                Pill("Allow") { context.openNotificationAccess() }
            } else if (track == null) {
                CardTitle("Now playing", colors.onWarm.copy(alpha = 0.75f))
                Text("Nothing playing", color = colors.onWarm, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(36.dp))
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (track.art != null) {
                        Image(track.art, null, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).border(2.dp, colors.ink, RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    } else CardTitle("Now playing", colors.onWarm.copy(alpha = 0.75f))
                }
                Column {
                    Text(track.title, color = colors.onWarm, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = colors.onWarm.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    RoundButton(Icons.previous, "Previous", size = 36.dp, onClick = NotificationFeed::previous)
                    RoundButton(if (track.playing) Icons.pause else Icons.play, "Play or pause", size = 40.dp, selected = true, onClick = NotificationFeed::playPause)
                    RoundButton(Icons.next, "Next", size = 36.dp, onClick = NotificationFeed::next)
                }
            }
        }
    }
}

@Composable
private fun CalendarCard() {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val today = rememberMinute().toLocalDate()
    var shift by remember { mutableStateOf(0) }
    val month = YearMonth.from(today).plusMonths(shift.toLong())
    val leading = month.atDay(1).dayOfWeek.value % 7
    StickerBox(Modifier.fillMaxWidth(), onClick = { context.openCalendar() }) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { shift = 0 }) {
                    CardTitle(month.year.toString())
                    Text(month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()), style = MaterialTheme.typography.titleLarge, color = colors.text)
                }
                RoundButton(Icons.left, "Previous month", size = 36.dp) { shift-- }
                Spacer(Modifier.width(10.dp))
                RoundButton(Icons.right, "Next month", size = 36.dp) { shift++ }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa").forEach {
                    Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = colors.faint)
                }
            }
            val weeks = (leading + month.lengthOfMonth() + 6) / 7
            repeat(weeks) { week ->
                Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                    repeat(7) { column ->
                        val day = week * 7 + column - leading + 1
                        Box(Modifier.weight(1f).height(28.dp), contentAlignment = Alignment.Center) {
                            if (day in 1..month.lengthOfMonth()) {
                                val current = month.atDay(day) == today
                                Box(Modifier.size(28.dp).clip(Circle).background(if (current) colors.accent else androidx.compose.ui.graphics.Color.Transparent)
                                    .border(if (current) 2.dp else 0.dp, if (current) colors.ink else androidx.compose.ui.graphics.Color.Transparent, Circle), contentAlignment = Alignment.Center) {
                                    Text(day.toString(), style = MaterialTheme.typography.bodyMedium, color = if (current) colors.onAccent else colors.text)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteCard(store: Store) {
    val colors = LocalSticker.current
    StickerBox(Modifier.fillMaxWidth().height(120.dp), fill = colors.warm, radius = 14.dp) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CardTitle("Sticky note", colors.onWarm.copy(alpha = 0.75f))
            Entry(store.note, { store.note = it.take(600) }, "Write something", Modifier.fillMaxSize(), singleLine = false,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), color = colors.onWarm)
        }
    }
}

@Composable
private fun PaletteCard() {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val colors = LocalSticker.current
    StickerBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { CardTitle("Palette from your wallpaper") }
                Pill("Wallpaper", icon = Icons.image, selected = true) { context.pickWallpaper() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.primaryContainer, scheme.tertiaryContainer).forEach {
                    Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(it).border(2.dp, colors.ink, RoundedCornerShape(10.dp)))
                }
            }
        }
    }
}

@Composable
private fun TodoCard(store: Store, modifier: Modifier) {
    val colors = LocalSticker.current
    var draft by remember { mutableStateOf("") }
    fun add() {
        if (draft.isNotBlank()) store.todos = store.todos + Todo(draft.trim(), false)
        draft = ""
    }
    StickerBox(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CardTitle("To-do")
                    val left = store.todos.count { !it.done }
                    Text(if (left == 0) "All done" else "$left to do", style = MaterialTheme.typography.titleLarge, color = colors.text)
                }
                if (store.todos.any { it.done }) Pill("Clear done") { store.todos = store.todos.filter { !it.done } }
            }
            // The entry sits above the list, clear of the keyboard.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StickerBox(Modifier.weight(1f), radius = 50.dp, lift = 2.dp) {
                    Entry(draft, { draft = it.take(120) }, "Add a task", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        actions = KeyboardActions(onDone = { add() }))
                }
                RoundButton(Icons.plus, "Add", selected = true) { add() }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(store.todos) { index, item ->
                    Row(Modifier.fillMaxWidth().clickable { store.todos = store.todos.toMutableList().also { it[index] = item.copy(done = !item.done) } },
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(if (item.done) colors.accent else colors.card)
                            .border(2.dp, colors.ink, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                            if (item.done) Icon(Icons.check, "Done", Modifier.size(18.dp), tint = colors.onAccent)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(item.text, Modifier.weight(1f), color = if (item.done) colors.faint else colors.text,
                            textDecoration = if (item.done) TextDecoration.LineThrough else null, style = MaterialTheme.typography.bodyLarge)
                        Icon(Icons.close, "Delete", Modifier.size(30.dp).clickable { store.todos = store.todos.filterIndexed { i, _ -> i != index } }.padding(7.dp), tint = colors.faint)
                    }
                }
            }
        }
    }
}
