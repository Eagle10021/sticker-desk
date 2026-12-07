package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.OffsetDateTime

/** The user's own Home Assistant, reached with a long-lived token kept on the phone. */
object HomeAssistant {
    class Entity(val id: String, val state: String, val name: String, val unit: String)

    private fun call(store: Store, method: String, path: String, body: String? = null): String {
        val connection = URL(store.haUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 5000
        connection.readTimeout = 20000
        connection.setRequestProperty("Authorization", "Bearer " + store.haToken.trim())
        connection.setRequestProperty("Content-Type", "application/json")
        try {
            if (body != null) { connection.doOutput = true; connection.outputStream.use { it.write(body.toByteArray()) } }
            if (connection.responseCode == 401) error("The token was refused")
            return connection.inputStream.bufferedReader().readText()
        } finally { connection.disconnect() }
    }

    /** Blocking. All states, keyed by entity id. */
    fun states(store: Store): Map<String, Entity> {
        val array = JSONArray(call(store, "GET", "/api/states"))
        return (0 until array.length()).associate { i ->
            val o = array.getJSONObject(i); val a = o.optJSONObject("attributes") ?: JSONObject()
            val id = o.getString("entity_id")
            id to Entity(id, o.optString("state"), a.optString("friendly_name", id), a.optString("unit_of_measurement"))
        }
    }

    /** Blocking: the name given to this Home Assistant in its own settings. */
    fun name(store: Store): String = JSONObject(call(store, "GET", "/api/config")).optString("location_name")

    fun service(store: Store, domain: String, name: String, entity: String) {
        call(store, "POST", "/api/services/$domain/$name", JSONObject().put("entity_id", entity).toString())
    }

    /** Blocking: the assistant's answer, from the chosen conversation agent or the default one. */
    fun ask(store: Store, text: String): String {
        val reply = JSONObject(call(store, "POST", "/api/conversation/process",
            JSONObject().put("text", text).put("language", "en").also { if (store.haAgent.isNotBlank()) it.put("agent_id", store.haAgent.trim()) }.toString()))
        return reply.optJSONObject("response")?.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech").orEmpty()
            .ifBlank { "(no answer)" }
    }
}

private val TapDomains = setOf("script", "scene", "button", "automation")

/** Home Assistant, shown on the widgets page once a token is saved: the entities the user pinned, and a chat. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HomeAssistantCards(store: Store, visible: Boolean, editPins: () -> Unit) {
    val colors = LocalSticker.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var states by remember { mutableStateOf<Map<String, HomeAssistant.Entity>>(emptyMap()) }
    var problem by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }
    var serverName by remember { mutableStateOf("") }
    LaunchedEffect(store.haToken, store.haUrl) {
        if (store.haToken.isNotBlank()) serverName = runCatching { withContext(Dispatchers.IO) { HomeAssistant.name(store) } }.getOrDefault("")
    }
    // Asked only while this page is on screen, every 15 seconds.
    LaunchedEffect(visible, store.haToken, store.haUrl, refresh) {
        while (visible && store.haToken.isNotBlank()) {
            val result = runCatching { withContext(Dispatchers.IO) { HomeAssistant.states(store) } }
            result.onSuccess { states = it; problem = "" }.onFailure { problem = it.message ?: "Can't reach Home Assistant. Is the address right, and Tailscale or the network on?" }
            delay(15_000)
        }
    }
    fun act(domain: String, name: String, entity: String) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { HomeAssistant.service(store, domain, name, entity) } }
            .onFailure { problem = "That didn't go through" }
        delay(700); refresh++
    }
    val pins = store.pinned.filter { it in states }
    val actions = pins.filter { it.substringBefore('.') in TapDomains }
    val toggles = pins.filter { it.substringBefore('.') in setOf("light", "switch", "input_boolean", "fan", "cover", "lock", "media_player") }
    // Disk gauges (System Monitor) get bars, and sensors holding a time read as "3 h ago".
    val meters = pins.filter { "disk_usage" in it }
    fun moment(id: String) = states[id]?.state?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    val times = pins.filter { it.startsWith("sensor.") && moment(it) != null }
    val readings = pins - actions.toSet() - toggles.toSet() - meters.toSet() - times.toSet()
    fun value(id: String) = states[id]?.state?.toDoubleOrNull()
    fun shown(entity: HomeAssistant.Entity): String {
        val number = entity.state.toDoubleOrNull() ?: return "${entity.state} ${entity.unit}".trim()
        return "${number.toInt()}" + if (entity.unit == "%" ) "%" else if (entity.unit.startsWith("°")) "°" else if (entity.unit.isNotEmpty()) " ${entity.unit}" else ""
    }
    val up = states.isNotEmpty() && problem.isEmpty()
    // The server: its health at a glance.
    if (readings.isNotEmpty() || meters.isNotEmpty() || times.isNotEmpty() || pins.isEmpty()) StickerBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(Circle).background(if (up) androidx.compose.ui.graphics.Color(0xFF6CC48A) else colors.faint))
                Spacer(Modifier.width(10.dp))
                Text(store.haName.ifBlank { serverName.ifBlank { "Home Assistant" } }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.text)
                Spacer(Modifier.width(8.dp))
                Pill("Pick", icon = Icons.plus, onClick = editPins)
            }
            if (problem.isNotEmpty()) Text(problem, color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            if (pins.isEmpty() && problem.isEmpty()) Text("Pick lights, switches, scripts or sensors to keep here.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            readings.mapNotNull { id -> states[id] }.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { entity -> Stat(tidyName(entity.name, emptyList()).replace("CPU temp", "Temp"), shown(entity), Modifier.weight(1f)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            meters.forEach { id ->
                val label = if ("disk_usage_media_" in id) id.substringAfter("disk_usage_media_").replaceFirstChar { it.uppercase() } else "System"
                Meter(label, value(id))
            }
            times.forEach { id ->
                val at = moment(id) ?: return@forEach
                val hours = Duration.between(at, OffsetDateTime.now()).toHours()
                val name = states[id]?.name ?: id
                Text(if (hours < 1) "$name: within the hour" else if (hours < 48) "$name: $hours h ago" else "$name: ${hours / 24} days ago",
                    color = colors.faint, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    // Lights and switches.
    if (toggles.isNotEmpty()) StickerBox(Modifier.fillMaxWidth(), fill = colors.soft) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lights and switches", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.onSoft)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                toggles.forEach { id ->
                    val entity = states[id] ?: return@forEach
                    val on = entity.state == "on" || entity.state == "open" || entity.state == "unlocked" || entity.state == "playing"
                    // On = green fill, off = plain card: readable at a glance without a check mark.
                    Pill(entity.name.replaceFirstChar { it.uppercase() }, selected = on, fill = ON_GREEN) { act("homeassistant", "toggle", id) }
                }
            }
        }
    }
    // Routines: scripts, scenes and buttons.
    if (actions.isNotEmpty()) StickerBox(Modifier.fillMaxWidth(), fill = colors.warm) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Routines", style = MaterialTheme.typography.titleLarge, color = colors.onWarm)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEach { id ->
                    val entity = states[id] ?: return@forEach
                    val domain = id.substringBefore('.')
                    Pill(entity.name) { when (domain) { "button" -> act("button", "press", id); "automation" -> act("automation", "trigger", id); else -> act(domain, "turn_on", id) } }
                }
            }
        }
    }
    AssistantChat(store)
    Pill("Open Home Assistant", Modifier.fillMaxWidth()) {
        context.packageManager.getLaunchIntentForPackage("io.homeassistant.companion.android")?.let { context.open(it) }
    }
}

/** Every entity Home Assistant knows, searchable; a tap pins or unpins it. */
@Composable
fun EntityPicker(store: Store, close: () -> Unit) {
    val colors = LocalSticker.current
    var all by remember { mutableStateOf<List<HomeAssistant.Entity>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { HomeAssistant.states(store).values.sortedBy { it.name.lowercase() } } }
            .onSuccess { all = it }.onFailure { failed = true }
    }
    val shown = all.filter { query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true) }.take(80)
    androidx.compose.ui.window.Dialog(close) {
        StickerBox(Modifier.fillMaxWidth().heightIn(max = 560.dp), radius = 28.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pick for this page", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.text)
                    RoundButton(Icons.close, "Done", onClick = close)
                }
                StickerBox(Modifier.fillMaxWidth(), radius = 50.dp, lift = 2.dp) {
                    Entry(query, { query = it.take(60) }, "Search lights, scripts, sensors", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
                }
                if (failed) Text("Can't reach Home Assistant.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(shown, key = { it.id }) { entity ->
                        val on = entity.id in store.pinned
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) colors.accent else colors.soft.copy(alpha = 0.5f))
                            .clickable { store.pinned = if (on) store.pinned - entity.id else store.pinned + entity.id }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(entity.name, color = if (on) colors.onAccent else colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entity.id, color = if (on) colors.onAccent else colors.faint, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            if (on) Icon(Icons.check, "Pinned", Modifier.size(20.dp), tint = colors.onAccent)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A shorter, readable name: text in brackets and a word that every pinned name of the group starts with are dropped,
 * and well-known system monitor names become CPU, Memory and so on.
 */
private fun tidyName(name: String, group: List<String>): String {
    var text = name.replace(Regex("\\s*\\([^)]*\\)"), "").trim()
    val lower = text.lowercase()
    when {
        "processor" in lower && "temp" in lower -> return "CPU temp"
        "processor" in lower -> return "CPU"
        "memory" in lower -> return "Memory"
        "disk" in lower -> return "Disk"
        "battery" in lower -> return "Battery"
    }
    text = text.removePrefix("System Monitor ").trim()
    val first = group.map { it.replace(Regex("\\s*\\([^)]*\\)"), "").trim().substringBefore(' ') }.groupingBy { it }.eachCount().maxByOrNull { it.value }
    if (first != null && first.value >= 2 && text.startsWith(first.key + " ") && text.length > first.key.length + 1) text = text.removePrefix(first.key + " ")
    return text.replaceFirstChar { it.uppercase() }
}

@Composable
private fun Stat(name: String, value: String?, modifier: Modifier) {
    val colors = LocalSticker.current
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(colors.accent).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value ?: "–", fontSize = 20.sp, maxLines = 1, style = MaterialTheme.typography.titleLarge, color = colors.onAccent)
        Text(name.uppercase(), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelSmall, color = colors.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Meter(name: String, percent: Double?) {
    val colors = LocalSticker.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, color = colors.text)
        Box(Modifier.weight(1f).height(12.dp).clip(Circle).background(colors.soft)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(((percent ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)).clip(Circle).background(colors.ink.copy(alpha = 0.75f)))
        }
        Text(percent?.let { " ${it.toInt()}%" } ?: "", Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge, color = colors.faint)
    }
}

@Composable
private fun AssistantChat(store: Store) {
    val colors = LocalSticker.current
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    fun send() {
        val text = question.trim()
        if (text.isEmpty() || waiting) return
        waiting = true; answer = ""
        scope.launch {
            answer = runCatching { withContext(Dispatchers.IO) { HomeAssistant.ask(store, text) } }.getOrElse { "The assistant didn't answer." }
            waiting = false; question = ""
        }
    }
    StickerBox(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(store.haAssistantName.trim().let { if (it.isEmpty()) "Ask your assistant" else "Ask $it" }, style = MaterialTheme.typography.titleLarge, color = colors.text)
            if (answer.isNotEmpty() || waiting) StickerBox(fill = colors.soft, radius = 18.dp, lift = 2.dp) {
                Text(if (waiting) "Thinking..." else answer, Modifier.padding(12.dp), color = colors.onSoft, style = MaterialTheme.typography.bodyLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StickerBox(Modifier.weight(1f), radius = 50.dp, lift = 2.dp) {
                    Entry(question, { question = it.take(300) }, "Turn on the desk lamp...", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                        actions = KeyboardActions(onSend = { send() }))
                }
                RoundButton(Icons.right, "Send", selected = true) { send() }
            }
        }
    }
}

/** Fades the content out over `size` at the top and bottom, so scrolled cards don't end in a hard line. */
fun Modifier.fadeEdges(size: androidx.compose.ui.unit.Dp) = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val edge = size.toPx() / this.size.height
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
            0f to androidx.compose.ui.graphics.Color.Transparent, edge to androidx.compose.ui.graphics.Color.Black,
            1f - edge to androidx.compose.ui.graphics.Color.Black, 1f to androidx.compose.ui.graphics.Color.Transparent),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }

/** Fill for a switched-on light or switch on the Home Assistant page. */
private val ON_GREEN = Color(0xFF3FA34D)
