package io.github.eagle10021.stickerlauncher.capsule

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.view.Choreographer
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/** A rounded shape on the screen: horizontal centre, top edge, size and corner radius. */
data class Box(val centreX: Float, val top: Float, val width: Float, val height: Float, val radius: Float)

/** How the capsule moves: stiffness and damping ratio of the spring. Off jumps straight to the end. */
enum class Motion(val key: String, val title: String, val stiffness: Float, val damping: Float) {
    Bouncy("expressive", "Bouncy", 420f, 0.70f),
    Smooth("smooth", "Smooth", 380f, 0.90f),
    Calm("calm", "Calm", 190f, 1f),
    Off("off", "Off", 0f, 1f);

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } ?: Bouncy }
}

/** Something to show in one of the capsule's two shapes. The key names it: a new key morphs, the same key updates in place. */
class Frame(val key: String, val view: View, val box: Box)

enum class Gesture { Tap, DoubleTap, Hold, Left, Right, Up, Down }

private class Spring(var value: Float = 0f) {
    var target = value
    private var velocity = 0f

    fun jump(to: Float) { value = to; target = to; velocity = 0f }

    /** Advances the spring and reports whether it has come to rest. */
    fun step(seconds: Float, stiffness: Float, damping: Float, near: Float): Boolean {
        val friction = 2f * damping * sqrt(stiffness)
        var left = seconds
        while (left > 0f) {
            val slice = minOf(left, 0.002f)
            velocity += (-stiffness * (value - target) - friction * velocity) * slice
            value += velocity * slice
            left -= slice
        }
        if (abs(value - target) > near || abs(velocity) > near * 12) return false
        jump(target)
        return true
    }
}

/**
 * One shape of the capsule. It fills the stage, draws itself where its springs say and clips its
 * content to that outline, so that content is uncovered as the shape grows.
 */
@SuppressLint("ViewConstructor")
private class Body(context: Context, private val stage: CapsuleStage) : FrameLayout(context) {
    private val cx = Spring()
    private val topEdge = Spring()
    private val w = Spring()
    private val h = Spring()
    private val r = Spring()
    private val reveal = Spring()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var key: String? = null
        private set
    private var content: View? = null
    private var contentWidth = 0f
    var target = Box(0f, 0f, 0f, 0f, 0f)
        private set
    /** Closing into its origin, after which it disappears. */
    var closing = false
        private set
    var pressedIn = false

