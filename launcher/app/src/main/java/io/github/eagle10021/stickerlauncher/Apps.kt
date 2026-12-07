package io.github.eagle10021.stickerlauncher

import android.content.ComponentName
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.LauncherActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import java.text.Collator
import java.util.concurrent.Executors

/** `icon` is the app's own, for the app list; `themed` follows the wallpaper colours, for the home screen. */
data class AppEntry(val component: ComponentName, val label: String, val icon: ImageBitmap, val themed: ImageBitmap) {
    val id: String get() = component.flattenToString()
    val packageName: String get() = component.packageName
}

/** The installed apps, reloaded only when the system reports a package change. */
class Apps(private val context: Context) : LauncherApps.Callback() {
    private val service = context.getSystemService(LauncherApps::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    var all by mutableStateOf(emptyList<AppEntry>())
        private set

    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val watch = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "themedIcons" || key == "wallpaperPastel" || key == "iconPack") reload() }

    fun start() {
        service.registerCallback(this, main)
        prefs.registerOnSharedPreferenceChangeListener(watch)
        reload()
    }

    fun stop() {
        prefs.unregisterOnSharedPreferenceChangeListener(watch)
        service.unregisterCallback(this)
        worker.shutdown()
    }

    private fun reload() {
        // A change can still arrive after the launcher has closed.
        if (worker.isShutdown) return
        runCatching { worker.execute {
            val size = (56 * context.resources.displayMetrics.density).toInt()
            val collator = Collator.getInstance()
            val themed = prefs.getBoolean("themedIcons", true)
            val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            // Pastel from the wallpaper, like the Pixel launcher's light themed icons, in dark mode too.
            val pastels = Pastel.read(context)
            val back = pastels?.iconBack ?: context.getColor(android.R.color.system_accent1_100)
            val front = pastels?.iconFront ?: context.getColor(android.R.color.system_accent1_700)
            val pack = prefs.getString("iconPack", "")?.takeIf { it.isNotEmpty() }?.let { runCatching { IconPack(context, it) }.getOrNull() }
            val loaded = service.getActivityList(null, Process.myUserHandle())
                .filter { it.componentName.packageName != context.packageName }
                .map { info: LauncherActivityInfo ->
                    // An icon pack's drawing replaces the app's own everywhere; apps it does not cover keep theirs.
                    val packed = pack?.icon(info.componentName)
                    val original = packed ?: info.getIcon(0)
                    val own = original.toBitmap(size, size).asImageBitmap()
                    if (packed != null) return@map AppEntry(info.componentName, info.label.toString(), own, own)
                    AppEntry(info.componentName, info.label.toString(), own,
                        if (themed) runCatching { themedIcon(original, back, front).toBitmap(size, size).asImageBitmap() }.getOrDefault(own) else own)
                }
                .sortedWith { a, b -> collator.compare(a.label, b.label) }
            main.post { all = loaded }
        } }
    }

    /**
     * The app's monochrome layer on the theme colour. Apps without one get a layer made from their
     * own icon: its shape where the background is see-through, otherwise whatever stands out from
     * the icon's main colour.
     */
    private fun themedIcon(original: Drawable, back: Int, front: Int): Drawable {
        val adaptive = original as? AdaptiveIconDrawable
        val mono = adaptive?.monochrome
        val layer = if (mono != null) mono.mutate().apply { setTint(front) } else BitmapDrawable(context.resources, madeLayer(adaptive, original, front))
        return AdaptiveIconDrawable(ColorDrawable(back), layer)
    }

    private fun madeLayer(adaptive: AdaptiveIconDrawable?, original: Drawable, front: Int): Bitmap {
        val size = 216
        val picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        if (adaptive != null) {
            // Both layers, so that a glyph drawn in the background layer still counts.
            listOfNotNull(adaptive.background, adaptive.foreground).forEach { it.setBounds(0, 0, size, size); it.draw(canvas) }
        } else {
            // An old-style icon sits inside the adaptive safe zone.
            val inset = size * 23 / 100
            original.setBounds(inset, inset, size - inset, size - inset)
            original.draw(canvas)
        }
        val pixels = IntArray(size * size)
        picture.getPixels(pixels, 0, size, 0, 0, size, size)
        // Only the visible circle of the icon is judged.
        val centre = size / 2f
        val radius = size * 0.33f
        val inside = pixels.indices.filter { val x = it % size - centre; val y = it / size - centre; x * x + y * y < radius * radius }
        val solid = inside.count { Color.alpha(pixels[it]) > 200 }.toFloat() / inside.size
        val out = IntArray(size * size)
        if (solid < 0.8f) {
            for (p in pixels.indices) out[p] = (Color.alpha(pixels[p]) shl 24) or (front and 0xFFFFFF)
        } else {
            // The commonest colour inside the circle is taken as the backdrop.
            val counts = HashMap<Int, Int>()
            inside.forEach { val c = pixels[it] and 0xF0F0F0; counts[c] = (counts[c] ?: 0) + 1 }
            val backdrop = counts.maxBy { it.value }.key
            val br = Color.red(backdrop); val bg = Color.green(backdrop); val bb = Color.blue(backdrop)
            for (p in pixels.indices) {
                val c = pixels[p]
                val distance = kotlin.math.abs(Color.red(c) - br) + kotlin.math.abs(Color.green(c) - bg) + kotlin.math.abs(Color.blue(c) - bb)
                val alpha = ((distance - 60) * 255 / 120).coerceIn(0, 255) * Color.alpha(c) / 255
                out[p] = (alpha shl 24) or (front and 0xFFFFFF)
            }
        }
        picture.setPixels(out, 0, size, 0, 0, size, size)
        return picture
    }

    /** By component, or else the same app's other entry point (another launcher may name an alias). */
    fun find(id: String): AppEntry? = all.firstOrNull { it.id == id }
        ?: id.substringBefore('/', "").takeIf { it.isNotEmpty() }?.let { name -> all.firstOrNull { it.packageName == name } }

    /** Opens the app, zooming it out of its icon when the icon's place is known. */
    fun launch(app: AppEntry, from: android.view.View? = null, spot: Spot? = null) {
        Haptics.play(context, Buzz.Click)
        val bounds = spot?.rect?.takeIf { !it.isEmpty }
        val options = if (from != null && bounds != null)
            android.app.ActivityOptions.makeScaleUpAnimation(from, bounds.left, bounds.top, bounds.width(), bounds.height()).toBundle() else null
        runCatching { service.startMainActivity(app.component, Process.myUserHandle(), bounds?.let { android.graphics.Rect(it) }, options) }
    }

    /**
     * The app's own quick actions (such as a browser's new incognito tab), as its long-press menu
     * shows them in the Pixel launcher: the fixed ones first, then the ones the app has added, at
     * most five. Only the default home app may read them, so the list is empty otherwise.
     */
    fun shortcuts(app: AppEntry): List<android.content.pm.ShortcutInfo> = runCatching {
        if (!service.hasShortcutHostPermission()) return@runCatching emptyList()
        val query = LauncherApps.ShortcutQuery()
            .setPackage(app.packageName)
            .setActivity(app.component)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        (service.getShortcuts(query, Process.myUserHandle()) ?: emptyList())
            .filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
            .take(5)
    }.getOrDefault(emptyList())

    fun shortcutIcon(shortcut: android.content.pm.ShortcutInfo): ImageBitmap? = runCatching {
        service.getShortcutIconDrawable(shortcut, context.resources.displayMetrics.densityDpi)?.toBitmap(96, 96)?.asImageBitmap()
    }.getOrNull()

    fun open(shortcut: android.content.pm.ShortcutInfo) {
        Haptics.play(context, Buzz.Click)
        runCatching { service.startShortcut(shortcut, null, null) }
    }

    fun info(app: AppEntry) {
        runCatching { service.startAppDetailsActivity(app.component, Process.myUserHandle(), null, null) }
    }

    fun uninstall(app: AppEntry) {
        context.open(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null)))
    }

    /** A first dock: the phone's own dialer, messages, browser and camera. */
    fun suggestedDock(): List<String> {
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        )
        val chosen = intents.mapNotNull { intent ->
            val resolved = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
            all.firstOrNull { it.packageName == resolved }?.id
        }.distinct()
        val settings = context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
        return chosen.ifEmpty { listOfNotNull(all.firstOrNull { it.packageName == settings }?.id) }
    }

    override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()
    override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
    override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
    override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
    override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
}

/** Where an icon sits in its window, so that its app can open from it. */
class Spot { val rect = android.graphics.Rect() }

fun androidx.compose.ui.Modifier.spot(spot: Spot) = this.then(androidx.compose.ui.Modifier.onGloballyPositioned {
    val b = it.boundsInRoot()
    spot.rect.set(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
})
