package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** A dock folder: up to four of its apps in a small tile. */
@Composable
fun FolderIcon(folder: Folder, store: Store, apps: Apps, round: Boolean = false, size: androidx.compose.ui.unit.Dp = 52.dp) {
    val colors = LocalSticker.current
    var open by remember { mutableStateOf(false) }
    val inside = folder.apps.mapNotNull(apps::find)
    var editing by remember { mutableStateOf(false) }
    // Like the Pixel launcher's: four previews filling the circle.
    val minis: @Composable (Float, androidx.compose.ui.unit.Dp) -> Unit = { share, gap ->
        // The top-left two by two of the opened folder, so each app keeps its place.
        val across = folderColumns(inside.size)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            listOf(listOf(0, 1), listOf(across, across + 1)).forEach { pair ->
                val apps = pair.mapNotNull { inside.getOrNull(it) }
                if (apps.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(gap)) { apps.forEach { Image(it.themed, null, Modifier.size(size * share)) } }
            }
        }
    }
    if (round) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val backdrop = lerp(androidx.compose.ui.graphics.Color(Pastel.read(context)?.iconBack ?: context.getColor(android.R.color.system_accent1_100)), androidx.compose.ui.graphics.Color.White, 0.55f)
        Box {
            @OptIn(ExperimentalFoundationApi::class)
            val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val morph = rememberMorphProgress(pressed || open)
            Box(Modifier.size(size).pressBounce(0.9f).clip(MorphShape(FolderMorph, morph)).background(backdrop)
                .combinedClickable(interactionSource = source, indication = null, onClick = { open = true }, onLongClick = { editing = true }),
                contentAlignment = Alignment.Center) { minis(0.45f, 0.dp) }
            val buzz = rememberBuzz()
            androidx.compose.runtime.LaunchedEffect(open) { if (open) buzz(Buzz.Click) }
            if (open) PixelFolder(folder, inside, store, apps, size) { open = false }
        }
        if (editing) FolderSheet(folder, store, apps) { editing = false }
        return
    }
    StickerBox(Modifier.size(size), fill = colors.soft, radius = 16.dp, lift = 2.dp, onClick = { open = true }, alignment = Alignment.Center) { minis(0.37f, 2.dp) }
    if (open) FolderSheet(folder, store, apps) { open = false }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderSheet(folder: Folder, store: Store, apps: Apps, close: () -> Unit) {
    val colors = LocalSticker.current
    var name by remember { mutableStateOf(folder.name) }
    val inside = folder.apps.mapNotNull(apps::find)
    fun rename() { if (name.isNotBlank() && name != folder.name) store.change(folder.copy(name = name.trim())) }
    Dialog({ rename(); close() }) {
        val pop = remember { androidx.compose.animation.core.Animatable(0.6f) }
        androidx.compose.runtime.LaunchedEffect(Unit) { pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f, visibilityThreshold = 0.0005f)) }
        StickerBox(Modifier.fillMaxWidth().graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = ((pop.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Entry(name, { name = it.take(24) }, "Folder name", Modifier.weight(1f),
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                        actions = KeyboardActions(onDone = { rename() }))
                    RoundButton(Icons.close, "Close", size = 40.dp) { rename(); close() }
                }
                if (inside.isEmpty()) Text("This folder is empty.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                LazyVerticalGrid(GridCells.Fixed(4), Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(inside, key = { it.id }) { app ->
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            val spot = remember { Spot() }; val view = androidx.compose.ui.platform.LocalView.current
                            Column(Modifier.fillMaxWidth().spot(spot).combinedClickable(onClick = { rename(); apps.launch(app, view, spot); close() }, onLongClick = { menu = true }),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Image(app.themed, null, Modifier.size(52.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(app.label, color = colors.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            }
                            DropdownMenu(menu, { menu = false }) {
                                AppShortcuts(app, apps) { menu = false; close() }
                                DropdownMenuItem({ Text("Remove from folder") }, { menu = false; store.change(folder.copy(apps = folder.apps - app.id)) })
                                DropdownMenuItem({ Text("App info") }, { menu = false; apps.info(app) })
                            }
                        }
                    }
                }
                Text("Hold an app for its menu to take it out. On the home screen, drop an app onto a folder to add it.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                Pill("Remove folder", Modifier.fillMaxWidth()) { store.removeFolder(folder); close() }
            }
        }
    }
}