    init {
        setWillNotDraw(false)
        clipToOutline = true
        visibility = GONE
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val width = w.value.coerceAtLeast(0f)
                val height = h.value.coerceAtLeast(0f)
                outline.setRoundRect((cx.value - width / 2).toInt(), topEdge.value.toInt(), ceil(cx.value + width / 2).toInt(),
                    ceil(topEdge.value + height).toInt(), r.value.coerceIn(0f, minOf(width, height) / 2f))
            }
        }
    }

    val showing get() = visibility == VISIBLE && !closing
    val lowest get() = if (visibility == VISIBLE) maxOf(topEdge.value + h.value, target.top + target.height) else 0f
    val current get() = Box(cx.value, topEdge.value, w.value, h.value, r.value)

    fun contains(x: Float, y: Float) = showing && abs(x - target.centreX) <= target.width / 2 + stage.dp(6) &&
        y >= target.top - stage.dp(8) && y <= target.top + target.height + stage.dp(8)

    private fun aim(box: Box) {
        target = box
        cx.target = box.centreX; topEdge.target = box.top; w.target = box.width; h.target = box.height; r.target = box.radius
    }

    private fun jump(box: Box) {
        cx.jump(box.centreX); topEdge.jump(box.top); w.jump(box.width); h.jump(box.height); r.jump(box.radius)
    }

    fun present(frame: Frame, origin: Box) {
        if (visibility != VISIBLE) {
            jump(origin)
            visibility = VISIBLE
            reveal.jump(0f)
        }
        val inPlace = frame.key == key && !closing
        closing = false
        aim(frame.box)
        val old = content
        if (old !== frame.view) {
            val params = LayoutParams(frame.box.width.toInt(), frame.box.height.toInt())
            if (old != null) {
                if (inPlace) removeView(old) else fadeOut(old)
            }
            (frame.view.parent as? android.view.ViewGroup)?.removeView(frame.view)
            frame.view.alpha = 1f
            addView(frame.view, params)
            content = frame.view
            contentWidth = frame.box.width
            if (!inPlace) reveal.jump(0f)
        }
        key = frame.key
        reveal.target = 1f
        apply()
    }

    /** Shrinks into the given shape and then vanishes. */
    fun close(into: Box) {
        if (visibility != VISIBLE) return
        closing = true
        key = null
        aim(into)
        content?.let { fadeOut(it) }
        content = null
    }

    private fun fadeOut(view: View) {
        view.isEnabled = false
        view.animate().alpha(0f).setDuration(if (stage.motion == Motion.Off) 0 else 90).withEndAction { if (view !== content) removeView(view) }.start()
    }

    fun clear() {
        removeAllViews()
        content = null
        key = null
        closing = false
        visibility = GONE
    }

    /** One frame of movement; true when nothing is left to move. */
    fun step(seconds: Float, motion: Motion): Boolean {
        if (visibility != VISIBLE) return true
        val press = if (pressedIn && !closing) 1.06f else 1f
        w.target = target.width * press
        h.target = target.height * press
        topEdge.target = target.top - (h.target - target.height) / 2f
        if (motion == Motion.Off) {
            listOf(cx, topEdge, w, h, r, reveal).forEach { it.jump(it.target) }
        }
        // Closing is quicker and does not bounce; opening widens a little ahead of dropping down.
        val stiffness = motion.stiffness * if (closing) 1.5f else 1f
        val damping = if (closing) 1f else motion.damping
        var rest = true
        // The last pixel of a closing shape is hidden by the camera and not waited for.
        val near = if (closing) 1.5f else 0.5f
        if (motion != Motion.Off) {
            rest = cx.step(seconds, stiffness, 1f, near) and rest
            rest = topEdge.step(seconds, stiffness, damping, near) and rest
            rest = w.step(seconds, stiffness * if (closing) 0.85f else 1.25f, damping, near) and rest
            rest = h.step(seconds, stiffness * if (closing) 1.2f else 0.85f, damping, near) and rest
            rest = r.step(seconds, stiffness, 1f, near) and rest
            rest = reveal.step(seconds, motion.stiffness * 0.8f, 1f, 0.004f) and rest
        }
        apply()
        if (rest && closing) clear()
        return rest
    }

    private fun apply() {
        content?.let { view ->
            // Content hangs from the top of the shape and grows out of the camera with it.
            val shown = reveal.value.coerceIn(0f, 1f)
            view.translationX = cx.value - contentWidth / 2f
            view.translationY = topEdge.value
            view.pivotX = contentWidth / 2f
            view.pivotY = 0f
            val scale = 0.82f + 0.18f * minOf(shown, (w.value / target.width.coerceAtLeast(1f)).coerceIn(0f, 1f))
            view.scaleX = scale
            view.scaleY = scale
            view.alpha = ((shown - 0.15f) / 0.85f).coerceIn(0f, 1f)
        }
        invalidateOutline()
        invalidate()
    }

    private fun shape(canvas: Canvas, inset: Float) {
        val width = w.value.coerceAtLeast(0f)
        val height = h.value.coerceAtLeast(0f)
        val radius = (r.value.coerceIn(0f, minOf(width, height) / 2f) - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(cx.value - width / 2 + inset, topEdge.value + inset, cx.value + width / 2 - inset, topEdge.value + height - inset, radius, radius, paint)
    }

    override fun onDraw(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = stage.fill
        shape(canvas, 0f)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val outline = stage.outline ?: return
        // The edge appears only once the shape has left the camera, so that the idle hole stays plain.
        val grown = ((h.value - stage.camera.holeHeight) / stage.dp(8)).coerceIn(0f, 1f)
        if (grown <= 0f) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stage.dp(1).toFloat()
        paint.color = Color.argb((Color.alpha(outline) * grown).toInt(), Color.red(outline), Color.green(outline), Color.blue(outline))
        shape(canvas, stage.dp(1) / 2f)
    }
}

