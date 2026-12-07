package io.github.eagle10021.stickerlauncher

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale

data class Notice(val key: String, val app: String, val title: String, val text: String, val clearable: Boolean, val open: PendingIntent?)
data class Track(
    val title: String, val artist: String, val art: ImageBitmap?, val playing: Boolean, val bitmap: Bitmap?, val packageName: String,
    /** Length in milliseconds, or zero when the player does not say. */
    val duration: Long = 0,
    /** Position as last reported, the moment of that report and how fast it advances. */
    val position: Long = 0, val reported: Long = 0, val speed: Float = 1f, val seekable: Boolean = false,
) {
    fun positionNow(): Long {
        val since = if (playing && reported > 0) ((SystemClock.elapsedRealtime() - reported) * speed).toLong() else 0L
        return (position + since).coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
    }
}
/** A button of a notification; one with inputs takes a typed reply. */
class NoteAction(val title: String, val intent: PendingIntent?, val inputs: Array<RemoteInput>)
/** A notification that has just arrived and is meant to interrupt. */
data class Alert(
    val packageName: String, val app: String, val title: String, val text: String, val open: PendingIntent?,
    val key: String = "", val picture: Icon? = null, val actions: List<NoteAction> = emptyList(), val clearable: Boolean = true,
)
/** Something still going on, as told by an app's notification. Listed in order of importance. */
enum class LiveKind { Call, Navigation, Timer, Progress }
data class Live(
    val key: String, val packageName: String, val app: String, val kind: LiveKind, val title: String, val text: String,
    /** Between 0 and 1; below 0 when unknown or when there is none. */
    val progress: Float,
    /** Wall-clock moment a running time counts from, or to when counting down; zero for none. */
    val since: Long, val countDown: Boolean,
    val symbol: Icon?, val picture: Icon?, val actions: List<NoteAction>, val open: PendingIntent?,
)

/**
 * The phone's notifications and the playing track. The system runs this only after the user grants
 * notification access, and calls it only when something changes. Nothing is stored or sent.
 */
