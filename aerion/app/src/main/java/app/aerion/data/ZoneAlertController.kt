package app.aerion.data

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Cooldown-guarded audio/haptic cues when heart rate leaves the configured target zone.
 */
class ZoneAlertController(private val context: Context) {
    private var lastAlertMs = 0L
    private var lastZone = Zone.TARGET
    private var toneGenerator: ToneGenerator? = null

    enum class Zone { BELOW, TARGET, ABOVE }

    fun onHeartRate(
        bpm: Int,
        targetLow: Int,
        targetHigh: Int,
        soundEnabled: Boolean,
        hapticEnabled: Boolean
    ) {
        val zone = when {
            bpm < targetLow -> Zone.BELOW
            bpm > targetHigh -> Zone.ABOVE
            else -> Zone.TARGET
        }
        val now = System.currentTimeMillis()
        if (zone != Zone.TARGET && (zone != lastZone || now - lastAlertMs >= COOLDOWN_MS)) {
            lastAlertMs = now
            if (hapticEnabled) buzz(if (zone == Zone.ABOVE) 2 else 1)
            if (soundEnabled) beep(if (zone == Zone.ABOVE) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP)
        }
        lastZone = zone
    }

    fun reset() {
        lastAlertMs = 0L
        lastZone = Zone.TARGET
    }

    private fun buzz(pulses: Int) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        val pattern = if (pulses == 2) longArrayOf(0, 120, 80, 120) else longArrayOf(0, 120)
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    private fun beep(toneType: Int) {
        try {
            val tg = toneGenerator ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
                .also { toneGenerator = it }
            tg.startTone(toneType, 160)
        } catch (_: Exception) {
            release()
        }
    }

    fun release() {
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null
    }

    companion object {
        private const val COOLDOWN_MS = 20_000L
    }
}
