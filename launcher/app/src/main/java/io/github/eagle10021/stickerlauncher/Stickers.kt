package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A picture placed on a home page: position as a share of the page, size in dp, turn in degrees. */
data class Sticker(val id: String, val page: Int, val x: Float, val y: Float, val size: Float, val angle: Float, val art: String)

@Composable
fun StickerLayer(stickers: List<Sticker>, page: Int, editing: Boolean, change: (Sticker) -> Unit, remove: (Sticker) -> Unit) {
    val colors = LocalSticker.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        stickers.filter { it.page == page }.forEach { sticker ->
            key(sticker.id) {
                val picture = rememberArt(sticker.art)
                val current by rememberUpdatedState(sticker)
                var spot = Modifier.offset { IntOffset((sticker.x * width).roundToInt(), (sticker.y * height).roundToInt()) }.size(sticker.size.dp)
                if (editing) spot = spot.pointerInput(sticker.id) {
                    detectTransformGestures { _, pan, zoom, turn ->
                        val now = current
                        change(now.copy(
                            x = (now.x + pan.x / width).coerceIn(-0.2f, 0.95f),
                            y = (now.y + pan.y / height).coerceIn(-0.1f, 0.95f),
                            size = (now.size * zoom).coerceIn(48f, 360f),
                            angle = (now.angle + turn) % 360f,
                        ))
                    }
                }
                Box(spot) {
                    var art = Modifier.fillMaxSize().graphicsLayer { rotationZ = sticker.angle }
                    if (editing) art = art.border(1.5.dp, colors.ink.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    picture?.let { Image(it, null, art, contentScale = ContentScale.Fit) }
                    if (editing) RoundButton(Icons.close, "Remove sticker", Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp), size = 30.dp) { remove(current) }
                }
            }
        }
    }
}

@Composable
fun StickerToolbar(add: () -> Unit, done: () -> Unit) {
    val colors = LocalSticker.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Add a sticker", icon = Icons.plus, selected = true, onClick = add)
            Pill("Done", icon = Icons.check, onClick = done)
        }
        StickerBox(radius = 14.dp, lift = 2.dp) {
            Text("Drag to move, pinch to resize and turn, × to remove. Swipe to another page to put stickers there.",
                Modifier.padding(10.dp), color = colors.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
