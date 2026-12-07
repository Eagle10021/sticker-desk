package io.github.eagle10021.stickerlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import org.json.JSONArray
import org.json.JSONObject

/** One Android app widget placed on the left page, with the height it is shown at. */
data class WidgetSlot(val id: Int, val height: Int)

val LocalWidgetFlow = staticCompositionLocalOf<WidgetFlow?> { null }

/**
 * Hosts Android app widgets. Adding one goes through the system's own steps: permission to bind
 * it (asked once by Android if this app is not the home app), then the widget's own setup screen.
 */
class WidgetFlow(private val activity: Activity, private val store: Store) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    val host = AppWidgetHost(activity, HOST_ID)
    private var pending = -1
    private var forGlance = false

    fun start() = runCatching { host.startListening() }
    fun stop() { runCatching { host.stopListening() } }

    /** Widgets the apps offer for a home screen, by app name. */
    fun providers(): List<AppWidgetProviderInfo> {
        val pm = activity.packageManager
        return manager.installedProviders
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .sortedWith(compareBy({ it.loadLabel(pm).lowercase() }, { it.provider.className }))
    }

    /**
     * The stock At a Glance (date and weather). On a Pixel the Pixel launcher's own widget is taken when it offers one,
     * then Android System Intelligence's, then the Google app's. Null when the device has none.
     */
    fun glanceProvider(): AppWidgetProviderInfo? {
        val pm = activity.packageManager
        val found = manager.installedProviders.filter {
            val name = it.provider.className
            name.endsWith("SmartspaceWidgetProvider") || name.contains("AtAGlance", true) ||
                (it.provider.packageName.startsWith("com.google.android") && it.loadLabel(pm).contains("at a glance", true))
        }
        fun rank(info: AppWidgetProviderInfo) = when {
            info.provider.packageName.startsWith("com.google.android.apps.nexuslauncher") || info.provider.packageName.startsWith("com.google.android.apps.pixel") -> 0
            info.provider.packageName == "com.google.android.as" -> 1
            info.provider.packageName == "com.google.android.googlequicksearchbox" -> 2
            else -> 3
        }
        return found.minByOrNull { rank(it) }
    }

    fun addGlance(): Boolean {
        val info = glanceProvider() ?: return false
        forGlance = true
        add(info)
        return true
    }

    fun removeGlance() {
        if (store.glanceId >= 0) host.deleteAppWidgetId(store.glanceId)
        store.glanceId = -1
    }

    fun add(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pending = id
        if (manager.bindAppWidgetIdIfAllowed(id, info.provider)) configure(id)
        else runCatching {
            activity.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider), BIND)
        }.onFailure { cancel() }
    }

    private fun configure(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        if (info?.configure == null) return finish(id)
        runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, CONFIGURE, null) }.onFailure { finish(id) }
    }

    /** Called from the activity's result for the two steps above. Returns true if the request was ours. */
    fun result(request: Int, ok: Boolean): Boolean {
        if (request != BIND && request != CONFIGURE) return false
        val id = pending
        if (id < 0) return true
        if (!ok) cancel()
        else if (request == BIND) configure(id)
        else finish(id)
        return true
    }

    private fun cancel() {
        if (pending >= 0) host.deleteAppWidgetId(pending)
        pending = -1
        forGlance = false
    }

    private fun finish(id: Int) {
        if (forGlance) {
            forGlance = false
            pending = -1
            if (store.glanceId >= 0 && store.glanceId != id) host.deleteAppWidgetId(store.glanceId)
            store.glanceId = id
            return
        }
        val info = manager.getAppWidgetInfo(id)
        val density = activity.resources.displayMetrics.density
        val height = ((info?.minHeight ?: 0) / density).toInt().coerceIn(MIN_HEIGHT, MAX_HEIGHT)
        store.widgets = store.widgets + WidgetSlot(id, height)
        pending = -1
    }

    fun remove(slot: WidgetSlot) {
        host.deleteAppWidgetId(slot.id)
        store.widgets = store.widgets.filter { it.id != slot.id }
    }

    fun resize(slot: WidgetSlot, by: Int) {
        store.widgets = store.widgets.map { if (it.id == slot.id) it.copy(height = (it.height + by).coerceIn(MIN_HEIGHT, MAX_HEIGHT)) else it }
    }

    fun move(slot: WidgetSlot, by: Int) {
        val list = store.widgets.toMutableList()
        val from = list.indexOfFirst { it.id == slot.id }
        val to = from + by
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        store.widgets = list
    }

    companion object {
        const val HOST_ID = 1024
        const val BIND = 7001
        const val CONFIGURE = 7002
        const val MIN_HEIGHT = 80
        const val MAX_HEIGHT = 560

        fun encode(slots: List<WidgetSlot>): String = JSONArray(slots.map { JSONObject().put("id", it.id).put("h", it.height) }).toString()
        fun decode(text: String): List<WidgetSlot> = runCatching {
            val array = JSONArray(text)
            List(array.length()) { WidgetSlot(array.getJSONObject(it).getInt("id"), array.getJSONObject(it).getInt("h")) }
        }.getOrDefault(emptyList())
    }
}

