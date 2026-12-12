package io.github.eagle10021.stickerlauncher

import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import io.github.eagle10021.stickerlauncher.capsule.CapsuleService

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun SettingsScreen(store: Store, resumed: Int, close: () -> Unit, editStickers: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val focus = LocalFocusManager.current
    var city by remember { mutableStateOf(store.city) }
    var isHome by remember(resumed) { mutableStateOf(context.isDefaultHome()) }
    val askHome = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { isHome = context.isDefaultHome() }
    val notifications = remember(resumed) { NotificationFeed.granted(context) }
    val dimming = remember(resumed) { Settings.System.canWrite(context) }
    fun saveCity() {
        store.city = city.trim()
        // A new city starts without the old forecast.
        store.weather = ""
        store.weatherFor = ""
        focus.clearFocus()
    }
    var page by remember { mutableStateOf("") }
    var styling by remember { mutableStateOf<Card?>(null) }
    androidx.activity.compose.BackHandler(page.isNotEmpty()) { page = "" }
    val capsuleOn = remember(resumed) { CapsuleService.enabled(context) }
    androidx.compose.runtime.key(page) {
    Column(Modifier.fillMaxSize().background(colors.card.copy(alpha = 0.97f)).statusBarsPadding().navigationBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (page.isNotEmpty()) { RoundButton(Icons.left, "Back") { page = "" }; Spacer(Modifier.width(12.dp)) }
            Text(page.ifEmpty { "Settings" }, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = colors.text)
            RoundButton(Icons.close, "Close", onClick = close)
        }
        when (page) {
            "" -> {
                if (!isHome) Pill("Make this my home app", Modifier.fillMaxWidth(), selected = true) { runCatching { askHome.launch(context.homeRequest()) } }
                Section("You") {
                    val pickFace = rememberPicker { name -> Art.delete(context, store.avatar); store.avatar = name }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(store.name, 52.dp, store.avatar, onClick = pickFace)
                        Pill(if (store.avatar.isEmpty()) "Choose a picture" else "Change picture", onClick = pickFace)
                        if (store.avatar.isNotEmpty()) Pill("Remove") { Art.delete(context, store.avatar); store.avatar = "" }
                    }
                    Field(store.name, { store.name = it.take(30) }, "Your name", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { focus.clearFocus() }
                    Toggle("24-hour clock", store.clock24) { store.clock24 = it }
                }
                Pill("Wallpaper and colours", Modifier.fillMaxWidth(), icon = Icons.image) { context.pickWallpaper() }
                Menu("Home screen", "Dock, colours and the first page") { page = "Home screen" }
                Menu("Cards", "Which cards show and how they look") { page = "Cards" }
                Menu("Search", "Apps and the web") { page = "Search" }
                Menu("Weather", store.city.ifBlank { "No city yet" }) { page = "Weather" }
                Menu("Home Assistant", if (store.haToken.isBlank()) "Not connected" else "Connected") { page = "Home Assistant" }
                Menu("Desk buddy", store.buddyName) { page = "Desk buddy" }
                Menu("Stickers and doodles", if (store.stickers.isEmpty()) "No stickers yet" else "${store.stickers.size} stickers") { page = "Stickers and doodles" }
                Menu("Taps and feel", if (store.tapEffect == "None") "Squishy presses" else store.tapEffect) { page = "Taps and feel" }
                Menu("Camera capsule", if (capsuleOn) "On" else "Off") { page = "Camera capsule" }
                Menu("Permissions", "Notifications and brightness") { page = "Permissions" }
                Menu("Updates", store.updateReady.takeIf { it.isNotEmpty() && Updater.newer(it, Updater.installed(context).second) }?.let { "Version $it is out" }
                    ?: ("Version " + remember { Updater.installed(context).second })) { page = "Updates" }
                Menu("Help", "Gestures and tips") { page = "Help" }
            }
            "Home screen" -> Section("Home screen") {
                Toggle("Clean first page (wallpaper only)", store.cleanPage) { store.cleanPage = it }
                Toggle("Show the dock", store.showDock) { store.showDock = it }
                if (store.showDock) Toggle("Pixel-style dock with a search bar", store.classicDock) { store.classicDock = it }
                Toggle("Themed icons on the dock and in folders", store.themedIcons) { store.themedIcons = it }
                Toggle("At a Glance: date and weather on the first page", store.glanceNative) { store.glanceNative = it }
                Text("Drawn by the launcher from your Weather city, in a colour that reads on the wallpaper. Tap it to open the calendar.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                if (store.glanceNative) {
                    Text("Text colour", color = colors.text, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Auto", selected = store.glanceInk == "auto") { store.glanceInk = "auto" }
                        Pill("Dark", selected = store.glanceInk == "dark") { store.glanceInk = "dark" }
                        Pill("Light", selected = store.glanceInk == "light") { store.glanceInk = "light" }
                    }
                    if (store.glanceInk == "auto") {
                        var reading by remember(resumed) { mutableStateOf(WallpaperTone.canRead()) }
                        if (reading) Text("Auto reads the average brightness of the top quarter of your wallpaper.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                        else {
                            Text("Auto is a rough guess from the wallpaper's colours. For the real brightness behind the text, allow the launcher to read the wallpaper picture. Android calls this All files access; the launcher only reads the wallpaper, once per wallpaper, and never opens or sends your files.",
                                color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                            Pill("Allow reading the wallpaper", Modifier.fillMaxWidth()) {
                                context.open(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + context.packageName)))
                            }
                        }
                    }
                }
                val widgets = LocalWidgetFlow.current
                if (widgets != null && widgets.glanceProvider() != null) {
                    Toggle("Use Google's own At a Glance widget instead", store.glanceId >= 0) { on ->
                        if (!on) widgets.removeGlance()
                        else if (!widgets.addGlance()) android.widget.Toast.makeText(context, "At a Glance is not on this device", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    Text("Needs the Google app. It follows the phone's dark mode, so its text can be hard to read on a light wallpaper.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                }
                val packs = remember { IconPack.installed(context) }
                Text("Icon pack", color = colors.text, style = MaterialTheme.typography.titleMedium)
                if (packs.isEmpty()) Text("No icon packs installed. Packs for Nova, ADW or Go launchers from the Play Store work here.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                else androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Default", selected = store.iconPack.isEmpty()) { store.iconPack = "" }
                    packs.forEach { (id, label) -> Pill(label, selected = store.iconPack == id) { store.iconPack = id } }
                }
                Toggle("Pastels from the wallpaper's own colours", store.wallpaperPastel) {
                    store.wallpaperPastel = it
                    (context as? android.app.Activity)?.recreate()
                }
                Toggle("Swipe down opens the sticker panel", store.ownPanel) { store.ownPanel = it }
                Text("When off, swiping down opens Android's notifications and your Quick Settings tiles.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            }
            "Search" -> Section("Search") {
                Text("Search matches app names and initials, such as ytm for YouTube Music, does sums, and offers a web search through DuckDuckGo in your browser. Nothing you type is sent anywhere until you choose that web search.",
                    color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            }
            "Cards" -> {
                Section("Look for every card") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill("Scrapbook", Modifier.weight(1f)) { store.resetStyles() }
                        Pill("Simple", Modifier.weight(1f)) { store.setAllStyles(CardStyle()) }
                    }
                    Text("Scrapbook adds tape, charms and paper patterns. Simple keeps plain rounded cards.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                }
                Section("Cards") {
                    Card.entries.forEach { card ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(card.title, Modifier.weight(1f), color = colors.text, style = MaterialTheme.typography.bodyLarge)
                            if (store.shows(card) && card != Card.Apps && card != Card.Server) { Pill("Style") { styling = card }; Spacer(Modifier.width(10.dp)) }
                            Switch(store.shows(card), { store.show(card, it) })
                        }
                    }
                }
            }
            "Weather" -> Section("Weather") {
                Field(city, { city = it.take(60) }, "City, for example Ottawa", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { saveCity() }
                Pill("Save city", selected = city.trim() != store.city) { saveCity() }
                Toggle("Fahrenheit", store.fahrenheit) { store.fahrenheit = it }
                Text("Forecasts come from Open-Meteo, which receives the city name, at most once an hour while the home screen is open.",
                    color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            }
            "Home Assistant" -> Section("Home Assistant") {
                var token by remember { mutableStateOf("") }
                Text("Optional. Connect your own Home Assistant and it shows below your widgets, left of home. Pick the lights, switches, scripts and sensors you want there. The address looks like http://homeassistant.local:8123 (or your Tailscale address).", color = colors.text, style = MaterialTheme.typography.bodyMedium)
                Field(store.haUrl, { store.haUrl = it.take(200) }, "Address", KeyboardOptions(imeAction = ImeAction.Done)) { focus.clearFocus() }
                StickerBox(Modifier.fillMaxWidth(), radius = 50.dp, lift = 2.dp) {
                    Entry(token, { token = it.trim() }, if (store.haToken.isBlank()) "Paste a long-lived token" else "Token saved. Paste to replace",
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Save token", selected = token.isNotBlank()) { if (token.isNotBlank()) { store.haToken = token; token = ""; focus.clearFocus() } }
                    if (store.haToken.isNotBlank()) Pill("Forget token") { store.haToken = "" }
                }
                Text("Make one in the Home Assistant app: Profile, Security, Long-lived access tokens. It stays on this phone and is only sent to your Home Assistant.",
                    color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                Field(store.haAgent, { store.haAgent = it.take(100) }, "Assistant id (optional, for example conversation.home_assistant)", KeyboardOptions(imeAction = ImeAction.Done)) { focus.clearFocus() }
                Field(store.haAssistantName, { store.haAssistantName = it.take(30) }, "Assistant's name (optional)", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { focus.clearFocus() }
                Field(store.haName, { store.haName = it.take(30) }, "Card title (optional, Home Assistant's own name if empty)", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { focus.clearFocus() }
                Toggle("Show the widgets page", store.shows(Card.Server)) { store.show(Card.Server, it) }
            }
            "Desk buddy" -> Section("Desk buddy") {
                Field(store.buddyName, { store.buddyName = it.take(20) }, "Buddy's name", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { focus.clearFocus() }
                Text("A picture for each mood. With only one, it's used for all.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                Mood.entries.forEach { BuddySlot(store, it) }
            }
            "Stickers and doodles" -> {
                Section("Stickers") {
                    Pill("Place and edit stickers", Modifier.fillMaxWidth(), selected = true, onClick = editStickers)
                    if (store.stickers.isNotEmpty()) Pill("Remove all ${store.stickers.size} stickers", Modifier.fillMaxWidth()) {
                        store.stickers.forEach { Art.delete(context, it.art) }
                        store.stickers = emptyList()
                    }
                }
                Section("Doodle board") {
                    Toggle("Draw with your finger too", store.fingerDoodle) { store.fingerDoodle = it }
                    Text("With this off, only the S Pen draws. Hold its side button to erase.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                }
            }
            "Taps and feel" -> Section("Taps and feel") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TapKinds.forEach { kind -> Pill(kind, icon = if (store.tapEffect == kind) Icons.check else null, selected = store.tapEffect == kind) { store.tapEffect = kind } }
                }
                Text("Vibration", color = colors.faint, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("off" to "Off", "light" to "Light", "full" to "Full").forEach { (key, name) ->
                        Pill(name, icon = if (store.haptics == key) Icons.check else null, selected = store.haptics == key) { store.haptics = key }
                    }
                }
                if (store.haptics != "off") {
                    Text("Strength ${store.hapticStrength}%", color = colors.text, style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.Slider(store.hapticStrength.toFloat(), { store.hapticStrength = it.toInt() },
                        onValueChangeFinished = { Haptics.play(context, Buzz.Click) }, valueRange = 10f..200f)
                    if (store.hapticStrength > 100) Text("Boosted: longer, full-power buzzes. Uses a little more battery.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                }
                Text("Light buzzes when opening, dropping and confirming. Full also ticks on presses, page turns and pulls.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                Toggle("Buzz on every home screen tap", store.tapBuzz) { store.tapBuzz = it }
                Text("Animations", color = colors.faint, style = MaterialTheme.typography.labelLarge)
                Toggle("Squishy presses", store.squish) { store.squish = it }
                Toggle("Apps pop in", store.animPopIn) { store.animPopIn = it }
                Toggle("Cards tilt when swiping pages", store.animWobble) { store.animWobble = it }
                Toggle("Clock digits roll", store.animFlip) { store.animFlip = it }
            }
            "Camera capsule" -> CapsulePage(store, capsuleOn)
            "Permissions" -> Section("Permissions") {
                Pill(if (notifications) "Notification access: on" else "Allow notifications and now playing", Modifier.fillMaxWidth()) { context.openNotificationAccess() }
                Pill(if (dimming) "Brightness slider: on" else "Allow the brightness slider", Modifier.fillMaxWidth()) { context.openWriteSettings() }
                Pill("App info", Modifier.fillMaxWidth()) { context.openAppInfo() }
            }
            "Updates" -> Section("Updates") { UpdatesSection(store, resumed) }
            "Help" -> Section("Gestures") {
                Text("Swipe up for apps. Swipe down for notifications. Swipe sideways for more cards. Hold an empty spot for settings. Hold an app in the app list to add it to a dock folder; hold a folder to rename it.",
                    color = colors.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    }
    styling?.let { card -> StyleDialog(store, card) { styling = null } }
}

@Composable
internal fun Menu(title: String, summary: String, open: () -> Unit) {
    val colors = LocalSticker.current
    StickerBox(Modifier.fillMaxWidth(), radius = 20.dp, lift = 3.dp, onClick = open) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = colors.text, style = MaterialTheme.typography.titleMedium)
                Text(summary, color = colors.faint, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            androidx.compose.material3.Icon(Icons.right, null, Modifier.size(22.dp), tint = colors.text)
        }
    }
}

/** One card's look, as rows of choices. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StyleDialog(store: Store, card: Card, close: () -> Unit) {
    val colors = LocalSticker.current
    val look = store.style(card)
    androidx.compose.ui.window.Dialog(close) {
        StickerBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(card.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.text)
                    RoundButton(Icons.close, "Close", size = 38.dp, onClick = close)
                }
                @Composable
                fun <T : Enum<T>> Choice(name: String, options: List<T>, chosen: T, pick: (T) -> Unit) {
                    Text(name, color = colors.faint, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { option -> Pill(option.name, icon = if (option == chosen) Icons.check else null, selected = option == chosen) { pick(option) } }
                    }
                }
                Choice("Edge", Edge.entries, look.edge) { store.setStyle(card, look.copy(edge = it)) }
                Choice("Outline", Line.entries, look.line) { store.setStyle(card, look.copy(line = it)) }
                Choice("Pattern", Fill.entries, look.fill) { store.setStyle(card, look.copy(fill = it)) }
                Choice("Tape", Tape.entries, look.tape) { store.setStyle(card, look.copy(tape = it)) }
                Choice("Charm", Charm.entries, look.charm) { store.setStyle(card, look.copy(charm = it)) }
            }
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalSticker.current
    StickerBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.faint)
            content()
        }
    }
}

@Composable
internal fun Field(value: String, change: (String) -> Unit, hint: String, keyboard: KeyboardOptions, done: () -> Unit) {
    StickerBox(Modifier.fillMaxWidth(), radius = 50.dp, lift = 2.dp) {
        Entry(value, change, hint, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), keyboard = keyboard, actions = KeyboardActions(onDone = { done() }))
    }
}

@Composable
internal fun Toggle(text: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = LocalSticker.current.text, style = MaterialTheme.typography.bodyLarge)
        Switch(value, change)
    }
}

@Composable
private fun UpdatesSection(store: Store, resumed: Int) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val (_, name) = remember { Updater.installed(context) }
    var status by remember { mutableStateOf("") }
    var release by remember { mutableStateOf<Updater.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    val allowed = remember(resumed) { Updater.mayInstall(context) }
    Text("Version $name (beta). New versions come from the project's GitHub releases.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
    Text("Check on its own", color = colors.text, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Updater.INTERVALS.forEach { (hours, label) -> Pill(label, selected = store.updateEvery == hours) { store.updateEvery = hours } }
    }
    if (store.updateChecked > 0) Text("Last checked " + android.text.format.DateUtils.getRelativeTimeSpanString(store.updateChecked), color = colors.faint, style = MaterialTheme.typography.bodySmall)
    if (status.isNotEmpty()) Text(status, color = colors.text, style = MaterialTheme.typography.bodyLarge)
    val found = release
    when {
        busy -> Unit
        found != null && !allowed -> {
            Text("Android needs your OK for this app to install updates.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            Pill("Allow installing updates", Modifier.fillMaxWidth(), selected = true) { Updater.allowInstalls(context) }
        }
        found != null -> {
            Pill("Install ${found.name}", Modifier.fillMaxWidth(), selected = true) {
                busy = true
                scope.launch {
                    val result = runCatching {
                        val apk = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            Updater.download(context, found) { p -> scope.launch { status = "Downloading ${(p * 100).toInt()}%" } }
                        }
                        Updater.install(context, apk)
                    }
                    status = if (result.isSuccess) "Confirm the update in Android's window" else "Download failed. Check the connection and try again."
                    busy = false
                }
            }
            Pill("What's new", Modifier.fillMaxWidth()) { context.open(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(found.page))) }
        }
        else -> Pill("Check for updates", Modifier.fillMaxWidth()) {
            busy = true
            status = "Checking..."
            scope.launch {
                val latest = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Updater.latest() } }
                store.updateChecked = System.currentTimeMillis()
                val got = latest.getOrNull()
                when {
                    latest.isFailure -> status = "Couldn't reach GitHub. Check the connection."
                    got != null && Updater.newer(got.name, name) -> { release = got; store.updateReady = got.name; status = "Version ${got.name} is ready" }
                    else -> { store.updateReady = ""; status = "You're up to date" }
                }
                busy = false
            }
        }
    }
}