class NotificationFeed : NotificationListenerService() {
    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val playback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishTrack()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publishTrack()
        override fun onSessionDestroyed() = follow(emptyList())
    }

    override fun onListenerConnected() {
        instance = this
        refresh()
        val component = ComponentName(this, NotificationFeed::class.java)
        sessions = getSystemService(MediaSessionManager::class.java).also {
            runCatching {
                it.addOnActiveSessionsChangedListener(sessionsChanged, component)
                follow(it.getActiveSessions(component))
            }
        }
    }

    override fun onListenerDisconnected() {
        sessions?.removeOnActiveSessionsChangedListener(sessionsChanged)
        follow(emptyList())
        instance = null
        notices = emptyList()
        live = emptyList()
        onLive?.invoke()
    }

    /** The last text shown for each notification, so that silent updates do not alert again. */
    private val shown = HashMap<String, Int>()

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        refresh()
        val listener = onAlert ?: return
        val notification = sbn.notification
        val ranking = Ranking()
        if (!rankingMap.getRanking(sbn.key, ranking) || ranking.importance < NotificationManager.IMPORTANCE_DEFAULT || !ranking.matchesInterruptionFilter()) return
        if (sbn.isOngoing || own(sbn) || notification.category == Notification.CATEGORY_TRANSPORT) return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val fingerprint = (title to text).hashCode()
        val before = shown.put(sbn.key, fingerprint)
        if (before == fingerprint) return
        // An app that asked to alert only once, such as one adding the reply just sent, stays quiet.
        if (before != null && notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return
        listener(Alert(sbn.packageName, appName(sbn.packageName, notification), title, text, notification.contentIntent,
            sbn.key, notification.getLargeIcon(), actions(notification), sbn.isClearable))
    }

    /** The launcher's own notifications are left out, except the ones a debug build posts to try things. */
    private fun own(sbn: StatusBarNotification) = sbn.packageName == packageName && !sbn.notification.extras.getBoolean("capsule.demo")

    private fun actions(notification: Notification): List<NoteAction> = notification.actions.orEmpty().mapNotNull { action ->
        val title = action.title?.toString().orEmpty()
        if (title.isBlank()) null else NoteAction(title, action.actionIntent, action.remoteInputs.orEmpty().filter { it.allowFreeFormInput }.toTypedArray())
    }

    /** Reads a notification as a running activity: a call, directions, a timer or a progress bar. */
    private fun activity(sbn: StatusBarNotification): Live? {
        val notification = sbn.notification
        val extras = notification.extras
        if (own(sbn) || notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (notification.category == Notification.CATEGORY_TRANSPORT || extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
        val most = extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        val unknown = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        val done = extras.getInt(Notification.EXTRA_PROGRESS)
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val timed = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && notification.`when` > 0
        val kind = when {
            sbn.isOngoing && (notification.category == Notification.CATEGORY_CALL || template.endsWith("CallStyle")) -> LiveKind.Call
            sbn.isOngoing && notification.category == Notification.CATEGORY_NAVIGATION -> LiveKind.Navigation
            sbn.isOngoing && timed -> LiveKind.Timer
            most > 0 && !unknown && done < most -> LiveKind.Progress
            // An endless bar counts only when the app calls it progress; many background chores show one.
            unknown && notification.category == Notification.CATEGORY_PROGRESS -> LiveKind.Progress
            else -> return null
        }
        return Live(
            sbn.key, sbn.packageName, appName(sbn.packageName, notification), kind,
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            if (most > 0 && !unknown) done.toFloat() / most else -1f,
            if (timed) notification.`when` else 0, extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
            notification.smallIcon, notification.getLargeIcon(), actions(notification), notification.contentIntent,
        )
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        shown.remove(sbn.key)
        refresh()
    }

    /** The name a notification shows for itself, else its app's name, else a tidied package name. */
    private fun appName(name: String, notification: Notification? = null): String =
        notification?.extras?.getString("android.substName")?.takeIf { it.isNotBlank() }
            ?: runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString() }.getOrNull()
            ?: name.substringAfterLast('.').replaceFirstChar { it.uppercase() }

    private fun refresh() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        val running = active.sortedBy { it.postTime }.mapNotNull(::activity).sortedBy { it.kind }
        // The capsule hears of it only when something it shows has changed.
        fun told(all: List<Live>) = all.map { listOf(it.key, it.title, it.text, it.progress, it.since, it.countDown, it.actions.map { action -> action.title }) }
        val changed = told(running) != told(live)
        live = running
        if (changed) onLive?.invoke()
        notices = active.asSequence()
            .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .sortedByDescending { it.postTime }
            .mapNotNull { sbn ->
                val extras = sbn.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                if (title.isBlank() && text.isBlank()) return@mapNotNull null
                Notice(sbn.key, appName(sbn.packageName, sbn.notification), title, text, sbn.isClearable, sbn.notification.contentIntent)
            }
            .take(30).toList()
    }

    private fun follow(list: List<MediaController>) {
        val next = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        controller?.unregisterCallback(playback)
        controller = next
        next?.registerCallback(playback)
        publishTrack()
    }

    private fun publishTrack() {
        val current = controller
        val metadata = current?.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (current == null || title.isNullOrBlank()) {
            track = null
            onTrack?.invoke()
            return
        }
        val art: Bitmap? = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val small = art?.let { if (it.width > 256) it.scale(256, 256 * it.height / it.width.coerceAtLeast(1)) else it }
        val state = current.playbackState
        track = Track(
            title, metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(), small?.asImageBitmap(),
            state?.state == PlaybackState.STATE_PLAYING, small, current.packageName,
            metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
            state?.position?.coerceAtLeast(0) ?: 0, state?.lastPositionUpdateTime ?: 0, state?.playbackSpeed ?: 1f,
            (state?.actions ?: 0) and PlaybackState.ACTION_SEEK_TO != 0L,
        )
        onTrack?.invoke()
    }

    companion object {
        private var instance: NotificationFeed? = null
        /** Set by the capsule while it runs. */
        var onAlert: ((Alert) -> Unit)? = null
        var onTrack: (() -> Unit)? = null
        var onLive: (() -> Unit)? = null
        var live = emptyList<Live>()
            private set
        var notices by mutableStateOf(emptyList<Notice>())
            private set
        var track by mutableStateOf<Track?>(null)
            private set

        fun granted(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.contains(ComponentName(context, NotificationFeed::class.java).flattenToString()) == true

        fun dismiss(key: String) { instance?.cancelNotification(key) }
        fun seek(position: Long) { instance?.controller?.transportControls?.seekTo(position) }
        fun playPause() {
            val c = instance?.controller ?: return
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        }
        fun next() { instance?.controller?.transportControls?.skipToNext() }
        fun previous() { instance?.controller?.transportControls?.skipToPrevious() }
    }
}