/** The page left of home: Android widgets, and Home Assistant below them if it is connected. */
@Composable
fun WidgetsPage(store: Store, visible: Boolean, openSettings: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalSticker.current
    val flow = LocalWidgetFlow.current
    var editing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var pinning by remember { mutableStateOf(false) }
    val slots = store.widgets
    Column(modifier.fillMaxSize().fadeEdges(28.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Widgets", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = colors.text)
            if (flow != null) Pill("Add", icon = Icons.plus, selected = true) { picking = true }
            if (slots.isNotEmpty()) Pill(if (editing) "Done" else "Edit", selected = editing) { editing = !editing }
        }
        slots.forEach { slot -> WidgetItem(flow, slot, editing) }
        if (slots.isEmpty() && store.haToken.isBlank()) StickerBox(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your widgets go here", style = MaterialTheme.typography.titleLarge, color = colors.text)
                Text("Add any Android widget (weather, calendar, music, notes), and they sit on this page, left of home. Home Assistant can also live here, if you use it.",
                    color = colors.text, style = MaterialTheme.typography.bodyMedium)
                if (flow != null) Pill("Add a widget", selected = true) { picking = true }
            }
        }
        if (store.haToken.isNotBlank()) HomeAssistantCards(store, visible) { pinning = true }
        else Pill("Connect Home Assistant", Modifier.fillMaxWidth(), onClick = openSettings)
        Spacer(Modifier.height(20.dp))
    }
    if (picking && flow != null) WidgetPicker(flow) { picking = false }
    if (pinning) EntityPicker(store) { pinning = false }
}

