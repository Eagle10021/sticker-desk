package io.github.eagle10021.stickerlauncher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

enum class Edge { Rounded, Scalloped, Wavy, Cloud }
enum class Line { Solid, Dotted, Dashed }
enum class Fill { Plain, Dots, Stripes, Grid, Hearts, Lines }
enum class Tape { None, Top, Corners }
enum class Charm { None, Heart, Star, Sparkle }

fun <T : Enum<T>> T.next(all: List<T>): T = all[(ordinal + 1) % all.size]

/** How one home card is drawn. */
data class CardStyle(
    val edge: Edge = Edge.Rounded, val line: Line = Line.Solid, val fill: Fill = Fill.Plain,
    val tape: Tape = Tape.None, val charm: Charm = Charm.None,
) {
    fun encode() = "${edge.name}|${line.name}|${fill.name}|${tape.name}|${charm.name}"
    companion object {
        fun decode(text: String): CardStyle = runCatching {
            val parts = text.split('|')
            CardStyle(Edge.valueOf(parts[0]), Line.valueOf(parts[1]), Fill.valueOf(parts[2]),
                parts.getOrNull(3)?.let(Tape::valueOf) ?: Tape.None, parts.getOrNull(4)?.let(Charm::valueOf) ?: Charm.None)
        }.getOrDefault(CardStyle())
    }
}

/** The scrapbook look each card starts with. */
fun defaultStyle(card: Card): CardStyle = when (card) {
    Card.Greeting -> CardStyle(Edge.Scalloped, Line.Solid, Fill.Dots, Tape.Top, Charm.Sparkle)
    Card.Clock -> CardStyle(Edge.Rounded, Line.Solid, Fill.Plain, Tape.Corners)
    Card.Weather -> CardStyle(Edge.Cloud, Line.Solid, Fill.Plain)
    Card.Music -> CardStyle(Edge.Rounded, Line.Dashed, Fill.Hearts, Tape.None, Charm.Heart)
    Card.Calendar -> CardStyle(Edge.Rounded, Line.Solid, Fill.Grid, Tape.Top)
    Card.Note -> CardStyle(Edge.Rounded, Line.Solid, Fill.Lines, Tape.Top)
    Card.Palette -> CardStyle(Edge.Wavy, Line.Solid, Fill.Plain, Tape.None, Charm.Star)
    Card.Buddy -> CardStyle(Edge.Scalloped, Line.Dotted, Fill.Dots, Tape.Corners)
    Card.Todo -> CardStyle(Edge.Rounded, Line.Solid, Fill.Lines, Tape.Top, Charm.Heart)
    Card.Doodle -> CardStyle(Edge.Rounded, Line.Dashed, Fill.Dots, Tape.Corners, Charm.Star)
    Card.Apps -> CardStyle()
    Card.Server -> CardStyle()
}

/** Washi tape: a striped strip with torn ends, turned by `angle` degrees around `centre`. */
fun DrawScope.tape(centre: Offset, length: Float, thickness: Float, angle: Float, color: Color, outline: Color = Color.Black) {
    rotate(angle, centre) {
        val left = centre.x - length / 2; val right = centre.x + length / 2
        val top = centre.y - thickness / 2; val bottom = centre.y + thickness / 2
        val teeth = 4; val tooth = thickness / teeth; val depth = 3.dp.toPx()
        val strip = Path().apply {
            moveTo(left, top); lineTo(right, top)
            for (i in 0 until teeth) { lineTo(right - depth, top + tooth * (i + 0.5f)); lineTo(right, top + tooth * (i + 1)) }
            lineTo(left, bottom)
            for (i in teeth - 1 downTo 0) { lineTo(left + depth, top + tooth * (i + 0.5f)); lineTo(left, top + tooth * i) }
            close()
        }
        // Deeper than the card colours, with a faint edge, so it reads as tape on the paper.
        drawPath(strip, color.copy(alpha = 0.95f))
        drawPath(strip, outline.copy(alpha = 0.35f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        clipPath(strip) {
            var x = left - thickness
            while (x < right) { drawLine(Color.White.copy(alpha = 0.45f), Offset(x, bottom), Offset(x + thickness, top), 3.dp.toPx()); x += 9.dp.toPx() }
        }
    }
}

/** Tape and a small charm, drawn over a card's edge. */
fun DrawScope.decorate(style: CardStyle, colors: StickerColors) {
    when (style.tape) {
        Tape.None -> Unit
        Tape.Top -> tape(Offset(size.width / 2, 1.dp.toPx()), 86.dp.toPx(), 24.dp.toPx(), -4f, lerp(colors.warm, colors.ink, 0.22f), colors.ink)
        Tape.Corners -> {
            tape(Offset(12.dp.toPx(), 12.dp.toPx()), 58.dp.toPx(), 20.dp.toPx(), -42f, lerp(colors.accent, colors.ink, 0.22f), colors.ink)
            tape(Offset(size.width - 12.dp.toPx(), 12.dp.toPx()), 58.dp.toPx(), 20.dp.toPx(), 42f, lerp(colors.soft, colors.ink, 0.22f), colors.ink)
        }
    }
    val path = when (style.charm) { Charm.None -> null; Charm.Heart -> HeartPath; Charm.Star -> StarPath; Charm.Sparkle -> SparklePath }
    if (path != null) rotate(12f, Offset(size.width - 8.dp.toPx(), 6.dp.toPx())) {
        icon(path, Offset(size.width - 8.dp.toPx(), 6.dp.toPx()), 30.dp.toPx(), colors.accent, colors.ink)
    }
}

/** The style of the card being drawn; a card's own pills and tiles get the plain style. */
val LocalCardStyle = compositionLocalOf { CardStyle() }
val LocalSquish = staticCompositionLocalOf { false }

@Composable
fun Styled(store: Store, card: Card, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalCardStyle provides store.style(card), content = content)
}

/** Rounded, or with scallops, waves or cloud bumps along a rounded outline. */
class FancyShape(private val edge: Edge, private val radius: Dp) : Shape {
    private var cachedSize: Size? = null
    private var cachedPath: Path? = null

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(size.minDimension / 2)
        if (edge == Edge.Rounded) return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
        if (size == cachedSize) cachedPath?.let { return Outline.Generic(it) }
        val (amplitude, period) = with(density) {
            when (edge) {
                Edge.Scalloped -> 3.dp.toPx() to 15.dp.toPx()
                Edge.Cloud -> 5.dp.toPx() to 34.dp.toPx()
                else -> 3.dp.toPx() to 24.dp.toPx()
            }
        }
        val path = fancyPath(size.width, size.height, r, amplitude, period, edge)
        cachedSize = size
        cachedPath = path
        return Outline.Generic(path)
    }

    override fun equals(other: Any?) = other is FancyShape && other.edge == edge && other.radius == radius
    override fun hashCode() = edge.hashCode() * 31 + radius.hashCode()
}

