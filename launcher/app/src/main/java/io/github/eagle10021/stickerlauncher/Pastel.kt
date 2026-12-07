package io.github.eagle10021.stickerlauncher

import android.app.WallpaperManager
import android.content.Context
import androidx.core.graphics.ColorUtils

/**
 * The wallpaper's own main colours, softened into pastels, with a deep ink of the main hue for
 * lines and text. Android's Material You palette is used instead when this is switched off or the
 * wallpaper reports no colours.
 */
data class Pastels(val paper: Int, val accent: Int, val soft: Int, val warm: Int, val ink: Int, val iconBack: Int, val iconFront: Int)

object Pastel {
    fun enabled(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean("wallpaperPastel", true)

    fun read(context: Context): Pastels? {
        if (!enabled(context)) return null
        val colors = runCatching { context.getSystemService(WallpaperManager::class.java).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull() ?: return null
        val main = colors.primaryColor.toArgb()
        // A missing second or third colour is taken from the main one, turned round the colour wheel.
        val second = colors.secondaryColor?.toArgb() ?: turn(main, 35f)
        val third = colors.tertiaryColor?.toArgb() ?: turn(main, -35f)
        return Pastels(
            // Paper is a soft tint between the first two colours rather than white.
            paper = tone(ColorUtils.blendARGB(main, second, 0.35f), 0.55f, 0.885f), accent = tone(main, 0.6f, 0.86f), soft = tone(third, 0.5f, 0.9f), warm = tone(second, 0.6f, 0.86f),
            ink = tone(main, 0.45f, 0.2f), iconBack = tone(main, 0.6f, 0.88f), iconFront = tone(main, 0.5f, 0.3f),
        )
    }

    /** The colour's hue at a chosen saturation and lightness; greys stay nearly grey. */
    private fun tone(color: Int, saturation: Float, lightness: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = minOf(saturation, hsl[1] * 2.2f)
        hsl[2] = lightness
        return ColorUtils.HSLToColor(hsl)
    }

    private fun turn(color: Int, degrees: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[0] = (hsl[0] + degrees + 360f) % 360f
        return ColorUtils.HSLToColor(hsl)
    }
}
