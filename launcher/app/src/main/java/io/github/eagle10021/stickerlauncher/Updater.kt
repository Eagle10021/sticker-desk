package io.github.eagle10021.stickerlauncher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * New versions published as GitHub releases of the Sticker Desk repository, tagged
 * `launcher-v<version>` with the APK attached. Checked when asked, and on its own at the
 * interval chosen in Settings (once a day by default).
 */
object Updater {
    const val REPO = "Eagle10021/sticker-desk"
    const val TAG = "launcher-v"
    const val PAGE = "https://github.com/$REPO/releases"

    /** Choices for checking on its own, in hours; 0 means only when asked. */
    val INTERVALS = listOf(0 to "Only when I check", 6 to "Every 6 hours", 24 to "Daily", 72 to "Every 3 days", 168 to "Weekly")

    data class Release(val name: String, val url: String, val page: String)

    fun installed(context: Context): Pair<Long, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return info.longVersionCode to (info.versionName ?: "")
    }

    /** Compares versions like 0.15.7 part by part; anything after a dash is ignored. */
    fun newer(candidate: String, than: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(than)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Blocking: the newest launcher release with an APK attached, or null if there is none. */
    fun latest(): Release? {
        val connection = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.useCaches = false
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "StickerLauncher")
        try {
            val list = JSONArray(connection.inputStream.bufferedReader().readText())
            var best: Release? = null
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val tag = item.optString("tag_name")
                if (item.optBoolean("draft") || !tag.startsWith(TAG)) continue
                val assets = item.optJSONArray("assets") ?: continue
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") } ?: continue
                val release = Release(tag.removePrefix(TAG), apk.getString("browser_download_url"), item.optString("html_url", PAGE))
                if (best == null || newer(release.name, best.name)) best = release
            }
            return best
        } finally { connection.disconnect() }
    }

    /**
     * Checks on its own when the chosen interval has passed since the last check. Runs off the
     * main thread; a newer version is remembered for Settings and mentioned once in a toast.
     */
    fun maybeCheck(context: Context, store: Store) {
        val hours = store.updateEvery
        if (hours <= 0) return
        val now = System.currentTimeMillis()
        if (now - store.updateChecked < hours * 3_600_000L) return
        store.updateChecked = now
        val app = context.applicationContext
        val current = installed(app).second
        Thread {
            val found = runCatching { latest() }.getOrNull() ?: return@Thread
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val fresh = newer(found.name, current)
                val was = store.updateReady
                store.updateReady = if (fresh) found.name else ""
                if (fresh && was != found.name)
                    Toast.makeText(app, "Sticker Launcher ${found.name} is out: Settings \u2192 Updates", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Blocking: downloads into the cache, reporting progress from 0 to 1. */
    fun download(context: Context, release: Release, progress: (Float) -> Unit): File {
        val folder = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val target = File(folder, "update.apk")
        val connection = URL(release.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 15000
        try {
            val total = connection.contentLengthLong.coerceAtLeast(1)
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        progress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
        } finally { connection.disconnect() }
        return target
    }

    fun mayInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun allowInstalls(context: Context) =
        context.open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))

    /** Hands the file to Android's installer, which asks before replacing the app. */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(result.intentSender)
        }
    }
}

/** Shows Android's confirmation for an update, and reports a failure. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Toast.makeText(context, "Update not installed: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown reason"), Toast.LENGTH_LONG).show()
        }
    }
}