private fun fancyPath(w: Float, h: Float, r0: Float, a: Float, period: Float, edge: Edge): Path {
    val x0 = a; val y0 = a; val x1 = w - a; val y1 = h - a
    val r = r0.coerceAtMost(minOf(x1 - x0, y1 - y0) / 2).coerceAtLeast(0f)
    val sw = (x1 - x0 - 2 * r).coerceAtLeast(0f)
    val sh = (y1 - y0 - 2 * r).coerceAtLeast(0f)
    val arc = (PI / 2 * r).toFloat()
    val total = 2 * sw + 2 * sh + 4 * arc
    // A whole number of bumps, so that the outline meets itself.
    val p = total / maxOf(4, (total / period).roundToInt())
    fun corner(cx: Float, cy: Float, start: Double, s: Float): FloatArray {
        val t = start + if (r > 0) s / r else 0f
        return floatArrayOf(cx + r * cos(t).toFloat(), cy + r * sin(t).toFloat(), cos(t).toFloat(), sin(t).toFloat())
    }
    fun at(s0: Float): FloatArray {
        var s = s0
        if (s <= sw) return floatArrayOf(x0 + r + s, y0, 0f, -1f); s -= sw
        if (s <= arc) return corner(x1 - r, y0 + r, -PI / 2, s); s -= arc
        if (s <= sh) return floatArrayOf(x1, y0 + r + s, 1f, 0f); s -= sh
        if (s <= arc) return corner(x1 - r, y1 - r, 0.0, s); s -= arc
        if (s <= sw) return floatArrayOf(x1 - r - s, y1, 0f, 1f); s -= sw
        if (s <= arc) return corner(x0 + r, y1 - r, PI / 2, s); s -= arc
        if (s <= sh) return floatArrayOf(x0, y1 - r - s, -1f, 0f); s -= sh
        return corner(x0 + r, y0 + r, PI, s.coerceAtMost(arc))
    }
    val path = Path()
    var s = 0f
    while (s <= total) {
        val (px, py, nx, ny) = at(s)
        val offset = if (edge == Edge.Wavy) a * sin(2 * PI * s / p).toFloat() else a * (2 * abs(sin(PI * s / p)).toFloat() - 1)
        if (s == 0f) path.moveTo(px + nx * offset, py + ny * offset) else path.lineTo(px + nx * offset, py + ny * offset)
        s += 1.5f
    }
    path.close()
    return path
}

private fun shape(d: String) = PathParser().parsePathString(d).toPath()
val HeartPath by lazy { shape("M12,21l-1.4,-1.3C5.4,15.4 2,12.3 2,8.5 2,5.4 4.4,3 7.5,3c1.7,0 3.4,0.8 4.5,2.1C13.1,3.8 14.8,3 16.5,3 19.6,3 22,5.4 22,8.5c0,3.8 -3.4,6.9 -8.6,11.5z") }
val StarPath by lazy { shape("M12,2l3,6.6 7.2,0.8 -5.4,4.9 1.5,7.1L12,17.8 5.7,21.4 7.2,14.3 1.8,9.4 9,8.6z") }
val SparklePath by lazy { shape("M12,1C12.8,8 16,11.2 23,12 16,12.8 12.8,16 12,23 11.2,16 8,12.8 1,12 8,11.2 11.2,8 12,1z") }

