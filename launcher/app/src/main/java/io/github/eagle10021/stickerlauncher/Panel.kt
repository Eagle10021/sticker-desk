package io.github.eagle10021.stickerlauncher

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter

@Composable
fun QuickPanel(store: Store, torch: Torch, resumed: Int, close: () -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val now = rememberMinute()
    // Levels are read when the panel opens and again on returning from another screen.
    var volume by remember(resumed) { mutableStateOf(context.mediaVolume()) }
    var brightness by remember(resumed) { mutableStateOf(context.brightness()) }
    val canDim = remember(resumed) { Settings.System.canWrite(context) }
    val notices = NotificationFeed.notices
    val granted = remember(resumed) { NotificationFeed.granted(context) }
    DisposableEffect(torch) {
        torch.observe(true)
        onDispose { torch.observe(false) }
    }
    LazyColumn(Modifier.fillMaxSize().background(colors.card.copy(alpha = 0.96f)).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Spacer(Modifier.height(6.dp))
            StickerBox(Modifier.fillMaxWidth().height(150.dp)) {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors.accent, colors.accent, colors.warm))))
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    Text(now.format(DateTimeFormatter.ofPattern(if (store.clock24) "HH:mm" else "h:mm a")), fontSize = 38.sp, fontWeight = FontWeight.Black, color = colors.onAccent)
                    Text(now.format(DateTimeFormatter.ofPattern("EEE, d MMMM")), style = MaterialTheme.typography.titleMedium, color = colors.onAccent)
                }
                RoundButton(Icons.close, "Close", Modifier.align(Alignment.TopEnd).padding(12.dp), size = 40.dp, onClick = close)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(store.name, 52.dp, store.avatar)
                Spacer(Modifier.width(12.dp))
                Text(store.name.ifBlank { "Add your name" }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                RoundButton(Icons.image, "Wallpaper and colours") { context.pickWallpaper() }
                Spacer(Modifier.width(10.dp))
                RoundButton(Icons.settings, "Launcher settings", onClick = openSettings)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Toggle("Internet", Icons.wifi, false, Modifier.weight(1f)) { context.openInternet() }
                    Toggle("Bluetooth", Icons.bluetooth, false, Modifier.weight(1f)) { context.openBluetooth() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Toggle(if (torch.on) "Torch on" else "Torch", Icons.torch, torch.on, Modifier.weight(1f)) { torch.toggle() }
                    Toggle("Do Not Disturb", Icons.moon, false, Modifier.weight(1f)) { context.openDoNotDisturb() }
                }
            }
        }
        item {
            StickerBox(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Level(Icons.sound, "Media volume", volume) { volume = it; context.setMediaVolume(it) }
                    if (canDim) Level(Icons.sun, "Brightness", brightness) { brightness = it; context.setBrightness(it) }
                    else Pill("Allow the brightness slider", Modifier.padding(vertical = 6.dp), icon = Icons.sun) { context.openWriteSettings() }
                }
            }
        }
        item { Text("NOTIFICATIONS", style = MaterialTheme.typography.labelSmall, color = colors.faint) }
        if (!granted) item {
            StickerBox(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Show notifications and the playing track here", color = colors.text, style = MaterialTheme.typography.bodyLarge)
                    Text("They stay on the phone. Android asks you to allow it.", color = colors.faint, style = MaterialTheme.typography.bodyMedium)
                    Pill("Allow notification access", selected = true) { context.openNotificationAccess() }
                }
            }
        }
        else if (notices.isEmpty()) item { Text("Nothing new", color = colors.text, style = MaterialTheme.typography.bodyLarge) }
        else items(notices, key = { it.key }) { notice ->
            StickerBox(Modifier.fillMaxWidth(), radius = 18.dp, lift = 3.dp, onClick = { runCatching { notice.open?.send() } }) {
                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(notice.app.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.faint)
                        if (notice.title.isNotBlank()) Text(notice.title, color = colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (notice.text.isNotBlank()) Text(notice.text, color = colors.faint, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (notice.clearable) Icon(Icons.close, "Dismiss", Modifier.size(40.dp).clickable { NotificationFeed.dismiss(notice.key) }.padding(11.dp), tint = colors.faint)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Toggle(text: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Pill(text, modifier.height(54.dp), icon = icon, selected = on, onClick = onClick)
}

@Composable
private fun Level(icon: ImageVector, name: String, value: Float, change: (Float) -> Unit) {
    val colors = LocalSticker.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, name, Modifier.size(22.dp), tint = colors.text)
        Spacer(Modifier.width(12.dp))
        Slider(value, change, colors = SliderDefaults.colors(thumbColor = colors.ink, activeTrackColor = colors.accent, inactiveTrackColor = colors.soft))
    }
}