@Composable
private fun WidgetItem(flow: WidgetFlow?, slot: WidgetSlot, editing: Boolean) {
    val colors = LocalSticker.current
    val info = remember(slot.id) { flow?.manager?.getAppWidgetInfo(slot.id) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (flow != null && info != null) {
            AndroidView(
                factory = { context ->
                    flow.host.createView(context, slot.id, info).also { view ->
                        view.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
                            val d = v.resources.displayMetrics.density
                            val w = ((r - l) / d).toInt(); val h = ((b - t) / d).toInt()
                            (v as? android.appwidget.AppWidgetHostView)?.updateAppWidgetSize(null, w, h, w, h)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(slot.height.dp).clip(RoundedCornerShape(24.dp)),
            )
        } else StickerBox(Modifier.fillMaxWidth()) {
            Text("This widget's app was removed", Modifier.padding(16.dp), color = colors.faint, style = MaterialTheme.typography.bodyMedium)
        }
        if (editing && flow != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Up") { flow.move(slot, -1) }
            Pill("Down") { flow.move(slot, 1) }
            Pill("Shorter") { flow.resize(slot, -40) }
            Pill("Taller") { flow.resize(slot, 40) }
            Pill("Remove", icon = Icons.close) { flow.remove(slot) }
        }
    }
}

@Composable
private fun WidgetPicker(flow: WidgetFlow, close: () -> Unit) {
    val colors = LocalSticker.current
    val context = LocalContext.current
    val providers = remember { flow.providers() }
    Dialog(close) {
        StickerBox(Modifier.fillMaxWidth().heightIn(max = 560.dp), radius = 28.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Add a widget", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.text)
                    RoundButton(Icons.close, "Close", onClick = close)
                }
                if (providers.isEmpty()) Text("No apps offer widgets.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(providers, key = { it.provider.flattenToString() }) { info ->
                        val pm = context.packageManager
                        val density = context.resources.displayMetrics.density
                        val cells = "${(info.minWidth / density / 74).toInt().coerceAtLeast(1)} x ${(info.minHeight / density / 74).toInt().coerceAtLeast(1)}"
                        val icon = remember(info) { runCatching { info.loadIcon(context, 0).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.soft.copy(alpha = 0.5f))
                            .pressBounce().clickable { close(); flow.add(info) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (icon != null) Image(icon, null, Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(info.loadLabel(pm), color = colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Text(runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrDefault("") + "  ·  $cells",
                                    color = colors.faint, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Date and weather at the top of the first page: the built-in strip, or Google's own At a Glance widget when chosen. */
@Composable
fun GlanceStrip(store: Store) {
    val flow = LocalWidgetFlow.current
    val id = store.glanceId
    val info = remember(id) { if (id >= 0) flow?.manager?.getAppWidgetInfo(id) else null }
    if (flow != null && info != null) {
        AndroidView(
            factory = { context ->
                flow.host.createView(context, id, info).also { view ->
                    view.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
                        val d = v.resources.displayMetrics.density
                        val w = ((r - l) / d).toInt(); val h = ((b - t) / d).toInt()
                        (v as? android.appwidget.AppWidgetHostView)?.updateAppWidgetSize(null, w, h, w, h)
                    }
                }
            },
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth().height(96.dp).padding(horizontal = 6.dp),
        )
    } else if (store.glanceNative) NativeGlance(store)
}

/** Like the Pixel's At a Glance: the date large, the weather under it, in a colour that reads on the wallpaper. */
@Composable
private fun NativeGlance(store: Store) {
    val context = LocalContext.current
    val now = rememberMinute()
    val forecast = remember(store.weather) { Forecast.decode(store.weather) }
    // Black or white by the average brightness of the top quarter of the wallpaper (or the palette, without access to it).
    val pale = WallpaperTone.light(context, store.glanceInk)
    val ink = if (pale) androidx.compose.ui.graphics.Color(0xFF16181D) else androidx.compose.ui.graphics.Color.White
    val shadow = androidx.compose.ui.graphics.Shadow(
        (if (pale) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black).copy(alpha = if (pale) 0.45f else 0.6f), blurRadius = 14f)
    // Left aligned and plain, as in the Pixel launcher: the date opens the calendar, the weather opens the weather app.
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(now.format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d")),
            Modifier.clip(RoundedCornerShape(12.dp)).clickable { context.openCalendar() },
            style = MaterialTheme.typography.headlineSmall.copy(color = ink, shadow = shadow))
        if (forecast != null) Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable { context.openWeather(forecast.place) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val glyph = when (forecast.code) { 0 -> Icons.sun; in 51..67, in 80..82, in 95..99 -> Icons.rain; else -> Icons.cloud }
            Icon(glyph, forecast.condition, Modifier.size(22.dp), tint = ink)
            Text("${forecast.temperature}\u00B0" + if (forecast.fahrenheit) "F" else "C", style = MaterialTheme.typography.titleMedium.copy(color = ink.copy(alpha = 0.92f), shadow = shadow))
        }
        // A warning for a coming event, as the stock one shows: a red chip under the temperature.
        if (forecast != null && forecast.alert.isNotBlank()) Row(
            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(androidx.compose.ui.graphics.Color(0xFFB3261E)).clickable { context.openWeather(forecast.place) }.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.warning, null, Modifier.size(16.dp), tint = androidx.compose.ui.graphics.Color.White)
            Text(forecast.alert, style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.White)
        }
    }
}
