package com.ismeetpandey.droidpad.wifi

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.ismeetpandey.droidpad.hid.RumbleFeedback
import kotlin.math.max

/**
 * Translates Xbox 360 large/small rumble motor intensities (`0..255`) into Android `Vibrator`
 * 120 ms amplitude pulses, cancelling immediately on `(0, 0)`.
 */
class RumbleController(context: Context) {

    companion object {
        private const val RUMBLE_DURATION_MS = 120L
        private const val MIN_RETRIGGER_INTERVAL_MS = 55L
    }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    private val lock = Any()

    private var lastVibrateMs = 0L
    private var isVibrating = false

    fun applyRumble(feedback: RumbleFeedback, enabled: Boolean) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        synchronized(lock) {
            if (!enabled) {
                stopLocked()
                return
            }
            if (feedback.largeMotor <= 0 && feedback.smallMotor <= 0) {
                stopLocked()
                return
            }
            val combined = max(feedback.largeMotor, (feedback.smallMotor * 0.75f).toInt()).coerceIn(0, 255)
            if (combined <= 4) {
                stopLocked()
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastVibrateMs < MIN_RETRIGGER_INTERVAL_MS) return
            lastVibrateMs = now
            val amplitude = combined.coerceIn(1, 255)
            runCatching {
                isVibrating = true
                vib.vibrate(VibrationEffect.createOneShot(RUMBLE_DURATION_MS, amplitude))
            }.onFailure {
                isVibrating = false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        lastVibrateMs = 0L
        if (!isVibrating) return
        isVibrating = false
        runCatching { vibrator?.cancel() }
    }
}