/** Puts an app into an existing dock folder or a new one. */
@Composable
fun FolderPicker(app: AppEntry, store: Store, apps: Apps, close: () -> Unit) {
    val colors = LocalSticker.current
    var name by remember { mutableStateOf("") }
    val room = store.dock.count { store.folder(it) != null || apps.find(it) != null } < 5 || app.id in store.dock
    fun create() { if (room) { store.newFolder(name.trim(), app.id); close() } }
    Dialog(close) {
        StickerBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Add ${app.label} to", style = MaterialTheme.typography.titleLarge, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                store.folders.filter { it.entry in store.dock }.forEach { folder ->
                    val there = app.id in folder.apps
                    Pill(if (there) "${folder.name} (already in it)" else folder.name, Modifier.fillMaxWidth()) {
                        if (!there) store.change(folder.copy(apps = folder.apps + app.id))
                        close()
                    }
                }
                StickerBox(Modifier.fillMaxWidth(), radius = 50.dp, lift = 2.dp) {
                    Entry(name, { name = it.take(24) }, "New folder name", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                        actions = KeyboardActions(onDone = { create() }))
                }
                if (room) Pill("Make a new folder on the dock", Modifier.fillMaxWidth(), selected = true) { create() }
                else Text("No room on the dock for another folder. Remove something from it to make one.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The first page's icons and folders, placed on a grid like the Pixel launcher's. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppGrid(store: Store, apps: Apps, modifier: Modifier) {
    val tablet = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
    val grid = store.homeGrid.on(androidx.compose.ui.platform.LocalContext.current)
    val iconSize = if (tablet) 68.dp else 56.dp
    val label = MaterialTheme.typography.labelMedium.copy(color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp,
        shadow = androidx.compose.ui.graphics.Shadow(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f), blurRadius = 8f))
    val drag = LocalDrag.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth().trackRect { drag.gridRect = it }) {
        val cellWidth = maxWidth / grid.cols
        val cellHeight = maxHeight / grid.rows
        // The cell an app would land in.
        val area = drag.gridRect
        if (drag.active && area != null && area.contains(drag.pos)) {
            val cx = ((drag.pos.x - area.left) / (area.width / grid.cols)).toInt().coerceIn(0, grid.cols - 1)
            val cy = ((drag.pos.y - area.top) / (area.height / grid.rows)).toInt().coerceIn(0, grid.rows - 1)
            Box(Modifier.offset(cellWidth * cx, cellHeight * cy).size(cellWidth, cellHeight).padding(6.dp)
                .clip(RoundedCornerShape(22.dp)).background(LocalSticker.current.card.copy(alpha = 0.55f)))
        }
        if (grid.items.none { it.y == 0 } && store.glanceId < 0 && !store.glanceNative) {
            val now = rememberMinute()
            Text(now.format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d")), Modifier.padding(start = 8.dp, top = 8.dp),
                style = MaterialTheme.typography.headlineSmall.copy(color = androidx.compose.ui.graphics.Color.White, shadow = label.shadow))
        }
        grid.items.forEach { item ->
            androidx.compose.runtime.key(item.entry, item.x, item.y) {
                var menu by remember { mutableStateOf(false) }
                Box(Modifier.offset(cellWidth * item.x, cellHeight * item.y).size(cellWidth, cellHeight), contentAlignment = Alignment.Center) {
                    val folder = store.folder(item.entry)
                    val app = if (folder == null) apps.find(item.entry) else null
                    // A folder just made springs up past its size and settles.
                    val pop = remember { androidx.compose.animation.core.Animatable(if (folder != null && store.justMade == folder.id) 0.2f else 1f) }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        if (pop.value < 1f) {
                            pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.38f, stiffness = 320f, visibilityThreshold = 0.001f))
                            if (store.justMade == folder?.id) store.justMade = ""
                        }
                    }
                    if (folder != null || app != null) Column(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (folder != null) FolderIcon(folder, store, apps, round = true, size = iconSize)
                        else { val spot = remember { Spot() }; val view = androidx.compose.ui.platform.LocalView.current
                            Image(app!!.themed, app.label, Modifier.size(iconSize).pressBounce().spot(spot).combinedClickable(onClick = { apps.launch(app, view, spot) }, onLongClick = {})
                                .dragSource(item.entry, app.themed, item, menu = { menu = true })) }
                        Spacer(Modifier.height(6.dp))
                        Text(folder?.name ?: app!!.label, Modifier.widthIn(max = cellWidth - 4.dp), style = label, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        if (app != null) AppShortcuts(app, apps) { menu = false }
                        DropdownMenuItem({ Text("Remove from home") }, { menu = false; store.homeGrid = store.homeGrid.copy(items = store.homeGrid.items - item) })
                        if (app != null) DropdownMenuItem({ Text("App info") }, { menu = false; apps.info(app) })
                    }
                }
            }
        }
    }
}

