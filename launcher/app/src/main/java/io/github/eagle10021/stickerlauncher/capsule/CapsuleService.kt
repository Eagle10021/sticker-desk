package io.github.eagle10021.stickerlauncher.capsule

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import io.github.eagle10021.stickerlauncher.Alert
import io.github.eagle10021.stickerlauncher.Buzz
import io.github.eagle10021.stickerlauncher.Haptics
import io.github.eagle10021.stickerlauncher.Live
import io.github.eagle10021.stickerlauncher.LiveKind
import io.github.eagle10021.stickerlauncher.NoteAction
import io.github.eagle10021.stickerlauncher.NotificationFeed
import io.github.eagle10021.stickerlauncher.Pastel
import io.github.eagle10021.stickerlauncher.R
import io.github.eagle10021.stickerlauncher.Track
import io.github.eagle10021.stickerlauncher.brightness
import io.github.eagle10021.stickerlauncher.mediaVolume
import io.github.eagle10021.stickerlauncher.openWriteSettings
import io.github.eagle10021.stickerlauncher.setBrightness
import io.github.eagle10021.stickerlauncher.setMediaVolume
import java.io.File
import java.util.Date
import kotlin.math.pow

/**
 * Runs the capsule around the camera. Everything is driven by system callbacks: there is no
 * polling, no wake lock and no sensor. Frames are drawn only while the capsule moves, apart from a
 * running time or track position that is on screen. Delayed messages only put things away again.
 */
class CapsuleService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener, CapsuleStage.Listener {
    /** A short-lived appearance. The newest replaces the one showing. */
    private sealed interface Peek {
        data class Status(val icon: Int, val label: String) : Peek
        data class Message(val alert: Alert) : Peek
        data object Playing : Peek
        data object Charging : Peek
    }

    /** An opened card. */
    private sealed interface Open {
        data object Quick : Open
        data object Player : Open
        data object Torch : Open
        data object Charging : Open
        data class Activity(val key: String) : Open
        data class Pass(val id: String) : Open
        data class Reply(val alert: Alert, val action: NoteAction) : Open
    }

    /** Something that stays on the capsule for as long as it goes on. */
    private sealed interface Item {
        val id: String
        data class Running(val live: Live) : Item { override val id get() = live.key }
        data class Music(val track: Track) : Item { override val id get() = "music|${track.packageName}|${track.title}" }
    }

    /** What to draw: a signature that says whether anything changed, and how to build it. */
    private class Plan(val signature: List<Any?>, val build: () -> Frame)

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private var stage: CapsuleStage? = null
    private var peek: Peek? = null
    private var opened: Open? = null
    private var draft = ""
    private var torchOn = false
    private var started = 0L
    private var torchLevel = 1f
    private var torchCamera: String? = null
    /** The track last announced, so that each is announced once. */
    private var announced: String? = null
    private var ringer: Int? = null
    private var knownDevices = false
    private var screenOn = true
    private var touched = false
    private var redraw = false
    /** What is on screen, so that an unchanged state is not drawn again. */
    private var drawn: List<Any?>? = null
    /** Activities put away with a swipe, until they end. */
    private val tucked = mutableSetOf<String>()
    /** The activity brought to the front with a sideways swipe. */
    private var front: String? = null
    /** Progress last seen for each activity, to tell a finished one from a cancelled one. */
    private var progress = emptyMap<String, Float>()

    private val endPeek = Runnable { peek = null; render() }
    private val closeCard = Runnable { close() }

    private fun wants(key: String) = prefs.getBoolean(key, true)
    private fun locked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun muted(name: String) = name in prefs.getString("capsuleMuted", "")!!.split('\n')

