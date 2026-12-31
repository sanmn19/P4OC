package dev.blazelight.p4oc.core.haptic

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dev.blazelight.p4oc.core.log.AppLog

private const val TAG = "HapticFeedback"
private const val THROTTLE_MS = 2000L

/**
 * Best-effort vibration feedback driven by [VibrationPatterns] envelopes. Honors system vibrate
 * settings (DND/silent). Throttled to avoid double-buzz when multiple completion signals fire.
 */
class HapticFeedback(private val context: Context) {

    @Volatile
    private var lastVibrateMs: Long = 0L

    fun vibrate(
        pattern: VibrationPattern,
        customLevels: List<Int> = VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
        throttle: Boolean = true,
    ) {
        val waveform = VibrationPatterns.toWaveform(
            VibrationPatterns.levelsFor(pattern, customLevels)
        ) ?: return

        val now = System.currentTimeMillis()
        if (throttle && now - lastVibrateMs < THROTTLE_MS) return
        play(waveform, throttle, now)
    }

    fun preview(
        pattern: VibrationPattern,
        customLevels: List<Int> = VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
    ) {
        vibrate(pattern, customLevels, throttle = false)
    }

    private fun play(waveform: VibrationWaveform, throttle: Boolean, now: Long) {
        try {
            val vibrator = resolveVibrator()
            if (vibrator == null || !vibrator.hasVibrator()) return
            if (throttle) lastVibrateMs = now

            // API 26+ always supports amplitude waveforms; amplitude-less devices treat every
            // non-zero amplitude as full strength.
            val effect = VibrationEffect.createWaveform(
                waveform.timingsMs,
                waveform.amplitudes,
                -1,
            )
            vibrator.vibrate(effect)
        } catch (e: Exception) {
            AppLog.w(TAG, "Vibration failed (${e::class.simpleName})")
        }
    }

    private fun resolveVibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
}