/**
 * The capsule's window. At rest it is a small invisible touch area around the camera and nothing is
 * drawn. While something shows it spans the top of the screen from its very corner, so that shapes
 * can move freely in screen coordinates; touches outside the shapes pass to what lies underneath.
 */
@SuppressLint("ViewConstructor")
class CapsuleStage(context: Context, private val windows: WindowManager) : FrameLayout(context), Choreographer.FrameCallback {
    interface Listener {
        fun gesture(gesture: Gesture, bubble: Boolean)
        fun outside()
        /** A finger has touched or left the capsule. */
        fun touching(down: Boolean)
        fun back()
    }

    private val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density + 0.5f).toInt()

    var listener: Listener? = null
    lateinit var camera: Camera
    var fill = Color.BLACK
    var outline: Int? = null
    var motion = Motion.Bouncy
    /** Waits for a second tap before reporting a single one; only needed when double taps do something. */
    var doubleTaps = false
    /** Whether the main shape swells slightly while pressed, as the small pill does. */
    var pressable = false

    private val main = Body(context, this)
    private val bubble = Body(context, this)

    private var attached = false
    private var wide = false
    private var focus = false
    private var bright = false
    private var running = false
    private var last = 0L

    init {
        setWillNotDraw(false)
        addView(bubble, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(main, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentDescription = "Camera capsule"
    }

    /** Shows the given frames; a missing one closes into the camera, or the small one into the pill. */
    fun present(first: Frame?, second: Frame?, focusable: Boolean = false, fullBright: Boolean = false) {
        focus = focusable
        bright = fullBright
        val hole = camera.hole()
        if (first != null) {
            wide = true
            main.present(first, hole)
        } else main.close(hole)
        if (second != null) {
            wide = true
            // The small circle splits off from the right end of the pill.
            val from = main.target.let { Box(it.centreX + it.width / 2 - second.box.width / 2, second.box.top, second.box.width, second.box.height, second.box.radius) }
            bubble.present(second, from)
        } else bubble.close(main.target.let {
            val size = minOf(bubble.target.width, it.height)
            if (first == null) hole else Box(it.centreX + it.width / 2 - size / 2, it.top, size, size, size / 2)
        })
        window(resting = false)
        run()
    }

    private fun run() {
        if (running || !wide) return
        running = true
        last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        if (!running) return
        // The movement starts once the window has taken its wide shape.
        if (width < camera.screenWidth) {
            last = 0L
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
            return
        }
        val seconds = if (last == 0L) 1f / 120 else ((nanos - last) / 1e9f).coerceIn(0f, 0.05f)
        last = nanos
        val moving = if (ValueAnimator.areAnimatorsEnabled()) motion else Motion.Off
        val first = main.step(seconds, moving)
        val second = bubble.step(seconds, moving)
        invalidate()
        if (first && second) {
            running = false
            if (main.visibility != VISIBLE && bubble.visibility != VISIBLE) wide = false
            window(resting = true)
        } else Choreographer.getInstance().postFrameCallback(this)
    }

    /** Sizes the window for what it holds. Its top left corner stays put while wide, so nothing jumps. */
    private fun window(resting: Boolean) {
        val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            (if (focus) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val width: Int
        val height: Int
        val x: Int
        val y: Int
        if (wide) {
            val bottom = maxOf(main.lowest, bubble.lowest, camera.top + camera.height.toFloat())
            // Room for the spring to overshoot while moving.
            width = camera.screenWidth
            height = ceil(bottom + if (resting) dp(6) else dp(48)).toInt()
            x = 0
            y = 0
        } else {
            width = camera.width + dp(56)
            height = camera.height + dp(10)
            x = (camera.centreX - width / 2f).toInt()
            y = camera.top
        }
        val params = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = x
        params.y = y
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        params.softInputMode = if (focus) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        if (bright) params.screenBrightness = 1f
        params.title = "Camera capsule"
        params.setFitInsetsTypes(0)
        params.windowAnimations = 0
        if (Build.VERSION.SDK_INT >= 34) params.setCanPlayMoveAnimation(false)
        runCatching {
            if (attached) windows.updateViewLayout(this, params) else { windows.addView(this, params); attached = true }
        }
        touchArea()
    }

    private fun touchArea() {
        if (Build.VERSION.SDK_INT < 33) return
        val surface = rootSurfaceControl ?: return
        if (!wide) { surface.setTouchableRegion(null); return }
        val region = Region()
        listOf(main, bubble).filter { it.showing }.forEach {
            val box = it.target
            region.op(Rect((box.centreX - box.width / 2 - dp(6)).toInt(), (box.top - dp(8)).toInt().coerceAtLeast(0),
                ceil(box.centreX + box.width / 2 + dp(6)).toInt(), ceil(box.top + box.height + dp(6)).toInt()), Region.Op.UNION)
        }
        // While closing, only the camera itself still takes touches.
        if (region.isEmpty) camera.hole().let {
            region.set((it.centreX - it.width).toInt(), 0, (it.centreX + it.width).toInt(), (it.top + it.height + dp(6)).toInt())
        }
        surface.setTouchableRegion(region)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        touchArea()
    }

    fun detach() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        removeCallbacks(hold)
        removeCallbacks(single)
        main.clear()
        bubble.clear()
        wide = false
        if (attached) runCatching { windows.removeViewImmediate(this) }
        attached = false
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Shapes are placed in screen coordinates, which hold only once the window is wide.
        if (wide && width >= camera.screenWidth) super.dispatchDraw(canvas)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (focus && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) listener?.back()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private val slop = maxOf(ViewConfiguration.get(context).scaledTouchSlop, dp(10))
    private var downX = 0f
    private var downY = 0f
    private var onBubble = false
    private var held = false
    private var tapping = false
    private var waiting = false
    private var waitingBubble = false

    private val hold = Runnable { held = true; press(false); listener?.gesture(Gesture.Hold, onBubble) }
    private val single = Runnable { waiting = false; listener?.gesture(Gesture.Tap, waitingBubble) }

    private fun press(down: Boolean) {
        val body = if (onBubble) bubble else main
        val next = down && (pressable || onBubble)
        if (body.pressedIn == next) return
        body.pressedIn = next
        run()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) listener?.touching(true)
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) listener?.touching(false)
        return handled
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.rawX
            downY = event.rawY
            onBubble = wide && bubble.contains(event.x, event.y)
            tapping = false
            // Cleared here too: a button can take the touch, and the last hold must not carry over to it.
            held = false
        }
        // A swipe that starts on a button belongs to the capsule, not the button.
        return event.actionMasked == MotionEvent.ACTION_MOVE && hypot(event.rawX - downX, event.rawY - downY) > slop
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> listener?.outside()
            MotionEvent.ACTION_DOWN -> {
                held = false
                tapping = true
                press(true)
                postDelayed(hold, 420)
            }
            MotionEvent.ACTION_MOVE -> if (hypot(event.rawX - downX, event.rawY - downY) > slop) { removeCallbacks(hold); press(false) }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                press(false)
                val x = event.rawX - downX
                val y = event.rawY - downY
                val swipe = dp(18)
                when {
                    held -> Unit
                    abs(x) > swipe && abs(x) > abs(y) -> listener?.gesture(if (x < 0) Gesture.Left else Gesture.Right, onBubble)
                    abs(y) > swipe -> listener?.gesture(if (y < 0) Gesture.Up else Gesture.Down, onBubble)
                    !tapping || hypot(x, y) > slop -> Unit
                    !doubleTaps -> listener?.gesture(Gesture.Tap, onBubble)
                    waiting -> { waiting = false; removeCallbacks(single); listener?.gesture(Gesture.DoubleTap, onBubble) }
                    else -> { waiting = true; waitingBubble = onBubble; postDelayed(single, 260) }
                }
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); press(false) }
        }
        return true
    }
}
