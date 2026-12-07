package io.github.eagle10021.stickerlauncher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** What the buddy is feeling, from the battery and the time; each can have its own picture. */
enum class Mood(val title: String, val lines: List<String>) {
    Usual("Usual", listOf("Hi hi!", "You've got this!", "Drink some water~", "Looking cute today!", "Take a little break?", "Proud of you!")),
    Sleepy("Sleepy (10 pm to 6 am)", listOf("Sleepy...", "Bedtime soon?", "Zzz...", "Five more minutes...")),
    Charging("Charging", listOf("Nom nom, charging!", "Filling up~", "Yummy electricity!")),
    Low("Low battery (under 20%)", listOf("So tired...", "Charge me please!", "Running low!")),
}

@Composable
fun BuddyCard(store: Store) {
    val colors = LocalSticker.current
    val scope = rememberCoroutineScope()
    val battery = rememberBattery()
    val hour = rememberMinute().hour
    val mood = when {
        battery.charging -> Mood.Charging
        battery.percent < 20 -> Mood.Low
        hour >= 22 || hour < 6 -> Mood.Sleepy
        else -> Mood.Usual
    }
    val picture = rememberArt(store.buddyArt(mood).ifEmpty { store.buddyArt(Mood.Usual) })
    var line by remember(mood) { mutableStateOf(mood.lines.first()) }
    val bounce = remember { Animatable(1f) }
    val pick = rememberPicker { store.setBuddyArt(Mood.Usual, it) }
    StickerBox(Modifier.fillMaxWidth().height(170.dp), onClick = {
        line = (mood.lines - line).random()
        scope.launch { bounce.snapTo(0.82f); bounce.animateTo(1f, spring(dampingRatio = 0.3f, stiffness = 500f)) }
    }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picture != null) {
                Image(picture, store.buddyName, Modifier.size(140.dp).graphicsLayer {
                    scaleX = bounce.value; scaleY = bounce.value; transformOrigin = TransformOrigin(0.5f, 1f)
                }, contentScale = ContentScale.Fit)
            } else {
                Column(Modifier.width(140.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pick a picture for your buddy", color = colors.text, style = MaterialTheme.typography.bodyMedium)
                    Pill("Choose", selected = true, onClick = pick)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(store.buddyName.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.faint)
                Spacer(Modifier.height(6.dp))
                StickerBox(fill = colors.soft, radius = 18.dp, lift = 2.dp) {
                    Text(line, Modifier.padding(12.dp), color = colors.onSoft, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** One mood's picture in settings. */
@Composable
fun BuddySlot(store: Store, mood: Mood) {
    val context = LocalContext.current
    val chosen = store.buddyArt(mood)
    val pick = rememberPicker { name ->
        Art.delete(context, store.buddyArt(mood))
        store.setBuddyArt(mood, name)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val picture = rememberArt(chosen)
        if (picture != null) Image(picture, null, Modifier.size(40.dp), contentScale = ContentScale.Fit)
        Text(mood.title, Modifier.weight(1f), color = LocalSticker.current.text, style = MaterialTheme.typography.bodyMedium)
        Pill(if (chosen.isEmpty()) "Choose" else "Change", onClick = pick)
        if (chosen.isNotEmpty()) Pill("Clear") { Art.delete(context, chosen); store.setBuddyArt(mood, "") }
    }
}