/** A small shape drawn from its 24 unit design, centred on `centre`. */
fun DrawScope.icon(path: Path, centre: Offset, size: Float, color: Color, outline: Color? = null) {
    withTransform({ translate(centre.x - size / 2, centre.y - size / 2); scale(size / 24f, size / 24f, Offset.Zero) }) {
        drawPath(path, color)
        if (outline != null) drawPath(path, outline, style = Stroke(1.6f))
    }
}

/** A faint pattern inside a card. */
fun DrawScope.pattern(fill: Fill, color: Color) {
    when (fill) {
        Fill.Plain -> Unit
        Fill.Dots -> {
            val step = 14.dp.toPx(); var y = step / 2; var row = 0
            while (y < size.height) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < size.width) { drawCircle(color, 1.8.dp.toPx(), Offset(x, y)); x += step }
                y += step; row++
            }
        }
        Fill.Stripes -> {
            val step = 13.dp.toPx(); var x = -size.height
            while (x < size.width) { drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), 3.dp.toPx()); x += step }
        }
        Fill.Grid -> {
            val step = 16.dp.toPx(); var x = step
            while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
            var y = step
            while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
        }
        Fill.Lines -> {
            val step = 22.dp.toPx(); var y = step * 1.6f
            while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx()); y += step }
        }
        Fill.Hearts -> {
            val step = 30.dp.toPx(); var y = step / 2; var row = 0
            while (y < size.height + step) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < size.width + step) { icon(HeartPath, Offset(x, y), 11.dp.toPx(), color); x += step }
                y += step; row++
            }
        }
    }
}

val TapKinds = listOf("None", "Hearts", "Sparkles", "Stars", "Bubbles", "Confetti")

private class Burst(val at: Offset, val kind: String, val seed: Int) { val progress = Animatable(0f) }

/**
 * Little shapes that fly out where the home screen is touched. Touches are only watched, never
 * taken, and nothing is drawn or animated between taps.
 */
@Composable
fun TapEffects(kind: String, buzz: Boolean, enabled: Boolean, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val palette = listOf(scheme.primaryContainer, scheme.tertiaryContainer, scheme.secondaryContainer, scheme.inversePrimary)
    val ink = LocalSticker.current.ink
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val bursts = remember { mutableStateListOf<Burst>() }
    val active = enabled && (kind != "None" || buzz)
    Box(Modifier.fillMaxSize().pointerInput(active, kind, buzz) {
        if (!active) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // No effects while drawing with the pen.
            if (down.type == androidx.compose.ui.input.pointer.PointerType.Stylus) return@awaitEachGesture
            if (buzz) Haptics.play(context, Buzz.Tick)
            if (kind != "None" && bursts.size < 6) {
                val burst = Burst(down.position, kind, Random.nextInt())
                bursts.add(burst)
                scope.launch {
                    burst.progress.animateTo(1f, tween(850, easing = LinearOutSlowInEasing))
                    bursts.remove(burst)
                }
            }
        }
    }) {
        content()
        if (bursts.isNotEmpty()) Canvas(Modifier.matchParentSize()) { bursts.forEach { drawBurst(it, palette, ink) } }
    }
}

private fun DrawScope.drawBurst(burst: Burst, palette: List<Color>, ink: Color) {
    val p = burst.progress.value
    // Fully visible for most of the flight, fading at the end.
    val fade = if (p < 0.55f) 1f else 1f - (p - 0.55f) / 0.45f
    val random = Random(burst.seed)
    val count = 8
    repeat(count) { i ->
        val angle = i.toFloat() / count * 2 * PI.toFloat() + random.nextFloat() * 0.5f
        val distance = (10 + 85 * p * (0.75f + random.nextFloat() * 0.4f)).dp.toPx()
        val centre = burst.at + Offset(cos(angle) * distance, sin(angle) * distance - 20.dp.toPx() * p)
        val size = (17 + random.nextFloat() * 9).dp.toPx() * (1f - 0.25f * p)
        val kind = if (burst.kind == "Confetti") listOf("Hearts", "Sparkles", "Stars", "Bubbles")[i % 4] else burst.kind
        val color = palette[i % palette.size].copy(alpha = fade)
        val edge = ink.copy(alpha = fade)
        when (kind) {
            "Bubbles" -> { drawCircle(color.copy(alpha = 0.45f * fade), size / 2, centre); drawCircle(edge, size / 2, centre, style = Stroke(2.dp.toPx())) }
            "Hearts" -> icon(HeartPath, centre, size, color, edge)
            "Stars" -> icon(StarPath, centre, size, color, edge)
            else -> icon(SparklePath, centre, size, color, edge)
        }
    }
}
