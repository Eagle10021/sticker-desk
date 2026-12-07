package io.github.eagle10021.stickerlauncher.capsule

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Chronometer
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.eagle10021.stickerlauncher.Alert
import io.github.eagle10021.stickerlauncher.Live
import io.github.eagle10021.stickerlauncher.LiveKind
import io.github.eagle10021.stickerlauncher.NoteAction
import io.github.eagle10021.stickerlauncher.R
import io.github.eagle10021.stickerlauncher.Track
import kotlin.math.ceil

/** Black by default so that the capsule joins the camera; the look is chosen in the launcher's settings. */
class Look(val fill: Int, val accent: Int, val primary: Int, val soft: Int, val sideScale: Float, val corner: Int)

/** What one side of the small pill holds, and how wide it needs to be, in dp. */
class Side(val view: View, val width: Int, val height: Int = width)

class Button(val icon: Int, val name: String, val on: Boolean = false, val run: () -> Unit)

/** Draws the capsule's contents: the small pill, the split-off circle and the opened cards. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class CapsuleCards(private val context: Context, val camera: Camera, val look: Look) {
    private val density = context.resources.displayMetrics.density
    fun dp(value: Int) = (value * density + 0.5f).toInt()

    private val tonal = faded(look.primary, 30)
    private val track = faded(look.primary, 45)

    fun symbol(resource: Int): Drawable? = context.getDrawable(resource)?.mutate()

    private fun text(value: CharSequence, size: Float, colour: Int, bold: Boolean = true) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(colour)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    private fun image(drawable: Drawable?, tint: Int?, round: Float = 0f) = ImageView(context).apply {
        setImageDrawable(drawable)
        if (tint != null) imageTintList = ColorStateList.valueOf(tint)
        scaleType = if (round > 0) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        if (round > 0) {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.width * round)
            }
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun LinearLayout.add(view: View, width: Int = -1, height: Int = -2, weight: Float = 0f, top: Int = 0, start: Int = 0, end: Int = 0) {
        addView(view, LinearLayout.LayoutParams(if (width > 0) dp(width) else width, if (height > 0) dp(height) else height, weight).also {
            it.topMargin = dp(top); it.marginStart = dp(start); it.marginEnd = dp(end)
        })
    }

    private fun surface(colour: Int, radius: Int) = RippleDrawable(ColorStateList.valueOf(faded(look.primary, 50)),
        GradientDrawable().apply { setColor(colour); cornerRadius = dp(radius).toFloat() }, null)

    /** Presses shrink a button a little and give a short buzz. */
    @SuppressLint("ClickableViewAccessibility")
    private fun View.pressable(name: String, run: () -> Unit) {
        contentDescription = name
        setOnClickListener { run() }
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
    }

    private fun round(button: Button, iconSize: Int = 22, radius: Int = 24): View {
        val view = FrameLayout(context)
        // Buttons that are on turn from circles into rounded squares.
        view.background = surface(if (button.on) look.accent else tonal, if (button.on) 16 else radius)
        view.addView(image(symbol(button.icon), if (button.on) look.fill else look.primary), FrameLayout.LayoutParams(dp(iconSize), dp(iconSize), Gravity.CENTER))
        view.pressable(button.name, button.run)
        return view
    }

    private fun chip(label: String, filled: Boolean = false, run: () -> Unit) = text(label, 13.5f, if (filled) look.fill else look.primary).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        background = surface(if (filled) look.accent else tonal, 20)
        pressable(label, run)
    }

    // The small pill and circle.

    fun icon(drawable: Drawable?, tinted: Boolean = true) = Side(image(drawable, if (tinted) look.accent else null, if (tinted) 0f else 0.3f), 18)

    fun label(value: String): Side {
        val view = text(value, 12f, look.accent)
        view.gravity = Gravity.CENTER
        return Side(view, ceil(view.paint.measureText(value) / density).toInt() + 2, 18)
    }

    fun ring(fraction: Float, drawable: Drawable? = null) = Side(Ring(context, fraction, drawable, look.accent, track), 18)
    fun bars(playing: Boolean) = Side(SoundBars(context, look.accent, playing), 18, 14)

    fun running(since: Long, countDown: Boolean): Side {
        val view = Chronometer(context)
        view.base = chronometerBase(since)
        view.isCountDown = countDown
        view.textSize = 12f
        view.setTextColor(look.accent)
        view.typeface = Typeface.DEFAULT_BOLD
        view.includeFontPadding = false
        view.fontFeatureSettings = "tnum"
        view.gravity = Gravity.CENTER
        view.start()
        // As narrow as the digits allow, so that the pill leaves the status icons alone.
        val widest = if (kotlin.math.abs(System.currentTimeMillis() - since) >= 3_600_000) "0:00:00" else "00:00"
        return Side(view, ceil(view.paint.measureText(widest) / density).toInt() + 1, 18)
    }

    /** Two sides around the camera. A camera near a screen edge keeps both on the open side. */
    fun compact(key: String, left: Side, right: Side): Frame {
        val pad = dp(7)
        val gap = camera.width + dp(6)
        val roomLeft = (camera.centreX - gap / 2f).toInt() - dp(6)
        val roomRight = (camera.screenWidth - camera.centreX - gap / 2f).toInt() - dp(6)
        val wanted = (maxOf(dp(left.width), dp(right.width)) + pad * 2).coerceAtLeast(dp(36))
        val row = row()
        val width: Int
        val start: Float
        fun holder(side: Side, gravity: Int, size: Int) = FrameLayout(context).also {
            it.addView(side.view, FrameLayout.LayoutParams(minOf(dp(side.width), size - pad), dp(side.height), gravity or Gravity.CENTER_VERTICAL).apply {
                marginStart = pad; marginEnd = pad
            })
            row.addView(it, LinearLayout.LayoutParams(size, camera.height))
        }
        if (roomLeft >= dp(34) && roomRight >= dp(34)) {
            val size = minOf((wanted * look.sideScale).toInt(), roomLeft, roomRight)
            holder(left, Gravity.START, size)
            row.addView(View(context), LinearLayout.LayoutParams(gap, camera.height))
            holder(right, Gravity.END, size)
            width = size * 2 + gap
            start = camera.centreX - width / 2f
        } else {
            val first = dp(left.width) + pad * 2
            val second = dp(right.width) + pad * 2
            val cameraFirst = roomLeft < roomRight
            if (cameraFirst) row.addView(View(context), LinearLayout.LayoutParams(gap, camera.height))
            holder(left, Gravity.START, first)
            holder(right, Gravity.END, second)
            if (!cameraFirst) row.addView(View(context), LinearLayout.LayoutParams(gap, camera.height))
            width = gap + first + second
            start = if (cameraFirst) camera.centreX - gap / 2f else camera.centreX + gap / 2f - width
        }
        row.contentDescription = "Camera capsule"
        return Frame(key, row, Box(start + width / 2f, camera.top.toFloat(), width.toFloat(), camera.height.toFloat(), camera.height / 2f))
    }

    /** The small circle for a second activity, beside the pill. */
    fun bubble(key: String, content: Side, beside: Box): Frame {
        val size = camera.height
        val view = FrameLayout(context)
        view.addView(content.view, FrameLayout.LayoutParams(dp(18), dp(content.height), Gravity.CENTER))
        view.contentDescription = "Second activity"
        val right = beside.centreX + beside.width / 2 + dp(6)
        val left = if (right + size <= camera.screenWidth - dp(4)) right else beside.centreX - beside.width / 2 - dp(6) - size
        return Frame(key, view, Box(left + size / 2f, beside.top, size.toFloat(), size.toFloat(), size / 2f))
    }

    // Opened cards.

    private val cardWidth = minOf(camera.screenWidth - dp(16), dp(392))
    private val side = dp(18)

    /** The strip level with the camera: a few words on each side of it. */
    private fun header(left: View, right: View?): View {
        val strip = FrameLayout(context)
        val cardLeft = (camera.screenWidth - cardWidth) / 2f
        val holeLeft = (camera.centreX - camera.holeWidth / 2 - cardLeft).toInt() - dp(8)
        val holeRight = (camera.centreX + camera.holeWidth / 2 - cardLeft).toInt() + dp(8)
        fun place(view: View, from: Int, to: Int, gravity: Int) {
            if (to - from < dp(24)) return
            val box = FrameLayout(context)
            // A drawn mark brings its own size; words take what they need.
            val own = view.layoutParams
            box.addView(view, FrameLayout.LayoutParams(own?.width ?: FrameLayout.LayoutParams.WRAP_CONTENT,
                own?.height ?: FrameLayout.LayoutParams.WRAP_CONTENT, gravity or Gravity.CENTER_VERTICAL))
            strip.addView(box, FrameLayout.LayoutParams(to - from, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.LEFT).apply { leftMargin = from })
        }
        val edge = side + dp(2)
        // With the camera near one edge, both pieces share the wider side.
        if (holeLeft - edge < dp(56)) {
            place(left, maxOf(holeRight, edge), cardWidth - edge, Gravity.START)
            right?.let { place(it, maxOf(holeRight, edge), cardWidth - edge, Gravity.END) }
        } else {
            place(left, edge, holeLeft, Gravity.START)
            right?.let { place(it, holeRight, cardWidth - edge, Gravity.END) }
        }
        return strip
    }

    private fun title(icon: Drawable?, value: String, tinted: Boolean = true): View {
        val row = row()
        if (icon != null) row.add(image(icon, if (tinted) look.accent else null, if (tinted) 0f else 0.3f), 16, 16, end = 7)
        row.add(text(value, 12.5f, look.accent), -2)
        return row
    }

    private class CardColumn(val view: LinearLayout)

    private fun card(key: String, left: View, right: View?, pages: Pair<Int, Int>?, fill: CardColumn.() -> Unit): Frame {
        val card = column()
        card.addView(header(left, right), LinearLayout.LayoutParams(-1, maxOf(camera.height + dp(4), dp(32))))
        val body = column()
        body.setPadding(side, dp(8), side, dp(16))
        CardColumn(body).fill()
        if (pages != null && pages.second > 1) {
            // Dots show that a sideways swipe moves between cards.
            val dots = row().apply { gravity = Gravity.CENTER }
            repeat(pages.second) { index ->
                val dot = View(context)
                dot.background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(if (index == pages.first) look.accent else track) }
                dots.add(dot, if (index == pages.first) 16 else 6, 6, start = 3, end = 3)
            }
            body.add(dots, top = 12)
        }
        card.add(body)
        card.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val height = card.measuredHeight
        val corner = minOf(dp(look.corner), height / 2).toFloat()
        return Frame(key, card, Box(camera.screenWidth / 2f, camera.top.toFloat(), cardWidth.toFloat(), height.toFloat(), corner))
    }

    private fun CardColumn.actions(buttons: List<View>) {
        if (buttons.isEmpty()) return
        val row = row()
        buttons.forEachIndexed { index, button -> row.add(button, 0, 40, weight = 1f, start = if (index > 0) 8 else 0) }
        view.add(row, top = 12)
    }

    class Quick(
        val time: String, val battery: String, val date: String,
        val sliders: List<Slider>, val buttons: List<Button>,
        val shortcuts: List<Pair<Drawable?, Button>>, val passes: List<Button>,
    )
    class Slider(val icon: Int, val name: String, val level: Float, val change: (Float) -> Unit)

    fun quick(data: Quick, pages: Pair<Int, Int>) = card("quick", title(null, data.time), title(null, data.battery), pages) {
        view.add(text(data.date, 13f, look.soft, bold = false))
        data.sliders.forEach { slider ->
            val bar = LevelBar(context, symbol(slider.icon), slider.level, look.accent, look.fill, tonal, slider.change)
            bar.contentDescription = slider.name
            view.add(bar, height = 40, top = 10)
        }
        if (data.buttons.isNotEmpty()) {
            val row = row()
            data.buttons.forEachIndexed { index, button -> row.add(round(button), 0, 48, weight = 1f, start = if (index > 0) 8 else 0) }
            view.add(row, top = 12)
        }
        data.shortcuts.chunked(5).forEach { line ->
            val row = row().apply { gravity = Gravity.TOP }
            line.forEach { (picture, button) ->
                val item = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
                if (picture != null) item.add(image(picture, null, 0.5f), 44, 44)
                else item.add(text(button.name.take(1).uppercase(), 18f, look.fill).apply {
                    gravity = Gravity.CENTER
                    background = surface(look.accent, 22)
                }, 44, 44)
                item.add(text(button.name, 11f, look.soft, bold = false).apply { gravity = Gravity.CENTER }, top = 5)
                item.pressable(button.name, button.run)
                row.add(item, 0, weight = 1f)
            }
            // Short lines keep the same spacing as full ones.
            repeat(5 - line.size) { row.add(View(context), 0, 1, weight = 1f) }
            view.add(row, top = 14)
        }
        data.passes.chunked(3).forEach { line -> actions(line.map { chip(it.name, run = it.run) }) }
    }

    fun player(
        track: Track, app: String, appIcon: Drawable?, art: Drawable?, pages: Pair<Int, Int>,
        previous: () -> Unit, toggle: () -> Unit, next: () -> Unit, seek: (Long) -> Unit, open: () -> Unit,
    ) = card("player", title(appIcon, app, tinted = false), SoundBars(context, look.accent, track.playing).also {
        it.layoutParams = FrameLayout.LayoutParams(dp(18), dp(14))
    }, pages) {
        val top = row()
        if (art != null) top.add(image(art, null, 0.26f).also { it.pressable("Open $app", open) }, 64, 64)
        else top.add(image(symbol(R.drawable.ic_music), look.accent), 44, 44)
        val names = column()
        names.add(text(track.title, 16f, look.primary))
        names.add(text(track.artist, 13.5f, look.soft, bold = false), top = 6)
        top.add(names, 0, weight = 1f, start = 14)
        view.add(top)
        if (track.duration > 0) {
            val line = row()
            val passed = text(clockText(track.positionNow()), 11.5f, look.soft, bold = false).apply { fontFeatureSettings = "tnum" }
            val wave = SeekWave(context, track.duration, track::positionNow, track.playing, look.accent, this@CapsuleCards.track,
                if (track.seekable) seek else null) { passed.text = clockText(it) }
            wave.contentDescription = "Track position"
            line.add(passed, -2)
            line.add(wave, 0, 32, weight = 1f, start = 6, end = 6)
            line.add(text(clockText(track.duration), 11.5f, look.soft, bold = false).apply { fontFeatureSettings = "tnum" }, -2)
            view.add(line, top = 8)
        }
        val controls = row().apply { gravity = Gravity.CENTER }
        controls.add(round(Button(R.drawable.ic_previous, "Previous", run = previous)), 56, 52)
        // The middle button is a wide shape that squares off while playing.
        val play = FrameLayout(context)
        play.background = surface(look.accent, if (track.playing) 18 else 28)
        play.addView(image(symbol(if (track.playing) R.drawable.ic_pause else R.drawable.ic_play), look.fill), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        play.pressable("Play or pause", toggle)
        controls.add(play, 96, 56, start = 12, end = 12)
        controls.add(round(Button(R.drawable.ic_next, "Next", run = next)), 56, 52)
        view.add(controls, top = 8)
    }

    fun message(
        alert: Alert, appIcon: Drawable?, picture: Drawable?, showText: Boolean,
        act: (NoteAction) -> Unit, reply: ((NoteAction) -> Unit), dismiss: () -> Unit, close: () -> Unit,
    ) = card("message:${alert.key}", title(appIcon, alert.app, tinted = false), title(null, "now"), null) {
        val top = row().apply { gravity = Gravity.TOP }
        top.add(image(picture ?: appIcon, null, 0.5f), 44, 44)
        val words = column()
        if (showText) {
            if (alert.title.isNotBlank()) words.add(text(alert.title, 15f, look.primary))
            if (alert.text.isNotBlank()) words.add(text(alert.text, 13.5f, look.soft, bold = false).apply { maxLines = 3 }, top = 5)
        } else words.add(text("New notification", 15f, look.primary), top = 13)
        top.add(words, 0, weight = 1f, start = 14)
        view.add(top)
        val replying = alert.actions.firstOrNull { it.inputs.isNotEmpty() }
        val buttons = mutableListOf<View>()
        if (replying != null) buttons += chip("Reply", filled = true) { reply(replying) }
        alert.actions.filter { it.inputs.isEmpty() }.take(if (replying != null) 1 else 2).forEach { action -> buttons += chip(action.title) { act(action) } }
        buttons += if (alert.clearable) chip("Dismiss", run = dismiss) else chip("Close", run = close)
        actions(buttons)
    }

    /** A line to type a reply into, with the message above it. */
    fun reply(alert: Alert, appIcon: Drawable?, draft: String, changed: (String) -> Unit, send: (String) -> Unit, close: () -> Unit) =
        card("reply:${alert.key}", title(appIcon, alert.app, tinted = false), null, null) {
            if (alert.title.isNotBlank()) view.add(text(alert.title, 14f, look.primary))
            if (alert.text.isNotBlank()) view.add(text(alert.text, 13f, look.soft, bold = false).apply { maxLines = 2 }, top = 4)
            val line = row()
            val entry = EditText(context)
            entry.setText(draft)
            entry.setSelection(draft.length)
            entry.hint = "Reply"
            entry.textSize = 15f
            entry.setTextColor(look.primary)
            entry.setHintTextColor(look.soft)
            entry.background = GradientDrawable().apply { setColor(tonal); cornerRadius = dp(24).toFloat() }
            entry.setPadding(dp(16), 0, dp(16), 0)
            entry.maxLines = 1
            entry.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            entry.imeOptions = EditorInfo.IME_ACTION_SEND
            fun submit() { entry.text.toString().trim().takeIf { it.isNotEmpty() }?.let(send) }
            entry.setOnEditorActionListener { _, _, _ -> submit(); true }
            entry.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = changed(s.toString())
            })
            // The keyboard can only be asked for once the window has taken the focus.
            entry.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    entry.postDelayed({
                        entry.requestFocus()
                        context.getSystemService(InputMethodManager::class.java).showSoftInput(entry, InputMethodManager.SHOW_IMPLICIT)
                    }, 250)
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
            line.add(entry, 0, 48, weight = 1f)
            line.add(round(Button(R.drawable.ic_send, "Send", true) { submit() }), 48, 48, start = 8)
            line.add(round(Button(R.drawable.ic_close, "Cancel", run = close)), 48, 48, start = 8)
            view.add(line, top = 12)
        }

    fun live(item: Live, symbol: Drawable?, picture: Drawable?, pages: Pair<Int, Int>, act: (NoteAction) -> Unit, reply: (NoteAction) -> Unit): Frame {
        val trailing: View? = when {
            item.since > 0 -> running(item.since, item.countDown).view
            item.progress >= 0 -> title(null, "${(item.progress * 100).toInt()}%")
            else -> null
        }
        return card("live:${item.key}", title(symbol, item.app), trailing, pages) {
            val top = row()
            if (picture != null) top.add(image(picture, null, 0.3f), 48, 48, end = 14)
            val words = column()
            words.add(text(item.title.ifBlank { item.app }, 17f, look.primary).apply { maxLines = 2 })
            if (item.text.isNotBlank()) words.add(text(item.text, 13.5f, look.soft, bold = false).apply { maxLines = 3 }, top = 5)
            top.add(words, 0, weight = 1f)
            view.add(top)
            if (item.progress >= 0 || item.kind == LiveKind.Progress)
                view.add(ProgressLine(context, item.progress, look.accent, this@CapsuleCards.track), height = 10, top = 12)
            actions(item.actions.take(3).map { action ->
                chip(action.title) { if (action.inputs.isNotEmpty()) reply(action) else act(action) }
            })
        }
    }

    fun charging(percent: Int, millisLeft: Long, charging: Boolean, pages: Pair<Int, Int>?) =
        card("charging", title(symbol(R.drawable.ic_bolt), if (charging) "Charging" else "Battery"), title(null, "$percent%"), pages) {
            view.add(ProgressLine(context, percent / 100f, look.accent, this@CapsuleCards.track), height = 22, top = 4)
            val minutes = millisLeft / 60_000
            val words = when {
                percent >= 100 -> "Full"
                !charging -> "Not charging"
                minutes <= 0 -> "Working out the time to full"
                minutes < 60 -> "Full in $minutes min"
                else -> "Full in ${minutes / 60} h ${minutes % 60} min"
            }
            view.add(text(words, 13.5f, look.soft, bold = false), top = 10)
        }

    /** The flashlight's strength as a bar: drag along it to brighten or dim. */
    fun torch(level: Float, pages: Pair<Int, Int>, change: (Float) -> Unit, off: () -> Unit) =
        card("torch", title(symbol(R.drawable.ic_torch), "Flashlight"), null, pages) {
            val line = row()
            val bar = LevelBar(context, symbol(R.drawable.ic_torch), level, look.accent, look.fill, tonal, change)
            bar.contentDescription = "Flashlight brightness"
            line.add(bar, 0, 48, weight = 1f)
            line.add(chip("Off", run = off), 72, 48, start = 10)
            view.add(line)
        }

    /** A barcode on white, as scanners expect, whatever the capsule's own colour. */
    fun pass(card: PassCard, picture: Bitmap?, close: () -> Unit) = card("pass:${card.id}", title(symbol(R.drawable.ic_card), card.name), null, null) {
        val panel = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        panel.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(18).toFloat() }
        panel.setPadding(dp(8), dp(14), dp(8), dp(12))
        if (picture != null) {
            val view = ImageView(context)
            view.setImageBitmap(picture)
            view.scaleType = ImageView.ScaleType.FIT_CENTER
            view.drawable?.let { (it as? android.graphics.drawable.BitmapDrawable)?.paint?.flags = Paint.DITHER_FLAG }
            panel.add(view, height = if (card.code.isNotEmpty()) 110 else 260)
        } else panel.add(text("This card's picture is missing", 13f, Color.BLACK))
        if (card.code.isNotEmpty()) panel.add(text(card.code, 15f, Color.BLACK).apply { gravity = Gravity.CENTER; letterSpacing = 0.12f }, top = 8)
        view.add(panel)
        actions(listOf(chip("Done", run = close)))
    }
}
