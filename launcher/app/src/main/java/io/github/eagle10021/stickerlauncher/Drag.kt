package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

/** An app being carried by a finger, from the app list or from the home grid, and where it can land. */
class DragState {
    var entry by mutableStateOf<String?>(null); private set
    var icon by mutableStateOf<ImageBitmap?>(null); private set
    var from by mutableStateOf<GridItem?>(null); private set
    var pos by mutableStateOf(Offset.Zero)
    var gridRect by mutableStateOf<Rect?>(null)
    var dockRect by mutableStateOf<Rect?>(null)
    val active: Boolean get() = entry != null
    var onDrop: (entry: String, from: GridItem?, at: Offset) -> Unit = { _, _, _ -> }
    var onEnd: () -> Unit = {}

    fun start(entry: String, icon: ImageBitmap?, from: GridItem?, at: Offset) {
        this.entry = entry; this.icon = icon; this.from = from; pos = at
    }

    fun drop() { entry?.let { onDrop(it, from, pos) }; finish() }
    fun cancel() = finish()
    private fun finish() { entry = null; icon = null; from = null; onEnd() }
}

val LocalDrag = staticCompositionLocalOf { DragState() }

fun Modifier.trackRect(set: (Rect) -> Unit) = this.then(Modifier.onGloballyPositioned { set(it.boundsInRoot()) })

/**
 * Hold, then move, to carry the item; hold and let go without moving to open its menu.
 * `lifted` runs once the item leaves its place.
 */
fun Modifier.dragSource(entry: String, icon: ImageBitmap?, from: GridItem? = null, menu: () -> Unit, lifted: () -> Unit = {}): Modifier = composed {
    val drag = LocalDrag.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var where by remember { mutableStateOf<LayoutCoordinates?>(null) }
    this
        .onGloballyPositioned { where = it }
        .pointerInput(entry, from) {
            var moved = 0f
            var carrying = false
            detectDragGesturesAfterLongPress(
                onDragStart = { moved = 0f; carrying = false; Haptics.play(context, Buzz.Heavy) },
                onDrag = { change, amount ->
                    change.consume()
                    moved += amount.getDistance()
                    val at = where?.takeIf { it.isAttached }?.localToRoot(change.position) ?: return@detectDragGesturesAfterLongPress
                    if (!carrying && moved > 20.dp.toPx()) { carrying = true; drag.start(entry, icon, from, at); lifted() }
                    if (carrying) drag.pos = at
                },
                onDragEnd = { if (carrying) { Haptics.play(context, Buzz.Confirm); drag.drop() } else menu() },
                onDragCancel = { if (carrying) drag.cancel() },
            )
        }
}
