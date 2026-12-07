package io.github.eagle10021.stickerlauncher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.ColorUtils
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Whether the top of the wallpaper is light or dark, so that text over it can be black or white.
 * The average brightness of the top quarter of the screen is used when Android lets the launcher read the wallpaper;
 * otherwise the wallpaper's colour palette is weighed by how much of the picture each colour covers.
 */
object WallpaperTone {
    private var cachedId = -1
    private var cachedReading = false
    private var cachedLight = false

    /** Whether the launcher may read the wallpaper picture: Android calls the permission for it All files access. */
    fun canRead() = android.os.Environment.isExternalStorageManager()

    /** True when dark text suits the top of the wallpaper. `ink` is the user's choice: auto, dark or light. */
    fun light(context: Context, ink: String = "auto"): Boolean {
        if (ink == "dark") return true
        if (ink == "light") return false
        val manager = context.getSystemService(WallpaperManager::class.java)
        val id = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val reading = canRead()
        if (id == cachedId && reading == cachedReading) return cachedLight
        val answer = (if (reading) topQuarter(context, manager) else null) ?: palette(manager)
        cachedId = id
        cachedReading = reading
        cachedLight = answer
        return answer
    }

    /** Average brightness of the top quarter of the screen as the wallpaper fills it; null when the wallpaper cannot be read. */
    private fun topQuarter(context: Context, manager: WallpaperManager): Boolean? {
        val drawable = runCatching { manager.drawable }.getOrNull() ?: return null
        val metrics = context.resources.displayMetrics
        val w = 96
        val h = (w * metrics.heightPixels.toFloat() / metrics.widthPixels).roundToInt().coerceAtLeast(w)
        val iw = max(drawable.intrinsicWidth, 1); val ih = max(drawable.intrinsicHeight, 1)
        // Centre-cropped, the way the wallpaper fills the screen.
        val scale = max(w.toFloat() / iw, h.toFloat() / ih)
        val dw = (iw * scale).roundToInt(); val dh = (ih * scale).roundToInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawable.setBounds((w - dw) / 2, (h - dh) / 2, (w - dw) / 2 + dw, (h - dh) / 2 + dh)
        drawable.draw(Canvas(bitmap))
        var sum = 0.0; var count = 0
        for (y in 0 until h / 4) for (x in 0 until w) { sum += ColorUtils.calculateLuminance(bitmap.getPixel(x, y)); count++ }
        bitmap.recycle()
        return if (count == 0) null else sum / count > 0.5
    }

    private fun palette(manager: WallpaperManager): Boolean {
        val colors = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull() ?: return false
        // The main colour counts most; the others only when the wallpaper has them.
        val weighted = listOfNotNull(colors.primaryColor to 0.5, colors.secondaryColor?.let { it to 0.3 }, colors.tertiaryColor?.let { it to 0.2 })
        val total = weighted.sumOf { it.second }
        return weighted.sumOf { ColorUtils.calculateLuminance(it.first.toArgb()) * it.second } / total > 0.5
    }
}
