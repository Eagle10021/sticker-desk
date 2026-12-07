package io.github.eagle10021.stickerlauncher

import android.content.Context
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.hypot

/** One pen line: points as x, y and pressure, with x and y as shares of the board. */
class PenLine(val color: Int, val width: Float, val points: FloatArray)

private val Inks = listOf(0xFF4A2A3F, 0xFFF06292, 0xFFB39DDB, 0xFF80CBC4, 0xFFFFD54F, 0xFF81D4FA).map { it.toInt() }

private object Board {
    fun file(context: Context) = File(context.filesDir, "doodle.json")
    fun load(context: Context): List<PenLine> = runCatching {
        val array = JSONArray(file(context).readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i); val p = o.getJSONArray("p")
            PenLine(o.getInt("c"), o.getDouble("w").toFloat(), FloatArray(p.length()) { p.getDouble(it).toFloat() })
        }
    }.getOrDefault(emptyList())
    fun save(context: Context, lines: List<PenLine>) {
        val array = JSONArray()
        lines.forEach { line ->
            val p = JSONArray(); line.points.forEach { p.put((it * 10000).toInt() / 10000.0) }
            array.put(JSONObject().put("c", line.color).put("w", line.width.toDouble()).put("p", p))
        }
        file(context).writeText(array.toString())
    }
}

/** Draws lines; `w` and `h` turn the stored shares back into pixels. */
private fun DrawScope.drawLines(lines: List<PenLine>, w: Float, h: Float) {
    lines.forEach { line ->
        val p = line.points
        val color = Color(line.color)
        if (p.size == 3) drawCircle(color, line.width.dp.toPx() * (0.35f + 0.9f * p[2]) / 2, Offset(p[0] * w, p[1] * h))
        var i = 3
        while (i + 2 < p.size) {
            val pressure = (p[i - 1] + p[i + 2]) / 2
            drawLine(color, Offset(p[i - 3] * w, p[i - 2] * h), Offset(p[i] * w, p[i + 1] * h),
                line.width.dp.toPx() * (0.35f + 0.9f * pressure), StrokeCap.Round)
            i += 3
        }
    }
}

/**
 * A board for the S Pen. Only the pen draws, so fingers still swipe between pages; holding the
 * pen's side button erases whole lines. Finger drawing can be switched on for phones.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DoodleCard(store: Store, modifier: Modifier) {
    val context = LocalContext.current
    val colors = LocalSticker.current
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<PenLine>().apply { addAll(Board.load(context)) } }
    var version by remember { mutableIntStateOf(0) }
    val current = remember { mutableStateListOf<Float>() }
    var ink by remember { mutableIntStateOf(Inks[0]) }
    var thickness by remember { mutableStateOf(4f) }
    var erasing by remember { mutableStateOf(false) }
    var penErasing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(clearing) { if (clearing) { delay(2500); clearing = false } }
    LaunchedEffect(message) { if (message.isNotEmpty()) { delay(2500); message = "" } }
    fun changed() {
        version++
        val copy = lines.toList()
        scope.launch(Dispatchers.IO) { Board.save(context, copy) }
    }
    StickerBox(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (message.isNotEmpty()) message else "DOODLE BOARD", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = colors.faint)
                RoundButton(Icons.left, "Undo", size = 38.dp) { if (lines.isNotEmpty()) { lines.removeAt(lines.lastIndex); changed() } }
                Pill(if (clearing) "Tap again to clear" else "Clear") {
                    if (clearing) { lines.clear(); changed(); clearing = false } else clearing = true
                }
                Pill("Make sticker", selected = true) {
                    if (lines.isEmpty()) { message = "Draw something first"; return@Pill }
                    val copy = lines.toList()
                    scope.launch {
                        val name = withContext(Dispatchers.IO) { Art.fromLines(context, copy) }
                        if (name != null) {
                            store.stickers = store.stickers + Sticker(java.util.UUID.randomUUID().toString(), 0, 0.3f, 0.3f, 160f, -6f, name)
                            message = "Added to your first page"
                        }
                    }
                }
            }
            FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Inks.forEach { c ->
                    val chosen = c == ink && !erasing
                    Box(Modifier.size(if (chosen) 34.dp else 28.dp).clip(Circle).background(Color(c))
                        .border(if (chosen) 3.dp else 2.dp, colors.ink, Circle).clickable { ink = c; erasing = false })
                }
                Pill(when (thickness) { 2.5f -> "Thin"; 4f -> "Medium"; else -> "Thick" }) { thickness = when (thickness) { 2.5f -> 4f; 4f -> 7f; else -> 2.5f } }
                Pill("Eraser", selected = erasing) { erasing = !erasing }
            }
            val paper = RoundedCornerShape(18.dp)
            Box(Modifier.weight(1f).fillMaxWidth().clip(paper).background(Color.White.copy(alpha = 0.75f)).border(2.dp, colors.ink.copy(alpha = 0.35f), paper)
                .pointerInput(store.fingerDoodle) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pen = down.type == PointerType.Stylus || down.type == PointerType.Eraser
                        if (!pen && !store.fingerDoodle) return@awaitEachGesture
                        down.consume()
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        fun buttonHeld() = (currentEvent.motionEvent?.buttonState ?: 0) and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                        fun eraseAt(at: Offset) {
                            val reach = 16.dp.toPx()
                            val hit = lines.filter { line ->
                                var i = 0; var near = false
                                while (i + 1 < line.points.size && !near) { near = hypot(line.points[i] * w - at.x, line.points[i + 1] * h - at.y) < reach; i += 3 }
                                near
                            }
                            if (hit.isNotEmpty()) { lines.removeAll(hit); changed() }
                        }
                        fun pressure(p: Float) = if (pen) p.coerceIn(0f, 1f) else 0.7f
                        var rubbing = erasing || down.type == PointerType.Eraser || buttonHeld()
                        penErasing = rubbing
                        if (rubbing) eraseAt(down.position) else { current.clear(); current.addAll(listOf(down.position.x / w, down.position.y / h, pressure(down.pressure))) }
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            if (!rubbing && buttonHeld()) { rubbing = true; penErasing = true }
                            if (rubbing) { eraseAt(change.position); continue }
                            change.historical.forEach { current.addAll(listOf(it.position.x / w, it.position.y / h, current[current.size - 1])) }
                            current.addAll(listOf(change.position.x / w, change.position.y / h, pressure(change.pressure)))
                        }
                        penErasing = false
                        if (!rubbing && current.isNotEmpty()) {
                            lines.add(PenLine(ink, thickness, current.toFloatArray()))
                            current.clear()
                            changed()
                        }
                    }
                }
                .drawWithCache {
                    // Finished lines are drawn once into a picture; only the line in progress is redrawn while drawing.
                    version.let { }
                    val picture = ImageBitmap(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
                    CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(picture), size) { drawLines(lines.toList(), size.width, size.height) }
                    onDrawBehind {
                        drawImage(picture)
                        if (current.size >= 3) drawLines(listOf(PenLine(ink, thickness, current.toFloatArray())), size.width, size.height)
                    }
                }) {
                if (lines.isEmpty() && current.isEmpty()) Text(if (store.fingerDoodle) "Draw here" else "Draw here with the S Pen. Hold its button to erase.",
                    Modifier.align(Alignment.Center).padding(20.dp), color = colors.faint, style = MaterialTheme.typography.bodyLarge)
                if (penErasing) Text("Erasing", Modifier.align(Alignment.TopEnd).padding(10.dp), color = colors.faint, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