    private val broadcasts = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> if (wants("capsuleCharging")) {
                    if (prefs.getBoolean("capsuleChargingCard", false)) show(Peek.Charging, 3500) else show(Peek.Status(R.drawable.ic_bolt, "${battery()}%"))
                }
                Intent.ACTION_BATTERY_LOW -> if (wants("capsuleCharging")) show(Peek.Status(R.drawable.ic_bolt, "Low ${battery()}%"), 5000)
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL)
                    // The first delivery reports the current mode and is not a change.
                    val changed = ringer != null && ringer != mode
                    ringer = mode
                    if (changed && wants("capsuleRinger")) show(Peek.Status(R.drawable.ic_bell,
                        when (mode) { AudioManager.RINGER_MODE_SILENT -> "Silent"; AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"; else -> "Ring" }))
                }
                // Nothing is kept on screen while the display is off, so none of it reaches the always-on display.
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacksAndMessages(null)
                    peek = null
                    opened = null
                    touched = false
                    render()
                }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; render() }
                Intent.ACTION_USER_PRESENT -> render()
            }
        }
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            // The first call lists what is already connected.
            if (!knownDevices) { knownDevices = true; return }
            val headset = added.firstOrNull {
                it.isSink && it.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
            } ?: return
            if (wants("capsuleDevices")) show(Peek.Status(R.drawable.ic_headphones,
                if (headset.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || headset.type == AudioDeviceInfo.TYPE_WIRED_HEADSET) "Wired" else headset.productName.toString()))
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (enabled || torchCamera == null) torchCamera = id
            if (id != torchCamera || torchOn == enabled) return
            torchOn = enabled
            if (enabled) torchLevel = runCatching {
                getSystemService(CameraManager::class.java).getTorchStrengthLevel(id).toFloat() / torchMax(id)
            }.getOrDefault(1f)
            if (!enabled && opened == Open.Torch) opened = null
            if (wants("capsuleTorch") && SystemClock.elapsedRealtime() - started > 1500) show(Peek.Status(R.drawable.ic_torch, if (enabled) "On" else "Off"), 2500) else render()
        }

        override fun onTorchStrengthLevelChanged(id: String, newStrengthLevel: Int) {
            if (id == torchCamera) torchLevel = newStrengthLevel.toFloat() / torchMax(id).coerceAtLeast(1)
        }
    }

    override fun onServiceConnected() {
        running = this
        started = SystemClock.elapsedRealtime()
        prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(this)
        val filter = IntentFilter().apply {
            listOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_BATTERY_LOW, AudioManager.RINGER_MODE_CHANGED_ACTION,
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT).forEach(::addAction)
        }
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        registerReceiver(broadcasts, filter, RECEIVER_NOT_EXPORTED)
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(devices, handler)
        getSystemService(CameraManager::class.java).registerTorchCallback(torch, handler)
        NotificationFeed.onAlert = { alert ->
            // Nothing from a notification is drawn over the lock screen.
            if (wants("capsuleNotices") && !muted(alert.packageName) && !locked()) show(Peek.Message(alert), 5000)
        }
        NotificationFeed.onTrack = { trackChanged() }
        NotificationFeed.onLive = { liveChanged() }
        progress = NotificationFeed.live.associate { it.key to it.progress }
        render()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        if (running != this) return
        running = null
        handler.removeCallbacksAndMessages(null)
        NotificationFeed.onAlert = null
        NotificationFeed.onTrack = null
        NotificationFeed.onLive = null
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        runCatching { unregisterReceiver(broadcasts) }
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(devices)
        getSystemService(CameraManager::class.java).unregisterTorchCallback(torch)
        remove()
    }

    // No accessibility events are requested.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Colours, rotation and display size may all have changed. In landscape, where videos and games play, it hides.
        remove()
        render()
    }

    override fun onSharedPreferenceChanged(shared: SharedPreferences?, key: String?) {
        if (key?.startsWith("capsule") != true) return
        drawn = null
        // A change of shape is shown at once, so that it can be lined up with the camera.
        if (key in listOf("capsuleShiftX", "capsuleNudge", "capsuleWidth", "capsuleHeight", "capsuleSize", "capsuleColour", "capsuleOutline", "capsuleMotion"))
            show(Peek.Status(R.drawable.ic_bolt, "${battery()}%"), 3000)
        else render()
    }

    private fun battery() = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    private fun trackChanged() {
        val track = NotificationFeed.track?.takeIf { it.playing }
        val name = track?.let { "${it.packageName}|${it.title}|${it.artist}" }
        val fresh = name != null && name != announced
        announced = name
        if (opened == Open.Player && NotificationFeed.track == null) opened = null
        if (fresh && wants("capsuleMusic") && !prefs.getBoolean("capsuleMusicStay", false)) show(Peek.Playing, 3500) else render()
    }

    private fun liveChanged() {
        val now = NotificationFeed.live
        val keys = now.map { it.key }.toSet()
        val finished = progress.any { (key, done) -> key !in keys && done >= 0.9f }
        progress = now.associate { it.key to it.progress }
        tucked.retainAll { it in keys || it.startsWith("music|") }
        (opened as? Open.Activity)?.let { if (it.key !in keys) opened = null }
        if (finished && wants("capsuleDownloads")) show(Peek.Status(R.drawable.ic_check, "Done")) else render()
    }

    private fun show(next: Peek, given: Long = 3000) {
        if (!screenOn || opened is Open.Reply) return
        // Status messages stay as long as chosen in the settings.
        val millis = if (next is Peek.Status) prefs.getInt("capsuleSeconds", 3) * 1000L else given
        // An opened card stays open; only a new notification takes its place.
        if (opened != null && next !is Peek.Message) { render(); return }
        handler.removeCallbacks(endPeek)
        handler.removeCallbacks(closeCard)
        opened = null
        peek = next
        render()
        if (!touched) handler.postDelayed(endPeek, millis)
    }

    private fun open(card: Open) {
        handler.removeCallbacks(endPeek)
        peek = null
        opened = card
        keepOpen()
        render()
    }

    private fun keepOpen() {
        handler.removeCallbacks(closeCard)
        if (touched || opened == null || opened is Open.Reply) return
        handler.postDelayed(closeCard, if (opened is Open.Pass) 30_000L else 8000L)
    }

    private fun close() {
        handler.removeCallbacks(endPeek)
        handler.removeCallbacks(closeCard)
        if (opened is Open.Reply) stage?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        peek = null
        opened = null
        render()
    }

    // Touches.

    override fun touching(down: Boolean) {
        touched = down
        if (down) {
            handler.removeCallbacks(endPeek)
            handler.removeCallbacks(closeCard)
        } else {
            if (peek != null) { handler.removeCallbacks(endPeek); handler.postDelayed(endPeek, 3000) }
            keepOpen()
            if (redraw) handler.post { render() }
        }
    }

    override fun outside() {
        // Typing on the keyboard also counts as outside, so a reply stays.
        if (opened != null && opened !is Open.Reply) close()
    }

    override fun back() = close()

    override fun gesture(gesture: Gesture, bubble: Boolean) {
        val card = opened
        val showing = peek
        if (gesture != Gesture.Tap) Haptics.play(this, Buzz.Click)
        when {
            card != null -> when (gesture) {
                Gesture.Up -> close()
                Gesture.Down -> if (card !is Open.Reply) perform("notifications", gesture)
                Gesture.Left, Gesture.Right -> if (card !is Open.Reply && card !is Open.Pass) cycle(card, if (gesture == Gesture.Left) 1 else -1)
                Gesture.Tap -> tapCard(card)
                else -> Unit
            }
            showing != null -> when (gesture) {
                Gesture.Tap -> when (showing) {
                    is Peek.Message -> { send(showing.alert.open); close() }
                    Peek.Playing -> open(Open.Player)
                    Peek.Charging -> open(Open.Charging)
                    is Peek.Status -> open(contextual())
                }
                Gesture.Up -> close()
                Gesture.Down -> perform("notifications", gesture)
                Gesture.Left, Gesture.Right -> if (showing is Peek.Message) {
                    // A sideways swipe clears the notification itself, as in the shade.
                    if (showing.alert.clearable) NotificationFeed.dismiss(showing.alert.key)
                    close()
                } else perform(prefs.deed(if (gesture == Gesture.Left) Press.Left else Press.Right), gesture)
                else -> perform(prefs.deed(if (gesture == Gesture.Hold) Press.Hold else Press.Double), gesture)
            }
            bubble && gesture == Gesture.Tap -> items().getOrNull(1)?.let { open(cardFor(it)) }
            else -> {
                val press = when (gesture) {
                    Gesture.Tap -> Press.Tap
                    Gesture.DoubleTap -> Press.Double
                    Gesture.Hold -> Press.Hold
                    Gesture.Left -> Press.Left
                    Gesture.Right -> Press.Right
                    Gesture.Up -> Press.Up
                    Gesture.Down -> Press.Down
                }
                if (gesture == Gesture.Tap) Haptics.play(this, Buzz.Click)
                perform(prefs.deed(press), gesture)
            }
        }
    }

    private fun tapCard(card: Open) {
        when (card) {
            Open.Player -> NotificationFeed.track?.let { openApp(it.packageName) }
            is Open.Activity -> NotificationFeed.live.firstOrNull { it.key == card.key }?.let { send(it.open); close() }
            else -> Unit
        }
    }

    private fun perform(deed: String, gesture: Gesture) {
        val main = items().firstOrNull()
        val playing = NotificationFeed.track?.playing == true
        when (deed) {
            "open" -> open(main?.let(::cardFor) ?: contextual())
            "quick" -> open(Open.Quick)
            "switch" -> {
                val all = items()
                if (all.size > 1) {
                    front = all[if (gesture == Gesture.Right) all.lastIndex else 1].id
                    peek = null
                    render()
                } else if (playing) {
                    if (gesture == Gesture.Right) NotificationFeed.previous() else NotificationFeed.next()
                }
            }
            "dismiss" -> {
                if (peek == null) main?.let { tucked += it.id }
                close()
            }
            "play" -> NotificationFeed.playPause()
            "next" -> NotificationFeed.next()
            "previous" -> NotificationFeed.previous()
            "source" -> when (main) {
                is Item.Running -> send(main.live.open)
                else -> NotificationFeed.track?.let { openApp(it.packageName) }
            }
            "torch" -> toggleTorch()
            "notifications" -> system(GLOBAL_ACTION_NOTIFICATIONS)
            "settings" -> system(GLOBAL_ACTION_QUICK_SETTINGS)
            "screenshot" -> {
                close()
                // The capsule is given time to shrink away first.
                handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }, 600)
            }
            "lock" -> system(GLOBAL_ACTION_LOCK_SCREEN)
            "home" -> system(GLOBAL_ACTION_HOME)
            "recents" -> system(GLOBAL_ACTION_RECENTS)
            else -> if (deed.startsWith(APP_DEED)) launch(deed.removePrefix(APP_DEED))
        }
    }

    // What there is to show.

    private fun shown(live: Live) = !muted(live.packageName) && wants(when (live.kind) {
        LiveKind.Call -> "capsuleCalls"
        LiveKind.Navigation -> "capsuleNavigation"
        LiveKind.Timer -> "capsuleTimers"
        LiveKind.Progress -> "capsuleDownloads"
    })

    /** What stays on the capsule, the one in front first. */
    private fun items(): List<Item> {
        val running = if (locked()) emptyList() else NotificationFeed.live.filter(::shown).map { Item.Running(it) }
        val music = NotificationFeed.track?.takeIf { it.playing && wants("capsuleMusic") && prefs.getBoolean("capsuleMusicStay", false) }
        val all = (running + listOfNotNull(music?.let { Item.Music(it) })).filter { it.id !in tucked }
        val first = all.indexOfFirst { it.id == front }
        return if (first > 0) all.drop(first) + all.take(first) else all
    }

    private fun cardFor(item: Item): Open = when (item) {
        is Item.Running -> Open.Activity(item.live.key)
        is Item.Music -> Open.Player
    }

    private fun dimmable() = (torchCamera?.let(::torchMax) ?: 1) > 1

    /** The cards a sideways swipe moves between. */
    private fun openable(): List<Open> = buildList {
        if (!locked()) NotificationFeed.live.filter(::shown).forEach { add(Open.Activity(it.key)) }
        if (wants("capsuleMusic") && NotificationFeed.track != null) add(Open.Player)
        if (torchOn && dimmable()) add(Open.Torch)
        add(Open.Quick)
    }

    /** The card most likely wanted: a running activity, then music, then the flashlight. */
    private fun contextual() = openable().first { it != Open.Player || NotificationFeed.track?.playing == true }

    private fun cycle(card: Open, step: Int) {
        val all = openable()
        val at = all.indexOf(card)
        open(all[if (at < 0) 0 else (at + step + all.size) % all.size])
    }

    // Drawing.

    private fun look(): Look {
        var fill = Color.BLACK
        var accent = getColor(android.R.color.system_accent1_200)
        var primary = Color.WHITE
        var soft = getColor(android.R.color.system_neutral2_200)
        when (prefs.getString("capsuleColour", "black")) {
            "pastel" -> {
                val pastel = Pastel.read(this)
                fill = pastel?.paper ?: getColor(android.R.color.system_accent1_50)
                accent = pastel?.ink ?: getColor(android.R.color.system_accent1_700)
                primary = accent
                soft = androidx.core.graphics.ColorUtils.blendARGB(accent, fill, 0.3f)
            }
            "accent" -> {
                fill = getColor(android.R.color.system_accent1_800)
                accent = getColor(android.R.color.system_accent1_100)
                soft = getColor(android.R.color.system_accent1_200)
            }
        }
        val sides = when (prefs.getString("capsuleSize", "normal")) { "snug" -> 0.85f; "roomy" -> 1.35f; else -> 1f }
        return Look(fill, accent, primary, soft, sides, prefs.getInt("capsuleRound", 32))
    }

    /** Decides what to draw from the current state, in order of importance. */
    private fun render() {
        if (running != this) return
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        // With a camera hole the capsule hides in landscape; a floating island stays, as tablets are held that way.
        if (!screenOn || (landscape && !Camera.floating(this))) { stage?.detach(); drawn = null; return }
        val camera = Camera.read(this, prefs)
        val look = look()
        val themed = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault)
        val view = stage ?: CapsuleStage(themed, themed.getSystemService(WindowManager::class.java)).also { stage = it; drawn = null }
        view.listener = this
        view.camera = camera
        view.fill = look.fill
        view.outline = if (wants("capsuleOutline")) faded(look.accent, 70) else null
        view.motion = Motion.of(prefs.getString("capsuleMotion", null))
        val cards = CapsuleCards(themed, camera, look)

        if (opened is Open.Activity && NotificationFeed.live.none { it.key == (opened as Open.Activity).key }) opened = null
        if (opened == Open.Player && NotificationFeed.track == null) opened = null
        val card = opened?.let { plan(cards, it) }
        if (card == null) opened = null
        val showing = peek
        val items = if (card == null && showing == null) items() else emptyList()
        val first = card ?: showing?.let { plan(cards, it) } ?: items.firstOrNull()?.let { compact(cards, it) }

        val second = items.getOrNull(1)
        val signature = listOf(camera, look.fill, look.accent, look.sideScale, look.corner) + (first?.signature ?: listOf("idle")) + (second?.id) +
            (second?.let { bubbleState(it) })
        if (signature == drawn) { redraw = false; return }
        // A card is not rebuilt under a finger, which would end a drag; it catches up on release.
        if (touched && opened != null && drawn?.getOrNull(5) == first?.signature?.firstOrNull()) { redraw = true; return }
        redraw = false
        drawn = signature
        val frame = first?.build?.invoke()
        view.pressable = opened == null && showing !is Peek.Message
        view.doubleTaps = opened == null && showing !is Peek.Message && prefs.deed(Press.Double) != "none"
        view.present(frame, if (frame != null && second != null) cards.bubble("bubble:${second.id}", side(cards, second), frame.box) else null,
            focusable = opened is Open.Reply, fullBright = opened is Open.Pass)
    }

    private fun appIcon(name: String): Drawable? = runCatching { packageManager.getApplicationIcon(name) }.getOrNull()
    private fun appName(name: String): String = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString() }.getOrDefault("Music")
    private fun picture(icon: Icon?): Drawable? = icon?.let { runCatching { it.loadDrawable(this)?.mutate() }.getOrNull() }
    private fun cover(art: Bitmap?) = art?.let { BitmapDrawable(resources, it) }

    /** A few pixels, enough to notice that the cover art has changed. */
    private fun mark(art: Bitmap?): Int = if (art == null) 0 else runCatching {
        (1..4).fold(1) { hash, i -> hash * 31 + art.getPixel(art.width * i / 5, art.height * (5 - i) / 5) }
    }.getOrDefault(1)

    private fun symbolFor(cards: CapsuleCards, live: Live): Drawable? = cards.symbol(when (live.kind) {
        LiveKind.Call -> R.drawable.ic_call
        LiveKind.Navigation -> R.drawable.ic_navigation
        LiveKind.Timer -> R.drawable.ic_timer
        LiveKind.Progress -> R.drawable.ic_download
    })

    /** The right side of the pill, and the whole of the small circle. */
    private fun side(cards: CapsuleCards, item: Item): Side = when (item) {
        is Item.Music -> item.track.bitmap?.let { cards.icon(cover(it), tinted = false) } ?: cards.icon(cards.symbol(R.drawable.ic_music))
        is Item.Running -> if (item.live.kind == LiveKind.Progress) cards.ring(item.live.progress, symbolFor(cards, item.live))
            else cards.icon(symbolFor(cards, item.live))
    }

    private fun bubbleState(item: Item): Any = when (item) {
        is Item.Music -> mark(item.track.bitmap)
        is Item.Running -> (item.live.progress * 50).toInt()
    }

    private fun compact(cards: CapsuleCards, item: Item): Plan = when (item) {
        is Item.Music -> Plan(listOf("music", item.id, mark(item.track.bitmap))) {
            cards.compact("small:${item.id}", side(cards, item), cards.bars(true))
        }
        is Item.Running -> item.live.let { live ->
            // Directions say how far the next turn is when that fits.
            val distance = live.title.takeIf { live.kind == LiveKind.Navigation && it.length in 1..8 }
            Plan(listOf("running", live.key, (live.progress * 100).toInt(), live.since, live.countDown, distance)) {
                val right = when {
                    live.since > 0 -> cards.running(live.since, live.countDown)
                    distance != null -> cards.label(distance)
                    live.progress >= 0 -> cards.ring(live.progress)
                    live.kind == LiveKind.Call -> cards.label("Call")
                    else -> cards.ring(-1f)
                }
                cards.compact("small:${item.id}", cards.icon(symbolFor(cards, live)), right)
            }
        }
    }

    private fun plan(cards: CapsuleCards, showing: Peek): Plan? = when (showing) {
        is Peek.Status -> Plan(listOf("status", showing.icon, showing.label)) {
            cards.compact("status", cards.icon(cards.symbol(showing.icon)), cards.label(showing.label))
        }
        is Peek.Message -> {
            val alert = showing.alert
            val text = wants("capsuleMessageText")
            Plan(listOf("message", alert.key, alert.title, alert.text, text)) {
                cards.message(alert, appIcon(alert.packageName), picture(alert.picture), text,
                    act = { send(it.intent); close() },
                    reply = { draft = ""; open(Open.Reply(alert, it)) },
                    dismiss = { NotificationFeed.dismiss(alert.key); close() },
                    close = { close() })
            }
        }
        Peek.Playing -> NotificationFeed.track?.let { track ->
            Plan(listOf("playing", track.title, mark(track.bitmap))) {
                val left = track.bitmap?.let { cards.icon(cover(it), tinted = false) } ?: cards.icon(cards.symbol(R.drawable.ic_music))
                cards.compact("playing", left, cards.bars(true))
            }
        }
        Peek.Charging -> charging(cards, null)
    }

    private fun charging(cards: CapsuleCards, pages: Pair<Int, Int>?): Plan {
        val manager = getSystemService(BatteryManager::class.java)
        val percent = battery()
        val left = runCatching { manager.computeChargeTimeRemaining() }.getOrDefault(-1)
        val on = manager.isCharging
        return Plan(listOf("charging", percent, left / 60_000, on)) { cards.charging(percent, left, on, pages) }
    }

    private fun plan(cards: CapsuleCards, card: Open): Plan? {
        val all = openable()
        val pages = all.indexOf(card).coerceAtLeast(0) to all.size
        return when (card) {
            Open.Quick -> quick(cards, pages)
            Open.Player -> NotificationFeed.track?.let { track ->
                Plan(listOf("player", track.title, track.artist, track.playing, mark(track.bitmap), track.duration, track.position, track.reported, pages)) {
                    cards.player(track, appName(track.packageName), appIcon(track.packageName), cover(track.bitmap), pages,
                        previous = { NotificationFeed.previous(); keepOpen() },
                        toggle = { NotificationFeed.playPause(); keepOpen() },
                        next = { NotificationFeed.next(); keepOpen() },
                        seek = { NotificationFeed.seek(it); keepOpen() },
                        open = { openApp(track.packageName) })
                }
            }
            Open.Torch -> if (!torchOn) null else Plan(listOf("torch", pages)) {
                cards.torch(torchLevel, pages, { setTorchLevel(it.coerceAtLeast(0.02f)) }, { toggleTorch(); close() })
            }
            Open.Charging -> charging(cards, null)
            is Open.Activity -> NotificationFeed.live.firstOrNull { it.key == card.key }?.let { live ->
                Plan(listOf("live", live.key, live.title, live.text, (live.progress * 100).toInt(), live.since, live.countDown, live.actions.map { it.title }, pages)) {
                    cards.live(live, symbolFor(cards, live), picture(live.picture), pages,
                        act = { send(it.intent); keepOpen() },
                        reply = { draft = ""; open(Open.Reply(Alert(live.packageName, live.app, live.title, live.text, live.open, live.key), it)) })
                }
            }
            is Open.Pass -> PassCard.read(prefs.getString("capsuleCards", null)).firstOrNull { it.id == card.id }?.let { pass ->
                Plan(listOf("pass", pass)) {
                    val picture = if (pass.code.isNotEmpty()) Code128.bitmap(pass.code, cards.dp(320), cards.dp(110))
                        else BitmapFactory.decodeFile(File(File(filesDir, "art"), pass.art).path)
                    cards.pass(pass, picture) { close() }
                }
            }
            is Open.Reply -> if (locked()) null else Plan(listOf("reply", card.alert.key)) {
                cards.reply(card.alert, appIcon(card.alert.packageName), draft, { draft = it }, { reply(card, it) }, { close() })
            }
        }
    }

    private fun quick(cards: CapsuleCards, pages: Pair<Int, Int>): Plan {
        // Contacts, apps and cards are not offered over the lock screen.
        val private = locked()
        val shortcuts = if (private) emptyList() else Shortcut.read(prefs.getString("capsuleShortcuts", null)).take(10)
        val passes = if (private) emptyList() else PassCard.read(prefs.getString("capsuleCards", null))
        val time = DateFormat.getTimeFormat(this).format(Date())
        val percent = battery()
        val day = DateFormat.format("EEEE, d MMMM", Date()).toString()
        val sliders = wants("capsuleSliders")
        val buttons = wants("capsuleButtons")
        return Plan(listOf("quick", time, percent, torchOn, shortcuts, passes, sliders, buttons, pages)) {
            val bars = if (!sliders) emptyList() else buildList {
                // The eye notices changes in dim light more, so the bar follows a curve.
                add(CapsuleCards.Slider(R.drawable.ic_sun, "Brightness", brightness().coerceIn(0f, 1f).pow(1 / 2.2f)) {
                    if (Settings.System.canWrite(this@CapsuleService)) setBrightness(it.pow(2.2f)) else { close(); openWriteSettings() }
                })
                add(CapsuleCards.Slider(R.drawable.ic_volume, "Media volume", mediaVolume()) { setMediaVolume(it) })
                if (dimmable()) add(CapsuleCards.Slider(R.drawable.ic_torch, "Flashlight brightness", if (torchOn) torchLevel else 0f) { setTorchLevel(it) })
            }
            val rounds = if (!buttons) emptyList() else listOf(
                Button(R.drawable.ic_torch, "Flashlight", torchOn) { toggleTorch() },
                Button(R.drawable.ic_bell, "Notifications") { system(GLOBAL_ACTION_NOTIFICATIONS) },
                Button(R.drawable.ic_tune, "Quick settings") { system(GLOBAL_ACTION_QUICK_SETTINGS) },
                Button(R.drawable.ic_screenshot, "Screenshot") { perform("screenshot", Gesture.Tap) },
                Button(R.drawable.ic_lock, "Lock") { system(GLOBAL_ACTION_LOCK_SCREEN) },
            )
            cards.quick(CapsuleCards.Quick(
                time, "$percent%", day, bars, rounds,
                shortcuts.map { shortcut ->
                    val icon = shortcut.component.takeIf { it.isNotEmpty() }?.let { name ->
                        runCatching { packageManager.getActivityIcon(ComponentName.unflattenFromString(name)!!) }.getOrNull()
                    }
                    icon to Button(0, shortcut.name) { if (shortcut.number.isNotEmpty()) dial(shortcut.number) else launch(shortcut.component) }
                },
                passes.map { pass -> Button(R.drawable.ic_card, pass.name) { open(Open.Pass(pass.id)) } },
            ), pages)
        }
    }

    // Doing things.

    private fun options() = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()

    private fun send(intent: PendingIntent?) {
        runCatching { intent?.send(options()) }
    }

    private fun reply(card: Open.Reply, text: String) {
        val inputs = card.action.inputs
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, intent, results)
        RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
        val sent = runCatching { card.action.intent!!.send(this, 0, intent, null, null, null, options()) }.isSuccess
        close()
        show(Peek.Status(if (sent) R.drawable.ic_check else R.drawable.ic_close, if (sent) "Sent" else "Not sent"))
    }

    private fun torchMax(id: String): Int = runCatching {
        getSystemService(CameraManager::class.java).getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
    }.getOrDefault(1)

    private fun setTorchLevel(fraction: Float) {
        val id = torchCamera ?: return
        val manager = getSystemService(CameraManager::class.java)
        val max = torchMax(id)
        torchLevel = fraction
        if (max > 1) runCatching {
            if (fraction <= 0.001f) manager.setTorchMode(id, false)
            else manager.turnOnTorchWithStrengthLevel(id, (fraction * max).toInt().coerceIn(1, max))
        }
        keepOpen()
    }

    private fun toggleTorch() {
        val id = torchCamera ?: return
        runCatching { getSystemService(CameraManager::class.java).setTorchMode(id, !torchOn) }
        keepOpen()
    }

    private fun system(action: Int) {
        close()
        performGlobalAction(action)
    }

    private fun start(intent: Intent) {
        close()
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun openApp(name: String) { packageManager.getLaunchIntentForPackage(name)?.let(::start) }

    private fun launch(component: String) {
        val name = ComponentName.unflattenFromString(component) ?: return
        start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(name))
    }

    private fun dial(number: String) = start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

    private fun remove() {
        touched = false
        stage?.detach()
        stage = null
        drawn = null
    }

    /** Shows an example, for the buttons in the settings. */
    private fun example(kind: String) {
        close()
        when (kind) {
            "quick" -> open(Open.Quick)
            "message" -> show(Peek.Message(Alert(packageName, "Capsule", "A message", "Notifications open out of the camera like this.", null)), 5000)
            "charging" -> show(Peek.Charging, 3500)
            else -> show(Peek.Status(R.drawable.ic_bolt, "Hello"))
        }
    }

    companion object {
        private var running: CapsuleService? = null

        fun enabled(context: Context): Boolean {
            val name = ComponentName(context, CapsuleService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == name } == true
        }

        fun test(kind: String) { running?.example(kind) }

        fun openNotifications(): Boolean = running?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true
    }
}
