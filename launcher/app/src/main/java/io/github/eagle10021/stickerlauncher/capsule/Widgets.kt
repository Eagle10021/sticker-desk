package io.github.eagle10021.stickerlauncher.capsule

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.sin

/** The colour at another opacity. */
fun faded(colour: Int, alpha: Int) = Color.argb(alpha, Color.red(colour), Color.green(colour), Color.blue(colour))

/** A thick sliding bar with its symbol inside, dragged to set a level. */
@SuppressLint("ViewConstructor")
class LevelBar(
    context: Context, private val symbol: Drawable?, private var level: Float, private val accent: Int, private val onFill: Int,
    private val track: Int, private val change: (Float) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val radius = height * 0.36f
        paint.color = track
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        val edge = height + (width - height) * level
        paint.color = accent
        canvas.drawRoundRect(0f, 0f, edge, height.toFloat(), radius, radius, paint)
        symbol?.let {
            val size = (20 * density).toInt()
            val left = (height - size) / 2
            it.setBounds(left, (height - size) / 2, left + size, (height + size) / 2)
            it.setTint(onFill)
            it.draw(canvas)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) return true
        level = ((event.x - height / 2f) / (width - height).coerceAtLeast(1)).coerceIn(0f, 1f)
        invalidate()
        change(level)
        return true
    }
}

/**
 * The track's position as a wavy line, redrawn once a second while it plays and the card is open.
 * The position is worked out from the last report of the player, which is not asked again.
 */
@SuppressLint("ViewConstructor")
class SeekWave(
    context: Context, private val duration: Long, private val position: () -> Long, private val playing: Boolean,
    private val accent: Int, private val track: Int, private val seek: ((Long) -> Unit)?, private val moved: (Long) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val wave = Path()
    private var dragged: Float? = null
    private val tick = object : Runnable {
        override fun run() {
            moved(position())
            invalidate()
            if (playing) postDelayed(this, 1000 - position() % 1000 + 20)
        }
    }
    private val flow = object : Runnable {
        override fun run() {
            invalidate()
            postOnAnimation(this)
        }
    }
    private val animated get() = playing && dragged == null && ValueAnimator.areAnimatorsEnabled()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
        if (animated) postOnAnimation(flow)
    }
    override fun onDetachedFromWindow() { removeCallbacks(tick); removeCallbacks(flow); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val inset = 7 * density
        val middle = height / 2f
        val done = dragged ?: (position().toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
        val thumb = inset + (width - 2 * inset) * done
        paint.strokeWidth = 4 * density
        paint.color = track
        if (thumb + 8 * density < width - inset) canvas.drawLine(thumb + 8 * density, middle, width - inset, middle, paint)
        paint.color = accent
        wave.rewind()
        // The crests travel towards the thumb while the track plays.
        val shift = if (animated) (SystemClock.uptimeMillis() % 1200) / 1200f * 2 * Math.PI.toFloat() else 0f
        var x = inset
        wave.moveTo(x, middle)
        while (x < thumb - 6 * density) {
            x += density * 2
            // The wave flattens out towards its start.
            val height = 3 * density * ((x - inset) / (16 * density)).coerceIn(0f, 1f)
            wave.lineTo(x, middle + height * sin((x - inset) / (24 * density) * 2 * Math.PI - shift).toFloat())
        }
        canvas.drawPath(wave, paint)
        paint.strokeWidth = 5 * density
        canvas.drawLine(thumb, middle - 8 * density, thumb, middle + 8 * density, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val send = seek ?: return false
        parent.requestDisallowInterceptTouchEvent(true)
        val inset = 7 * density
        val at = ((event.x - inset) / (width - 2 * inset)).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { dragged = at; moved((at * duration).toLong()) }
            MotionEvent.ACTION_UP -> { send((at * duration).toLong()); dragged = at }
            MotionEvent.ACTION_CANCEL -> dragged = null
        }
        invalidate()
        return true
    }
}

/** A straight progress bar; a fraction below zero means that the amount is not known. */
@SuppressLint("ViewConstructor")
class ProgressLine(context: Context, private val fraction: Float, private val accent: Int, private val track: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        paint.color = track
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        paint.color = accent
        if (fraction >= 0) canvas.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * fraction.coerceAtMost(1f)), height.toFloat(), radius, radius, paint)
        else canvas.drawRoundRect(width * 0.35f, 0f, width * 0.65f, height.toFloat(), radius, radius, paint)
    }
}

/** A small progress circle, optionally around a symbol. */
@SuppressLint("ViewConstructor")
class Ring(context: Context, private val fraction: Float, private val symbol: Drawable?, private val accent: Int, private val track: Int) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bounds = RectF()

    override fun onDraw(canvas: Canvas) {
        val stroke = 2.4f * density
        paint.strokeWidth = stroke
        bounds.set(stroke / 2, stroke / 2, width - stroke / 2, height - stroke / 2)
        paint.color = track
        canvas.drawOval(bounds, paint)
        paint.color = accent
        canvas.drawArc(bounds, -90f, if (fraction >= 0) 360 * fraction.coerceIn(0.02f, 1f) else 100f, false, paint)
        symbol?.let {
            val size = (width * 0.55f).toInt()
            it.setBounds((width - size) / 2, (height - size) / 2, (width + size) / 2, (height + size) / 2)
            it.setTint(accent)
            it.draw(canvas)
        }
    }
}

/** Sound bars that bounce while something plays and rest as short dashes while it is paused. */
@SuppressLint("ViewConstructor")
class SoundBars(context: Context, private val accent: Int, private val playing: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; strokeCap = Paint.Cap.ROUND }
    private val speeds = floatArrayOf(1.7f, 2.3f, 1.3f, 2.0f)
    private val offsets = floatArrayOf(0f, 1.9f, 3.7f, 5.1f)
    private val frame = object : Runnable {
        override fun run() {
            invalidate()
            postOnAnimation(this)
        }
    }
    private val animated get() = playing && ValueAnimator.areAnimatorsEnabled()

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animated) postOnAnimation(frame) }
    override fun onDetachedFromWindow() { removeCallbacks(frame); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val gap = width / 4f
        paint.strokeWidth = gap * 0.55f
        val seconds = SystemClock.uptimeMillis() / 1000f
        repeat(4) { i ->
            val part = when {
                !playing -> 0.15f
                animated -> 0.2f + 0.75f * (0.5f + 0.5f * sin(seconds * speeds[i] * 2 * Math.PI.toFloat() * 0.6f + offsets[i]))
                else -> floatArrayOf(0.5f, 0.95f, 0.65f, 0.8f)[i]
            }
            val half = (height - paint.strokeWidth) * part / 2
            val x = gap * i + gap / 2
            canvas.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
        }
    }
}

/** Minutes and seconds, or hours too for long ones. */
fun clockText(millis: Long): String {
    val seconds = (millis / 1000).coerceAtLeast(0)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
}

/** A wall-clock moment expressed on the clock that a Chronometer counts with. */
fun chronometerBase(wallClock: Long) = SystemClock.elapsedRealtime() + (wallClock - System.currentTimeMillis())
