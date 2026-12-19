package com.example.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.data.HapticHintMode
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ResonanceTier(
    val labelZh: String,
    val frequencyHz: Int
) {
    COLD("低頻鬆動", 16),
    WARM("中頻阻力", 44),
    SWEET_SPOT("高頻共鳴・鎖點咬合", 96),
    NEUTRAL_EXAM("基準刻度・盲測", 24)
}

class LockHapticEngine(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private var lastMicroTickTimeMs: Long = 0L

    fun computeProximity(currentAngleDeg: Float, targetAngleDeg: Float): Float {
        val normalizedCurrent = ((currentAngleDeg % 360f) + 360f) % 360f
        val normalizedTarget = ((targetAngleDeg % 360f) + 360f) % 360f
        var diff = abs(normalizedCurrent - normalizedTarget)
        if (diff > 180f) diff = 360f - diff
        // 0 deg diff -> 1.0 proximity, 180 deg diff -> 0.0 proximity
        return (1f - (diff / 180f)).coerceIn(0f, 1f)
    }

    fun resolveTier(proximity: Float, hintMode: HapticHintMode): ResonanceTier {
        if (hintMode == HapticHintMode.EXAM_CHALLENGE) {
            return ResonanceTier.NEUTRAL_EXAM
        }
        return when {
            proximity >= 0.86f -> ResonanceTier.SWEET_SPOT
            proximity >= 0.48f -> ResonanceTier.WARM
            else -> ResonanceTier.COLD
        }
    }

    fun estimatedFrequencyHz(proximity: Float, hintMode: HapticHintMode): Int {
        if (hintMode == HapticHintMode.EXAM_CHALLENGE) return 24
        return (14 + (proximity * proximity * 84f)).roundToInt().coerceIn(14, 98)
    }

    /**
     * Fires when the dial slides onto an option notch.
     * Each resonance tier produces a genuinely distinct vibration frequency & pulse density.
     */
    fun playOptionNotchVibration(
        proximity: Float,
        hintMode: HapticHintMode,
        enabled: Boolean
    ) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        val tier = resolveTier(proximity, hintMode)
        when (tier) {
            ResonanceTier.SWEET_SPOT -> {
                // High-frequency dense mechanical catch (~96 Hz rapid pulse burst)
                vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 10, 9, 12, 9, 14, 9, 16),
                    amplitudes = intArrayOf(0, 200, 0, 235, 0, 255, 0, 220)
                )
            }
            ResonanceTier.WARM -> {
                // Medium-frequency tension clicks (~44 Hz rhythmic resistance)
                vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 14, 24, 14, 24, 12),
                    amplitudes = intArrayOf(0, 125, 0, 145, 0, 115)
                )
            }
            ResonanceTier.COLD -> {
                // Low-frequency sparse loose tick (~16 Hz hollow click)
                vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 12, 54, 10),
                    amplitudes = intArrayOf(0, 55, 0, 42)
                )
            }
            ResonanceTier.NEUTRAL_EXAM -> {
                // Uniform clean mechanical detent without revealing answer
                vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 14),
                    amplitudes = intArrayOf(0, 110)
                )
            }
        }
    }

    /**
     * Fires subtle continuous gear ticks while dragging across intermediate degrees.
     * Pulse spacing & strength tighten as the user approaches the sweet spot.
     */
    fun playMicroDetent(
        proximity: Float,
        hintMode: HapticHintMode,
        enabled: Boolean
    ) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        val now = System.currentTimeMillis()
        val minIntervalMs = if (hintMode == HapticHintMode.EXAM_CHALLENGE) {
            55L
        } else {
            // Higher proximity -> faster tick rate (higher perceived frequency!)
            (72L - (proximity * 46f).toLong()).coerceIn(24L, 72L)
        }
        if (now - lastMicroTickTimeMs < minIntervalMs) return
        lastMicroTickTimeMs = now

        val amp = if (hintMode == HapticHintMode.EXAM_CHALLENGE) {
            75
        } else {
            (40 + (proximity * 175f)).roundToInt().coerceIn(40, 225)
        }
        val durationMs = if (hintMode == HapticHintMode.FREQUENCY_GUIDE && proximity >= 0.8f) 12L else 8L
        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, durationMs),
            amplitudes = intArrayOf(0, amp)
        )
    }

    /**
     * Mechanical deadbolt release sequence on correct grammar unlock!
     */
    fun playUnlockSuccess(enabled: Boolean) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, 16, 26, 22, 24, 58),
            amplitudes = intArrayOf(0, 155, 0, 215, 0, 255)
        )
    }

    /**
     * Heavy jammed pin double thud on incorrect grammar confirmation.
     */
    fun playLockJam(enabled: Boolean) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, 44, 52, 54),
            amplitudes = intArrayOf(0, 185, 0, 150)
        )
    }

    private fun vibrateWaveform(
        v: Vibrator,
        timings: LongArray,
        amplitudes: IntArray
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (v.hasAmplitudeControl()) {
                    VibrationEffect.createWaveform(timings, amplitudes, -1)
                } else {
                    VibrationEffect.createWaveform(timings, -1)
                }
                v.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(timings, -1)
            }
        } catch (_: SecurityException) {
            // Gracefully ignore if device restricts vibration
        }
    }
}
