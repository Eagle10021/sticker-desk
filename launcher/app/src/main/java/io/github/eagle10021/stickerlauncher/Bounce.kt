@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package io.github.eagle10021.stickerlauncher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.draggable

/** Material 3 Expressive springs: quick to move, with a visible bounce at the end. */
object Bounce {
    // A tiny rest threshold lets each spring finish its last small wobble smoothly instead of
    // stopping abruptly at the default threshold.
    fun press() = spring(dampingRatio = 0.5f, stiffness = 600f, visibilityThreshold = 0.0005f)
    fun pop() = spring(dampingRatio = 0.55f, stiffness = 400f, visibilityThreshold = 0.0005f)
    fun pressDp() = spring(dampingRatio = 0.5f, stiffness = 600f, visibilityThreshold = 0.02.dp)
    fun popDp() = spring(dampingRatio = 0.55f, stiffness = 400f, visibilityThreshold = 0.02.dp)
    fun sheet() = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = androidx.compose.ui.unit.IntOffset(1, 1))
}

/**
 * Squishes whatever it is on while a finger is down and springs it back on release. Touches are
 * only watched, so the element's own clicks still work.
 */
fun Modifier.pressBounce(pressedScale: Float = 0.86f, buzz: Boolean = true): Modifier = composed {
    if (!LocalFeel.current.squish) return@composed this
    val tick = rememberBuzz()
    var down by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (down) pressedScale else 1f, Bounce.press(), label = "press")
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                down = true
                if (buzz) tick(Buzz.Tick)
                waitForUpOrCancellation(PointerEventPass.Initial)
                down = false
            }
        }
        .graphicsLayer { scaleX = scale; scaleY = scale }
}

/**
 * Pops in as a shared intro clock runs from 0 to 1: rows start one after another, each item a
 * little after the one to its left, and overshoot slightly before settling. The wave covers the
 * first 12 rows (more than a screen); every item reaches full size when the clock ends, so none
 * can be left half shown.
 */
fun Modifier.popIn(row: Int, column: Int, intro: () -> Float): Modifier = this.graphicsLayer {
    val start = minOf(row, 12) * 0.05f + minOf(column, 6) * 0.015f
    val t = ((intro() - start) / 0.3f).coerceIn(0f, 1f)
    val grow = 0.4f + 0.6f * androidx.compose.animation.core.EaseOutBack.transform(t)
    scaleX = grow; scaleY = grow
    alpha = (t * 2.5f).coerceIn(0f, 1f)
}

/** The intro clock for a group of items that pop in together. */
@Composable
fun rememberIntro(): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val on = LocalFeel.current.popIn
    val intro = remember { Animatable(if (on) 0f else 1f) }
    LaunchedEffect(Unit) { if (on) intro.animateTo(1f, androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)) }
    return intro
}

/** A shape between two Material shapes; `progress` 0 is the first, 1 the second. */
class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path: Path = morph.toPath(progress)
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}

/** The folder circle's press shape: a nine-sided cookie. */
val FolderMorph by lazy { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }

@Composable
fun rememberMorphProgress(pressed: Boolean): Float {
    val progress by animateFloatAsState(if (pressed) 1f else 0f, Bounce.press(), label = "morph")
    return progress
}

/**
 * Lets a full-screen sheet be pulled away and closed: `upward` sheets close when pushed up from
 * the end of their list, the others when pulled down from its top. Short pulls spring back.
 */
@androidx.compose.runtime.Composable
fun PullToClose(upward: Boolean, close: () -> Unit, content: @androidx.compose.runtime.Composable () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pulled = remember { Animatable(0f) }
    val far = with(androidx.compose.ui.platform.LocalDensity.current) { 110.dp.toPx() }
    val sign = if (upward) -1f else 1f
    val buzz = rememberBuzz()
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { pulled.value > far }.collect { past -> if (past != armed) { armed = past; if (past) buzz(Buzz.Tick) } }
    }
    fun release(speed: Float) {
        if (pulled.value > far || (speed * sign > 1600f && pulled.value > 0f)) close()
        else scope.launch { pulled.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 500f, visibilityThreshold = 0.5f)) }
    }
    val connection = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                val toward = available.y * sign
                if (toward < 0 && pulled.value > 0) {
                    val used = maxOf(toward, -pulled.value)
                    scope.launch { pulled.snapTo(pulled.value + used) }
                    return androidx.compose.ui.geometry.Offset(0f, used * sign)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
            override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                val toward = available.y * sign
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput || toward <= 0) return androidx.compose.ui.geometry.Offset.Zero
                scope.launch { pulled.snapTo(pulled.value + toward) }
                return available.copy(x = 0f)
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (pulled.value <= 0f) return androidx.compose.ui.unit.Velocity.Zero
                release(available.y)
                return available
            }
        }
    }
    androidx.compose.foundation.layout.Box(Modifier
        .offset { androidx.compose.ui.unit.IntOffset(0, (pulled.value * sign).toInt()) }
        .graphicsLayer { alpha = 1f - (pulled.value / (far * 3)).coerceIn(0f, 0.5f) }
        .nestedScroll(connection)
        .draggable(androidx.compose.foundation.gestures.rememberDraggableState { delta -> scope.launch { pulled.snapTo((pulled.value + delta * sign).coerceAtLeast(0f)) } },
            androidx.compose.foundation.gestures.Orientation.Vertical, onDragStopped = { release(it) })) { content() }
}
