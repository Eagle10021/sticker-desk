package io.github.eagle10021.stickerlauncher.capsule

import android.content.Context
import android.content.SharedPreferences
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.WindowManager

/**
 * Where the camera is, in screen pixels. The hole is what the capsule grows out of and shrinks
 * back into; width, height and top describe the compact pill that surrounds it.
 */
data class Camera(
    val centreX: Float,
    val centreY: Float,
    val holeWidth: Float,
    val holeHeight: Float,
    val height: Int,
    val screenWidth: Int,
) {
    val top: Int get() = (centreY - height / 2f).toInt().coerceAtLeast(0)
    val width: Int get() = holeWidth.toInt()

    /** The capsule at rest: exactly the hole, so that it cannot be told apart from the camera. */
    fun hole() = Box(centreX, centreY - holeHeight / 2f, holeWidth, holeHeight, minOf(holeWidth, holeHeight) / 2f)

    companion object {
        /** True on screens without a camera hole, such as tablets: the capsule then floats as an island. */
        fun floating(context: Context): Boolean =
            context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.cutout?.boundingRectTop?.isEmpty != false

        /** Reads the cutout, then applies the corrections made in the settings. */
        fun read(context: Context, prefs: SharedPreferences): Camera {
            val density = context.resources.displayMetrics.density
            val windows = context.getSystemService(WindowManager::class.java)
            val screen = windows.maximumWindowMetrics.bounds.width()
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val cutout = display?.cutout
            val box = cutout?.boundingRectTop?.takeIf { !it.isEmpty }
            val outline = RectF()
            if (cutout == null || box == null) {
                // No cutout reported: a small round spot in the middle of the status bar.
                outline.set(screen / 2f - 10 * density, 8 * density, screen / 2f + 10 * density, 28 * density)
            } else {
                // The outline traces the hole itself; the box around it is padded and reaches the screen edge.
                cutout.cutoutPath?.computeBounds(outline, true)
                // A path can also describe other cutouts, so it counts only when it lies inside the top box.
                if (outline.isEmpty || outline.top >= box.bottom || outline.width() > box.width() + 1) {
                    val size = minOf(box.width(), box.height()).toFloat()
                    outline.set(box.exactCenterX() - size / 2f, box.bottom - size, box.exactCenterX() + size / 2f, box.bottom.toFloat())
                }
            }
            val shiftX = prefs.getInt("capsuleShiftX", 0) * density
            val shiftY = prefs.getInt("capsuleNudge", 0) * density
            val wider = prefs.getInt("capsuleWidth", 0) * density
            val taller = prefs.getInt("capsuleHeight", 0) * density
            val holeWidth = (outline.width() + wider).coerceAtLeast(12 * density)
            val height = maxOf(24 * density, outline.height() + 6 * density) + taller
            return Camera(
                outline.centerX() + shiftX, outline.centerY() + shiftY, holeWidth,
                (outline.height() + minOf(0f, taller)).coerceAtLeast(12 * density), height.toInt().coerceAtLeast((20 * density).toInt()), screen,
            )
        }
    }
}
