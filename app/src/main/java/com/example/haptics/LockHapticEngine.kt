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
    val patternLabelZh: String,
    val frequencyHz: Int
) {
    COLD("低頻鬆動・遠離鎖點", "單拍慢震（—）", 16),
    WARM("中頻阻力・接近正解", "雙拍阻力（• •）", 44),
    SWEET_SPOT("高頻共鳴・鎖點咬合", "三連心跳（• • • —）", 96),
    NEUTRAL_EXAM("基準刻度・盲測無提示", "固定單拍（•）", 24)
}

enum class HapticTestSample(
    val title: String,
    val subtitle: String,
    val hzTag: String
) {
    COLD("遠離答案", "鬆動低頻", "16 Hz"),
    WARM("接近答案", "阻力中頻", "44 Hz"),
    SWEET_SPOT("咬合正解", "密集高頻", "96 Hz"),
    PULSE_SWEET("節奏暗號", "三連心跳", "88 Hz"),
    UNLOCK("開鎖成功", "三段解鎖", "PASS"),
    JAM("選錯卡鎖", "重沉雙震", "JAM")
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
    private var activeContinuousKey: String? = null

    fun hasHardwareVibrator(): Boolean = vibrator?.hasVibrator() == true

    fun computeProximity(currentAngleDeg: Float, targetAngleDeg: Float): Float {
        val normalizedCurrent = ((currentAngleDeg % 360f) + 360f) % 360f
        val normalizedTarget = ((targetAngleDeg % 360f) + 360f) % 360f
        var diff = abs(normalizedCurrent - normalizedTarget)
        if (diff > 180f) diff = 360f - diff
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
        return when (hintMode) {
            HapticHintMode.EXAM_CHALLENGE -> 24
            HapticHintMode.PULSE_PATTERN -> when {
                proximity >= 0.86f -> 88
                proximity >= 0.48f -> 38
                else -> 12
            }
            HapticHintMode.FREQUENCY_GUIDE -> (14 + (proximity * proximity * 84f))
                .roundToInt()
                .coerceIn(14, 98)
        }
    }

    /**
     * Sustains a looping multi-frequency waveform while the user stays on an unsolved stage
     * with continuous vibration enabled. Dynamically shifts frequency/rhythm as proximity changes.
     */
    fun startOrUpdateContinuousVibration(
        proximity: Float,
        hintMode: HapticHintMode,
        enabled: Boolean,
        continuousEnabled: Boolean
    ) {
        if (!enabled || !continuousEnabled || hintMode == HapticHintMode.EXAM_CHALLENGE) {
            stopContinuousVibration()
            return
        }
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        val tier = resolveTier(proximity, hintMode)
        val key = "${hintMode.name}:${tier.name}"
        if (activeContinuousKey == key) return
        activeContinuousKey = key

        when (hintMode) {
            HapticHintMode.FREQUENCY_GUIDE -> when (tier) {
                ResonanceTier.SWEET_SPOT -> vibrateWaveform(
                    // Sustained high-frequency tight resonance buzz (~96 Hz tactile shimmer)
                    v = v,
                    timings = longArrayOf(0, 14, 14),
                    amplitudes = intArrayOf(0, 220, 0),
                    repeatIndex = 0
                )
                ResonanceTier.WARM -> vibrateWaveform(
                    // Sustained medium-frequency mechanical pulse (~44 Hz)
                    v = v,
                    timings = longArrayOf(0, 16, 52),
                    amplitudes = intArrayOf(0, 138, 0),
                    repeatIndex = 0
                )
                else -> vibrateWaveform(
                    // Sustained slow low-frequency loose thump (~16 Hz)
                    v = v,
                    timings = longArrayOf(0, 14, 165),
                    amplitudes = intArrayOf(0, 62, 0),
                    repeatIndex = 0
                )
            }

            HapticHintMode.PULSE_PATTERN -> when (tier) {
                ResonanceTier.SWEET_SPOT -> vibrateWaveform(
                    // Repeating triple heartbeat + latch (• • • —  pause)
                    v = v,
                    timings = longArrayOf(0, 14, 24, 14, 24, 14, 24, 46, 180),
                    amplitudes = intArrayOf(0, 195, 0, 215, 0, 240, 0, 255, 0),
                    repeatIndex = 0
                )
                ResonanceTier.WARM -> vibrateWaveform(
                    // Repeating double pulse (• •  pause)
                    v = v,
                    timings = longArrayOf(0, 18, 42, 18, 240),
                    amplitudes = intArrayOf(0, 145, 0, 160, 0),
                    repeatIndex = 0
                )
                else -> vibrateWaveform(
                    // Repeating single slow pulse (—  long pause)
                    v = v,
                    timings = longArrayOf(0, 34, 340),
                    amplitudes = intArrayOf(0, 78, 0),
                    repeatIndex = 0
                )
            }

            HapticHintMode.EXAM_CHALLENGE -> stopContinuousVibration()
        }
    }

    fun stopContinuousVibration() {
        if (activeContinuousKey == null) return
        activeContinuousKey = null
        try {
            vibrator?.cancel()
        } catch (_: SecurityException) {
            // Gracefully ignore
        }
    }

    /**
     * Fires when the dial slides onto an option notch.
     * Distinct frequencies (FREQUENCY_GUIDE) or rhythmic patterns (PULSE_PATTERN) convey distance to the right answer.
     */
    fun playOptionNotchVibration(
        proximity: Float,
        hintMode: HapticHintMode,
        enabled: Boolean
    ) {
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        activeContinuousKey = null

        val tier = resolveTier(proximity, hintMode)
        when (hintMode) {
            HapticHintMode.FREQUENCY_GUIDE -> when (tier) {
                ResonanceTier.SWEET_SPOT -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 10, 8, 12, 8, 14, 8, 16, 8, 14),
                    amplitudes = intArrayOf(0, 205, 0, 235, 0, 255, 0, 245, 0, 215)
                )
                ResonanceTier.WARM -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 15, 22, 15, 22, 14),
                    amplitudes = intArrayOf(0, 130, 0, 150, 0, 125)
                )
                else -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 14, 56, 12),
                    amplitudes = intArrayOf(0, 62, 0, 48)
                )
            }

            HapticHintMode.PULSE_PATTERN -> when (tier) {
                ResonanceTier.SWEET_SPOT -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 14, 24, 14, 24, 14, 24, 48),
                    amplitudes = intArrayOf(0, 195, 0, 215, 0, 240, 0, 255)
                )
                ResonanceTier.WARM -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 18, 42, 18),
                    amplitudes = intArrayOf(0, 145, 0, 160)
                )
                else -> vibrateWaveform(
                    v = v,
                    timings = longArrayOf(0, 36),
                    amplitudes = intArrayOf(0, 82)
                )
            }

            HapticHintMode.EXAM_CHALLENGE -> vibrateWaveform(
                v = v,
                timings = longArrayOf(0, 14),
                amplitudes = intArrayOf(0, 110)
            )
        }
    }

    /**
     * Subtle continuous gear clicks while turning the wheel between notches.
     * Speed & strength tighten dynamically as the dial approaches the correct option.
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
            (72L - (proximity * 48f).toLong()).coerceIn(22L, 72L)
        }
        if (now - lastMicroTickTimeMs < minIntervalMs) return
        lastMicroTickTimeMs = now

        val amp = if (hintMode == HapticHintMode.EXAM_CHALLENGE) {
            75
        } else {
            (42 + (proximity * 185f)).roundToInt().coerceIn(42, 230)
        }
        val durationMs = if (hintMode != HapticHintMode.EXAM_CHALLENGE && proximity >= 0.8f) 12L else 8L
        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, durationMs),
            amplitudes = intArrayOf(0, amp)
        )
    }

    /**
     * Rising 3-stage deadbolt latch release on correct answer unlock.
     */
    fun playUnlockSuccess(enabled: Boolean) {
        stopContinuousVibration()
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, 16, 26, 22, 22, 62),
            amplitudes = intArrayOf(0, 155, 0, 220, 0, 255)
        )
    }

    /**
     * Heavy jammed pin double thud on wrong answer.
     */
    fun playLockJam(enabled: Boolean) {
        stopContinuousVibration()
        if (!enabled) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        vibrateWaveform(
            v = v,
            timings = longArrayOf(0, 48, 56, 64),
            amplitudes = intArrayOf(0, 195, 0, 165)
        )
    }

    /**
     * Direct sample trigger for the in-app Haptic Test Lab.
     */
    fun playTestSample(sample: HapticTestSample) {
        stopContinuousVibration()
        when (sample) {
            HapticTestSample.COLD -> playOptionNotchVibration(0.0f, HapticHintMode.FREQUENCY_GUIDE, true)
            HapticTestSample.WARM -> playOptionNotchVibration(0.6f, HapticHintMode.FREQUENCY_GUIDE, true)
            HapticTestSample.SWEET_SPOT -> playOptionNotchVibration(1.0f, HapticHintMode.FREQUENCY_GUIDE, true)
            HapticTestSample.PULSE_SWEET -> playOptionNotchVibration(1.0f, HapticHintMode.PULSE_PATTERN, true)
            HapticTestSample.UNLOCK -> playUnlockSuccess(true)
            HapticTestSample.JAM -> playLockJam(true)
        }
    }

    private fun vibrateWaveform(
        v: Vibrator,
        timings: LongArray,
        amplitudes: IntArray,
        repeatIndex: Int = -1
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (v.hasAmplitudeControl()) {
                    VibrationEffect.createWaveform(timings, amplitudes, repeatIndex)
                } else {
                    VibrationEffect.createWaveform(timings, repeatIndex)
                }
                v.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(timings, repeatIndex)
            }
        } catch (_: SecurityException) {
            // Gracefully ignore if device restricts vibration
        }
    }
}