/** The Pixel launcher's folder: a small panel just above the icon, with the name underneath the apps. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PixelFolder(folder: Folder, inside: List<AppEntry>, store: Store, apps: Apps, iconSize: androidx.compose.ui.unit.Dp, gone: () -> Unit) {
    val colors = LocalSticker.current
    val intro = rememberIntro()
    // Closing plays the shrink first; the popup goes once it has finished.
    var closing by remember { mutableStateOf(false) }
    // The panel is laid out at full size from the start, so its window is placed correctly;
    // only its drawing grows, out of the folder icon.
    val grow = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The growth starts once the popup's window has drawn, so that none of it plays unseen.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        if (!closing) grow.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 420f, visibilityThreshold = 0.0005f))
    }
    fun close() {
        if (closing) return
        closing = true
        scope.launch { grow.animateTo(0f, androidx.compose.animation.core.tween(170)); gone() }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The Pixel launcher's folder grid: 2x2 for up to four apps, then three across, nine to a page.
    val columns = folderColumns(inside.size)
    val pages = inside.chunked(9)
    // Like the Pixel launcher: centred over the folder icon, kept inside the screen edges.
    var pivot by remember { mutableStateOf(0.5f) }
    val margin = with(density) { 14.dp.roundToPx() }
    val gap = with(density) { 10.dp.roundToPx() }
    val place = remember {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
                val width = popupContentSize.width
                val x = (anchorBounds.center.x - width / 2).coerceIn(margin, (windowSize.width - width - margin).coerceAtLeast(margin))
                val y = (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(margin)
                if (width > 0) pivot = ((anchorBounds.center.x - x).toFloat() / width).coerceIn(0f, 1f)
                return androidx.compose.ui.unit.IntOffset(x, y)
            }
        }
    }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = place,
        onDismissRequest = { close() },
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Column(Modifier.graphicsLayer {
            val v = grow.value
            scaleX = 0.2f + 0.8f * v; scaleY = 0.2f + 0.8f * v
            alpha = (v * 2.5f).coerceIn(0f, 1f)
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(pivot, 1f)
        }.clip(RoundedCornerShape(28.dp)).background(colors.card).padding(horizontal = 12.dp, vertical = 14.dp)) {
            val paging = androidx.compose.foundation.pager.rememberPagerState { pages.size }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val rows = minOf(3, (inside.size + columns - 1) / columns).coerceAtLeast(1)
            androidx.compose.foundation.pager.HorizontalPager(paging, Modifier.width(84.dp * columns).height(104.dp * rows), verticalAlignment = Alignment.Top) { pageIndex ->
                Column {
                    pages[pageIndex].chunked(columns).forEachIndexed { line, row ->
                        Row {
                            row.forEachIndexed { place, app ->
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    val spot = remember { Spot() }; val view = androidx.compose.ui.platform.LocalView.current
                                    Column(Modifier.width(84.dp).height(104.dp).popIn(line, place) { intro.value }.pressBounce().spot(spot)
                                        .combinedClickable(onClick = { apps.launch(app, view, spot); close() }, onLongClick = { menu = true }).padding(top = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        Image(app.themed, null, Modifier.size(60.dp))
                                        Spacer(Modifier.height(6.dp))
                                        Text(app.label, color = colors.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                    }
                                    DropdownMenu(menu, { menu = false }) {
                                        AppShortcuts(app, apps) { menu = false; close() }
                                        DropdownMenuItem({ Text("Remove from folder") }, { menu = false; store.change(folder.copy(apps = folder.apps - app.id)) })
                                        DropdownMenuItem({ Text("App info") }, { menu = false; apps.info(app) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.width(84.dp * columns).padding(start = 10.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(folder.name.ifBlank { "Folder" }, Modifier.weight(1f), color = colors.text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pages.size > 1) {
                    val current = paging.currentPage
                    Icon(Icons.left, "Previous page", Modifier.size(30.dp).clip(Circle).clickable(enabled = current > 0) { scope.launch { paging.animateScrollToPage(current - 1) } }.padding(5.dp),
                        tint = colors.text.copy(alpha = if (current > 0) 1f else 0.35f))
                    repeat(pages.size) { i ->
                        val wide by androidx.compose.animation.core.animateDpAsState(if (i == current) 18.dp else 7.dp, Bounce.popDp(), label = "dot")
                        Box(Modifier.padding(horizontal = 2.dp).size(wide, 7.dp).clip(Circle).background(colors.text.copy(alpha = if (i == current) 0.9f else 0.35f)))
                    }
                    Icon(Icons.right, "Next page", Modifier.size(30.dp).clip(Circle).clickable(enabled = current < pages.size - 1) { scope.launch { paging.animateScrollToPage(current + 1) } }.padding(5.dp),
                        tint = colors.text.copy(alpha = if (current < pages.size - 1) 1f else 0.35f))
                }
            }
        }
    }
}

/** The Pixel launcher's folder grid: two across for up to four apps, otherwise three. */
fun folderColumns(count: Int) = when (count) { 0, 1 -> 1; 2, 3, 4 -> 2; else -> 3 }
