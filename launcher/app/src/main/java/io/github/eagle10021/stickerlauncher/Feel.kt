package io.github.eagle10021.stickerlauncher

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** How much the launcher moves, from Settings → Taps and feel. */
data class Feel(
    val haptics: Int = 2,          // 0 off, 1 light, 2 full
    val popIn: Boolean = true,
    val squish: Boolean = true,
    val wobble: Boolean = true,
    val flip: Boolean = true,
)

val LocalFeel = staticCompositionLocalOf { Feel() }

enum class Buzz { Tick, Click, Heavy, Confirm }

/**
 * Vibration tuned for the Pixel's linear (AC-driven) motor: the system's haptic primitives are
 * short, crisp pulses at the motor's resonance, and each is scaled by the strength setting.
 * Phones without primitives get a short pulse at a matching amplitude instead. Strength runs to 200 %:
 * above 100 % every buzz becomes a longer full-power pulse.
 */
object Haptics {
    private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun play(context: Context, kind: Buzz) {
        val prefs = prefs(context)
        val level = when (prefs.getString("haptics", "full")) { "off" -> 0; "light" -> 1; else -> 2 }
        if (level == 0 || (kind == Buzz.Tick && level < 2)) return
        val strength = prefs.getInt("hapticStrength", 80) / 100f
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        if (!vibrator.hasVibrator()) return
        val (primitive, scale) = when (kind) {
            Buzz.Tick -> VibrationEffect.Composition.PRIMITIVE_TICK to minOf(1f, strength * 0.9f)
            Buzz.Click -> VibrationEffect.Composition.PRIMITIVE_CLICK to strength
            Buzz.Heavy -> VibrationEffect.Composition.PRIMITIVE_THUD to strength
            Buzz.Confirm -> VibrationEffect.Composition.PRIMITIVE_CLICK to strength
        }
        val usable = if (vibrator.areAllPrimitivesSupported(primitive)) primitive
            else if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)) VibrationEffect.Composition.PRIMITIVE_CLICK else -1
        // Past 100 % the short system clicks are at their limit, so a boosted buzz is a longer pulse
        // at the motor's full amplitude, growing with the setting up to 200 %.
        val boost = (strength - 1f).coerceIn(0f, 1f)
        val full = if (vibrator.hasAmplitudeControl()) 255 else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = if (boost > 0f) {
            val millis = when (kind) { Buzz.Tick -> 10f + 8f * boost; Buzz.Click -> 16f + 14f * boost; Buzz.Heavy -> 28f + 22f * boost; Buzz.Confirm -> 18f + 12f * boost }.toLong()
            if (kind == Buzz.Confirm) VibrationEffect.createWaveform(longArrayOf(0, millis, 60, millis / 2),
                intArrayOf(0, full, 0, if (full == 255) 170 else full), -1)
            else VibrationEffect.createOneShot(millis, full)
        } else if (usable >= 0) {
            val composition = VibrationEffect.startComposition().addPrimitive(usable, scale.coerceIn(0.05f, 1f))
            // A confirm is a firm click followed by a light one.
            if (kind == Buzz.Confirm) composition.addPrimitive(usable, (scale * 0.5f).coerceIn(0.05f, 1f), 70)
            composition.compose()
        } else {
            val millis = when (kind) { Buzz.Tick -> 8L; Buzz.Click -> 14L; Buzz.Heavy -> 28L; Buzz.Confirm -> 18L }
            VibrationEffect.createOneShot(millis, if (vibrator.hasAmplitudeControl()) (strength * 255).toInt().coerceIn(1, 255) else full)
        }
        runCatching { vibrator.vibrate(effect) }
    }
}

@Composable
fun rememberBuzz(): (Buzz) -> Unit {
    val context = LocalContext.current
    return remember(context) { { kind: Buzz -> Haptics.play(context, kind) } }
}
