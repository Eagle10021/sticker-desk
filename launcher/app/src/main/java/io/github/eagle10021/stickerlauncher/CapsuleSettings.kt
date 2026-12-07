package io.github.eagle10021.stickerlauncher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.window.Dialog
import io.github.eagle10021.stickerlauncher.capsule.APP_DEED
import io.github.eagle10021.stickerlauncher.capsule.CapsuleService
import io.github.eagle10021.stickerlauncher.capsule.Code128
import io.github.eagle10021.stickerlauncher.capsule.Deeds
import io.github.eagle10021.stickerlauncher.capsule.Motion
import io.github.eagle10021.stickerlauncher.capsule.PassCard
import io.github.eagle10021.stickerlauncher.capsule.Press
import io.github.eagle10021.stickerlauncher.capsule.Shortcut
import java.util.UUID

private data class Installed(val label: String, val component: String, val packageName: String)

private fun installed(context: Context): List<Installed> = context.getSystemService(LauncherApps::class.java)
    .getActivityList(null, Process.myUserHandle())
    .map { Installed(it.label.toString(), it.componentName.flattenToString(), it.componentName.packageName) }
    .sortedBy { it.label.lowercase() }

/** Everything about the capsule around the camera. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun CapsulePage(store: Store, capsuleOn: Boolean) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val focus = LocalFocusManager.current
    val apps = remember { installed(context) }

    @Composable
    fun Note(text: String) = Text(text, color = colors.faint, style = MaterialTheme.typography.bodyMedium)

    @Composable
    fun Choice(options: List<Pair<String, String>>, chosen: String, pick: (String) -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (key, name) -> Pill(name, icon = if (key == chosen) Icons.check else null, selected = key == chosen) { pick(key) } }
        }

    @Composable
    fun Level(title: String, value: Int, range: IntRange, shown: String = "%+d".format(value), change: (Int) -> Unit) {
        Text("$title: $shown", color = colors.text, style = MaterialTheme.typography.bodyMedium)
        Slider(value.toFloat(), { change(Math.round(it)) }, valueRange = range.first.toFloat()..range.last.toFloat())
    }

    @Composable
    fun Entry(name: String, detail: String, action: String, act: () -> Unit) =
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, color = colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                if (detail.isNotEmpty()) Text(detail, color = colors.faint, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            Pill(action, onClick = act)
        }

    Section("Camera capsule") {
        Pill(if (capsuleOn) "On (turn off in Accessibility)" else "Turn on in Accessibility", Modifier.fillMaxWidth(), selected = !capsuleOn) { context.openAccessibility() }
        if (!capsuleOn) Note("If Android says it's restricted: App info, the three dots, Allow restricted settings.")
        else {
            Note("Try it")
            Choice(listOf("pill" to "Pill", "message" to "Message", "charging" to "Charging", "quick" to "Quick card"), "") { CapsuleService.test(it) }
        }
        if (!NotificationFeed.granted(context)) Pill("Allow notifications, music and live activities", Modifier.fillMaxWidth()) { context.openNotificationAccess() }
        if (!android.provider.Settings.System.canWrite(context)) Pill("Allow the brightness slider", Modifier.fillMaxWidth()) { context.openWriteSettings() }
    }
    Section("Look") {
        Choice(listOf("black" to "Black", "pastel" to "Pastel", "accent" to "Wallpaper colour"), store.capsuleColour) { store.capsuleColour = it }
        Note("Space beside the camera")
        Choice(listOf("snug" to "Snug", "normal" to "Normal", "roomy" to "Roomy"), store.capsuleSize) { store.capsuleSize = it }
        Toggle("Thin outline", store.capsuleOutline) { store.capsuleOutline = it }
        Level("Card corners", store.capsuleRound, 16..44, "${store.capsuleRound}") { store.capsuleRound = it }
        Note("Opening")
        Choice(Motion.entries.map { it.key to it.title }, store.capsuleMotion) { store.capsuleMotion = it }
        Level("Messages in the pill stay", store.capsuleSeconds, 2..8, "${store.capsuleSeconds} seconds") { store.capsuleSeconds = it }
    }
    Section("Line up with the camera") {
        Note("An example shows while you adjust.")
        Level("Left or right", store.capsuleShiftX, -24..24) { store.capsuleShiftX = it }
        Level("Up or down", store.capsuleNudge, -12..12) { store.capsuleNudge = it }
        Level("Camera width", store.capsuleWidth, -8..48) { store.capsuleWidth = it }
        Level("Pill height", store.capsuleHeight, -6..14) { store.capsuleHeight = it }
        Pill("Reset", Modifier.fillMaxWidth()) { store.capsuleShiftX = 0; store.capsuleNudge = 0; store.capsuleWidth = 0; store.capsuleHeight = 0 }
    }
    Section("Show when") {
        Toggle("Charging", store.capsuleCharging) { store.capsuleCharging = it }
        if (store.capsuleCharging) Toggle("Charging opens a card with the time left", store.capsuleChargingCard) { store.capsuleChargingCard = it }
        Toggle("Music", store.capsuleMusic) { store.capsuleMusic = it }
        if (store.capsuleMusic) Toggle("Stay while music plays", store.capsuleMusicStay) { store.capsuleMusicStay = it }
        Toggle("Notifications", store.capsuleNotices) { store.capsuleNotices = it }
        if (store.capsuleNotices) Toggle("Show what messages say", store.capsuleMessageText) { store.capsuleMessageText = it }
        Toggle("Headphones", store.capsuleDevices) { store.capsuleDevices = it }
        Toggle("Ringer changes", store.capsuleRinger) { store.capsuleRinger = it }
        Toggle("Flashlight", store.capsuleTorch) { store.capsuleTorch = it }
    }
    Section("Live activities") {
        Note("These stay on the capsule while they run. Two at once show as a pill and a circle. Swipe up to put one away.")
        Toggle("Downloads and progress", store.capsuleDownloads) { store.capsuleDownloads = it }
        Toggle("Timers and stopwatches", store.capsuleTimers) { store.capsuleTimers = it }
        Toggle("Calls", store.capsuleCalls) { store.capsuleCalls = it }
        Toggle("Directions", store.capsuleNavigation) { store.capsuleNavigation = it }
    }

    var choosing by remember { mutableStateOf<Press?>(null) }
    fun deed(press: Press) = when (press) {
        Press.Tap -> store.gestureTap; Press.Double -> store.gestureDouble; Press.Hold -> store.gestureHold
        Press.Left -> store.gestureLeft; Press.Right -> store.gestureRight; Press.Down -> store.gestureDown; Press.Up -> store.gestureUp
    }
    fun assign(press: Press, value: String) = when (press) {
        Press.Tap -> store.gestureTap = value; Press.Double -> store.gestureDouble = value; Press.Hold -> store.gestureHold = value
        Press.Left -> store.gestureLeft = value; Press.Right -> store.gestureRight = value; Press.Down -> store.gestureDown = value; Press.Up -> store.gestureUp = value
    }
    Section("Gestures") {
        Press.entries.forEach { press ->
            val value = deed(press)
            val name = if (value.startsWith(APP_DEED)) "Open " + (apps.firstOrNull { it.component == value.removePrefix(APP_DEED) }?.label ?: "an app")
                else Deeds.firstOrNull { it.first == value }?.second ?: "Nothing"
            Entry(press.title, name, "Change") { choosing = press }
        }
        Note("On an opened card: swipe up to close, sideways for the next card. A double tap action makes single taps wait a moment.")
    }
    choosing?.let { press ->
        Picker(press.title, Deeds.map { it.first to it.second } + apps.map { APP_DEED + it.component to "Open ${it.label}" }, { choosing = null }) {
            assign(press, it)
            choosing = null
        }
    }

    var addingApp by remember { mutableStateOf(false) }
    val shortcuts = Shortcut.read(store.capsuleShortcuts)
    fun keep(all: List<Shortcut>) { store.capsuleShortcuts = Shortcut.write(all) }
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) runCatching {
            val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            context.contentResolver.query(uri, columns, null, null, null)?.use {
                if (it.moveToFirst()) keep(Shortcut.read(store.capsuleShortcuts) + Shortcut(it.getString(0).orEmpty(), number = it.getString(1).orEmpty()))
            }
        }
    }
    Section("Quick card") {
        Note("Hold the camera to open it.")
        Toggle("Brightness, volume and flashlight bars", store.capsuleSliders) { store.capsuleSliders = it }
        Toggle("Buttons", store.capsuleButtons) { store.capsuleButtons = it }
        shortcuts.forEachIndexed { index, item ->
            Entry(item.name, if (item.number.isEmpty()) "App" else item.number, "Remove") { keep(shortcuts.filterIndexed { i, _ -> i != index }) }
        }
        if (shortcuts.size < 10) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Add an app", Modifier.weight(1f)) { addingApp = true }
            Pill("Add a contact", Modifier.weight(1f)) {
                runCatching { contact.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
            }
        }
    }
    if (addingApp) Picker("Add an app", apps.map { it.component to it.label }, { addingApp = false }) { component ->
        apps.firstOrNull { it.component == component }?.let { keep(shortcuts + Shortcut(it.label, component)) }
        addingApp = false
    }

    val passes = PassCard.read(store.capsuleCards)
    fun keepPasses(all: List<PassCard>) { store.capsuleCards = PassCard.write(all) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val picture = rememberPicker { art ->
        keepPasses(PassCard.read(store.capsuleCards) + PassCard(UUID.randomUUID().toString(), name.trim().ifEmpty { "Card" }, art = art))
        name = ""
    }
    Section("Barcode cards") {
        Note("Loyalty or library cards, one tap from the quick card. The screen brightens while one shows. Kept on this phone only.")
        passes.forEach { pass ->
            Entry(pass.name, pass.code.ifEmpty { "Picture" }, "Remove") {
                if (pass.art.isNotEmpty()) Art.delete(context, pass.art)
                keepPasses(passes.filter { it.id != pass.id })
            }
        }
        Field(name, { name = it.take(18) }, "Card name", KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { focus.clearFocus() }
        Field(code, { code = it.take(40) }, "Number under the barcode", KeyboardOptions(imeAction = ImeAction.Done)) { focus.clearFocus() }
        Pill("Save as a barcode", Modifier.fillMaxWidth(), selected = Code128.accepts(code.trim())) {
            if (Code128.accepts(code.trim())) {
                keepPasses(passes + PassCard(UUID.randomUUID().toString(), name.trim().ifEmpty { "Card" }, code.trim()))
                name = ""; code = ""; focus.clearFocus()
            }
        }
        Pill("Or use a picture of the card", Modifier.fillMaxWidth(), onClick = picture)
        Note("Typed numbers are drawn as Code 128. For QR codes and other kinds, use a screenshot or photo cropped to the code.")
    }

    var muting by remember { mutableStateOf(false) }
    val muted = store.capsuleMuted.split('\n').filter { it.isNotEmpty() }
    Section("Muted apps") {
        Note("Their notifications and activities stay off the capsule.")
        muted.forEach { app ->
            Entry(apps.firstOrNull { it.packageName == app }?.label ?: app, "", "Unmute") { store.capsuleMuted = muted.filter { it != app }.joinToString("\n") }
        }
        Pill("Mute an app", Modifier.fillMaxWidth()) { muting = true }
    }
    if (muting) Picker("Mute an app", apps.filter { it.packageName !in muted }.distinctBy { it.packageName }.map { it.packageName to it.label }, { muting = false }) {
        store.capsuleMuted = (muted + it).joinToString("\n")
        muting = false
    }
}

@Composable
private fun Picker(title: String, options: List<Pair<String, String>>, close: () -> Unit, pick: (String) -> Unit) {
    val colors = LocalSticker.current
    Dialog(close) {
        StickerBox(Modifier.fillMaxWidth(), radius = 28.dp) {
            Column(Modifier.padding(vertical = 16.dp)) {
                Text(title, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = colors.text, style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(options) { (key, name) ->
                        Text(name, Modifier.fillMaxWidth().clickable { pick(key) }.padding(horizontal = 20.dp, vertical = 12.dp),
                            color = colors.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
