package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.GrammarOption
import com.example.data.HapticHintMode
import com.example.haptics.LockHapticEngine
import com.example.haptics.ResonanceTier
import com.example.ui.LockFeedbackState
import com.example.ui.theme.LocalKagiColors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * Interactive mechanical Japanese lockpicking rotary dial + option slide track.
 * Supports:
 * 1) Circular finger drag directly around the brass tumbler wheel
 * 2) Horizontal drag / swipe or tap across the 4 grammar options
 * Fires multi-frequency haptic feedback based on angular proximity to the correct grammar option.
 */
@Composable
fun LockpickDialSection(
    stageKey: String,
    options: List<GrammarOption>,
    correctOptionIndex: Int,
    selectedOptionIndex: Int,
    lockFeedback: LockFeedbackState,
    hapticEnabled: Boolean,
    continuousVibrationEnabled: Boolean,
    hintMode: HapticHintMode,
    hapticEngine: LockHapticEngine,
    onOptionChanged: (Int) -> Unit,
    onUnlockPressed: () -> Unit,
    modifier: Modifier = Modifier,
    maxDialSizeDp: Dp = 296.dp,
    compactLayout: Boolean = false
) {
    val kagiColors = LocalKagiColors.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var isScreenResumed by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner, hapticEngine) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isScreenResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isScreenResumed = false
                    hapticEngine.stopContinuousVibration()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            hapticEngine.stopContinuousVibration()
        }
    }

    val targetAngleDeg = (correctOptionIndex * 90f)
    val dialAngle = remember(stageKey) { Animatable(selectedOptionIndex * 90f) }
    val shakeOffsetX = remember { Animatable(0f) }
    var lastMicroTickBucket by remember(stageKey) { mutableIntStateOf(0) }
    var lastNotchIndex by remember(stageKey) { mutableIntStateOf(selectedOptionIndex) }

    // Keep latest parameters available inside pointerInput without restarting gesture detector
    val latestHapticEnabled by rememberUpdatedState(hapticEnabled)
    val latestContinuousEnabled by rememberUpdatedState(continuousVibrationEnabled)
    val latestHintMode by rememberUpdatedState(hintMode)
    val latestTargetAngle by rememberUpdatedState(targetAngleDeg)
    val latestLockFeedback by rememberUpdatedState(lockFeedback)
    val latestOnOptionChanged by rememberUpdatedState(onOptionChanged)

    // Sync animatable dial angle if selectedOptionIndex changes externally (e.g., tap on track)
    LaunchedEffect(selectedOptionIndex, stageKey) {
        val currentMod = ((dialAngle.value % 360f) + 360f) % 360f
        val desired = selectedOptionIndex * 90f
        var diff = desired - currentMod
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        if (kotlin.math.abs(diff) > 1f) {
            dialAngle.animateTo(
                targetValue = dialAngle.value + diff,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    // Shake cylinder briefly when jammed
    LaunchedEffect(lockFeedback) {
        if (lockFeedback == LockFeedbackState.JAMMED) {
            listOf(-14f, 14f, -10f, 10f, -5f, 0f).forEach { target ->
                shakeOffsetX.animateTo(target, tween(42))
            }
        }
    }

    val currentProximity = hapticEngine.computeProximity(dialAngle.value, targetAngleDeg)
    val activeTier = hapticEngine.resolveTier(currentProximity, hintMode)
    val liveFrequencyHz = hapticEngine.estimatedFrequencyHz(currentProximity, hintMode)

    // Drive continuous looping vibration smoothly whenever enabled & unsolved in foreground
    LaunchedEffect(
        isScreenResumed,
        hapticEnabled,
        continuousVibrationEnabled,
        hintMode,
        activeTier,
        lockFeedback,
        stageKey
    ) {
        if (!isScreenResumed || !hapticEnabled || !continuousVibrationEnabled || lockFeedback == LockFeedbackState.UNLOCKED) {
            hapticEngine.stopContinuousVibration()
            return@LaunchedEffect
        }
        if (lockFeedback == LockFeedbackState.JAMMED) {
            // Let the wrong-answer jam double-thud finish before resuming continuous vibration
            delay(320L)
        }
        hapticEngine.startOrUpdateContinuousVibration(
            proximity = currentProximity,
            hintMode = hintMode,
            enabled = hapticEnabled,
            continuousEnabled = continuousVibrationEnabled
        )
    }

    val accentColor by animateColorAsState(
        targetValue = when {
            lockFeedback == LockFeedbackState.UNLOCKED -> kagiColors.jade
            lockFeedback == LockFeedbackState.JAMMED -> kagiColors.vermilion
            hintMode == HapticHintMode.EXAM_CHALLENGE -> kagiColors.brass
            activeTier == ResonanceTier.SWEET_SPOT -> kagiColors.jade
            activeTier == ResonanceTier.WARM -> kagiColors.brassBright
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(220),
        label = "resonanceAccent"
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Live Vibration Frequency Oscilloscope Strip
        FrequencyTelemetryBar(
            tier = activeTier,
            hintMode = hintMode,
            frequencyHz = liveFrequencyHz,
            proximity = if (hintMode == HapticHintMode.EXAM_CHALLENGE) 0.35f else currentProximity,
            accentColor = accentColor,
            hapticEnabled = hapticEnabled,
            continuousVibrationEnabled = continuousVibrationEnabled && hintMode != HapticHintMode.EXAM_CHALLENGE,
            unlocked = lockFeedback == LockFeedbackState.UNLOCKED,
            compactLayout = compactLayout
        )

        Spacer(modifier = Modifier.height(if (compactLayout) 6.dp else 10.dp))

        // 2. Tactile Horizontal Option Slide Track (Swipe or Tap to Spin Dial)
        OptionSlideTrack(
            options = options,
            selectedIndex = selectedOptionIndex,
            unlocked = lockFeedback == LockFeedbackState.UNLOCKED,
            accentColor = accentColor,
            compactLayout = compactLayout,
            onSelectIndex = { newIdx ->
                if (lockFeedback != LockFeedbackState.UNLOCKED && newIdx != selectedOptionIndex) {
                    lastNotchIndex = newIdx
                    latestOnOptionChanged(newIdx)
                    val notchProx = hapticEngine.computeProximity(newIdx * 90f, latestTargetAngle)
                    if (!latestContinuousEnabled || latestHintMode == HapticHintMode.EXAM_CHALLENGE) {
                        hapticEngine.playOptionNotchVibration(
                            proximity = notchProx,
                            hintMode = latestHintMode,
                            enabled = latestHapticEnabled
                        )
                    }
                }
            }
        )

        Spacer(modifier = Modifier.height(if (compactLayout) 8.dp else 14.dp))

        // 3. Precision Brass Rotary Lockpick Dial (Proportionally scaled to available viewport)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(shakeOffsetX.value.roundToInt(), 0) },
            contentAlignment = Alignment.Center
        ) {
            val dialSizeDp = minOf(maxWidth, maxDialSizeDp)
            val dialScale = (dialSizeDp.value / 296f).coerceIn(0.68f, 1.0f)
            val dialRadiusFraction = 0.365f
            val dialSurface = kagiColors.dialRingSurface
            val dialOutline = kagiColors.dialNotchLine
            val brass = kagiColors.brass
            val brassBright = kagiColors.brassBright
            val vermilion = kagiColors.vermilion
            val jade = kagiColors.jade
            val bgCircle = MaterialTheme.colorScheme.background

            var dragPrevAngleDeg by remember { mutableFloatStateOf(0f) }

            Box(
                modifier = Modifier
                    .size(dialSizeDp)
                    .testTag("lockpick_rotary_dial")
                    .pointerInput(stageKey) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                dragPrevAngleDeg = (atan2(offset.y - cy, offset.x - cx) * 180.0 / PI).toFloat()
                            },
                            onDragEnd = {
                                if (latestLockFeedback == LockFeedbackState.UNLOCKED) return@detectDragGestures
                                val snappedIdx = angleToOptionIndex(dialAngle.value)
                                val currentMod = ((dialAngle.value % 360f) + 360f) % 360f
                                var diff = (snappedIdx * 90f) - currentMod
                                if (diff > 180f) diff -= 360f
                                if (diff < -180f) diff += 360f
                                scope.launch {
                                    dialAngle.animateTo(
                                        targetValue = dialAngle.value + diff,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMedium
                                        )
                                    )
                                }
                                latestOnOptionChanged(snappedIdx)
                                val prox = hapticEngine.computeProximity(snappedIdx * 90f, latestTargetAngle)
                                if (!latestContinuousEnabled || latestHintMode == HapticHintMode.EXAM_CHALLENGE) {
                                    hapticEngine.playOptionNotchVibration(
                                        proximity = prox,
                                        hintMode = latestHintMode,
                                        enabled = latestHapticEnabled
                                    )
                                }
                            },
                            onDrag = { change, _ ->
                                if (latestLockFeedback == LockFeedbackState.UNLOCKED) return@detectDragGestures
                                change.consume()
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val pos = change.position
                                val distFromCenter = kotlin.math.hypot(pos.x - cx, pos.y - cy)
                                if (distFromCenter < size.width * 0.14f) return@detectDragGestures

                                val curAngleDeg = (atan2(pos.y - cy, pos.x - cx) * 180.0 / PI).toFloat()
                                var delta = curAngleDeg - dragPrevAngleDeg
                                if (delta > 180f) delta -= 360f
                                if (delta < -180f) delta += 360f
                                dragPrevAngleDeg = curAngleDeg

                                // Clockwise finger motion rotates wheel clockwise => dialAngle decreases
                                val nextAngle = dialAngle.value - delta
                                scope.launch { dialAngle.snapTo(nextAngle) }

                                val prox = hapticEngine.computeProximity(nextAngle, latestTargetAngle)
                                if (!latestContinuousEnabled || latestHintMode == HapticHintMode.EXAM_CHALLENGE) {
                                    val bucket = (nextAngle / 15f).roundToInt()
                                    if (bucket != lastMicroTickBucket) {
                                        lastMicroTickBucket = bucket
                                        hapticEngine.playMicroDetent(
                                            proximity = prox,
                                            hintMode = latestHintMode,
                                            enabled = latestHapticEnabled
                                        )
                                    }
                                }

                                val hoveredIdx = angleToOptionIndex(nextAngle)
                                if (hoveredIdx != lastNotchIndex) {
                                    lastNotchIndex = hoveredIdx
                                    latestOnOptionChanged(hoveredIdx)
                                    val notchProx = hapticEngine.computeProximity(
                                        hoveredIdx * 90f,
                                        latestTargetAngle
                                    )
                                    if (!latestContinuousEnabled || latestHintMode == HapticHintMode.EXAM_CHALLENGE) {
                                        hapticEngine.playOptionNotchVibration(
                                            proximity = notchProx,
                                            hintMode = latestHintMode,
                                            enabled = latestHapticEnabled
                                        )
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerR = size.minDimension * 0.47f
                    val trackR = size.minDimension * 0.36f
                    val innerR = size.minDimension * 0.22f

                    // Ambient Resonance Halo
                    val haloAlpha = when {
                        lockFeedback == LockFeedbackState.UNLOCKED -> 0.32f
                        hintMode == HapticHintMode.EXAM_CHALLENGE -> 0.10f
                        else -> (0.06f + currentProximity * 0.24f)
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = haloAlpha), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = outerR * 1.12f
                        ),
                        radius = outerR * 1.12f,
                        center = Offset(cx, cy)
                    )

                    // Outer dark housing bevel
                    drawCircle(
                        color = dialSurface,
                        radius = outerR,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = brass.copy(alpha = 0.55f),
                        radius = outerR,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5.dp.toPx())
                    )

                    // 48 rotating precision brass gear ticks
                    for (i in 0 until 48) {
                        val deg = (i * 7.5f) - dialAngle.value - 90f
                        val rad = deg * (PI / 180.0)
                        val isMajor = i % 12 == 0
                        val isMedium = i % 3 == 0
                        val startR = outerR * if (isMajor) 0.85f else if (isMedium) 0.90f else 0.93f
                        val endR = outerR * 0.97f
                        drawLine(
                            color = when {
                                isMajor -> brassBright
                                isMedium -> brass.copy(alpha = 0.65f)
                                else -> dialOutline
                            },
                            start = Offset(
                                cx + (startR * cos(rad)).toFloat(),
                                cy + (startR * sin(rad)).toFloat()
                            ),
                            end = Offset(
                                cx + (endR * cos(rad)).toFloat(),
                                cy + (endR * sin(rad)).toFloat()
                            ),
                            strokeWidth = if (isMajor) 3.dp.toPx() else 1.3.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }

                    // Recessed tumbler track ring
                    drawCircle(
                        color = bgCircle.copy(alpha = 0.72f),
                        radius = trackR,
                        center = Offset(cx, cy),
                        style = Stroke(width = (outerR - innerR) * 0.55f)
                    )

                    // Inner brass mechanical ring
                    drawCircle(
                        color = accentColor.copy(alpha = 0.75f),
                        radius = innerR + 6.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )

                    // Fixed 12-o'clock Vermilion Lock Pin Pointer Triangle
                    val pinTipY = cy - outerR + (16f * dialScale).dp.toPx()
                    val pinBaseY = cy - outerR - (3f * dialScale).dp.toPx()
                    val pinHalfW = (9f * dialScale).dp.toPx()
                    val pointerPath = Path().apply {
                        moveTo(cx, pinTipY)
                        lineTo(cx - pinHalfW, pinBaseY)
                        lineTo(cx + pinHalfW, pinBaseY)
                        close()
                    }
                    drawPath(
                        path = pointerPath,
                        color = if (lockFeedback == LockFeedbackState.UNLOCKED) jade else vermilion
                    )
                }

                // 4 Rotating Grammar Option Medallions positioned around the tumbler ring
                val ringRadiusDp = dialSizeDp * dialRadiusFraction
                val chipMinWidth = (50f * dialScale).dp.coerceAtLeast(42.dp)
                val chipMaxWidth = (dialSizeDp * 0.285f).coerceIn(60.dp, 88.dp)
                val chipHeight = (44f * dialScale).dp.coerceIn(34.dp, 46.dp)
                options.forEachIndexed { idx, option ->
                    val screenDeg = -90f + (idx * 90f) - dialAngle.value
                    val rad = screenDeg * (PI / 180.0)
                    val offsetX = (ringRadiusDp.value * cos(rad)).dp
                    val offsetY = (ringRadiusDp.value * sin(rad)).dp
                    val isSelected = idx == selectedOptionIndex

                    val chipBg by animateColorAsState(
                        targetValue = when {
                            isSelected && lockFeedback == LockFeedbackState.UNLOCKED -> kagiColors.jade
                            isSelected -> kagiColors.brass
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        animationSpec = tween(180),
                        label = "dialOptionBg"
                    )
                    val chipText by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        animationSpec = tween(180),
                        label = "dialOptionText"
                    )

                    Surface(
                        shape = RoundedCornerShape((12f * dialScale).dp.coerceAtLeast(10.dp)),
                        color = chipBg,
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) accentColor else kagiColors.brass.copy(alpha = 0.35f)
                        ),
                        shadowElevation = if (isSelected) 6.dp else 2.dp,
                        modifier = Modifier
                            .offset(x = offsetX, y = offsetY)
                            .widthIn(min = chipMinWidth, max = chipMaxWidth)
                            .height(chipHeight)
                            .testTag("dial_option_$idx")
                            .clickable(enabled = lockFeedback != LockFeedbackState.UNLOCKED) {
                                lastNotchIndex = idx
                                onOptionChanged(idx)
                                val prox = hapticEngine.computeProximity(idx * 90f, targetAngleDeg)
                                if (!continuousVibrationEnabled || hintMode == HapticHintMode.EXAM_CHALLENGE) {
                                    hapticEngine.playOptionNotchVibration(
                                        proximity = prox,
                                        hintMode = hintMode,
                                        enabled = hapticEnabled
                                    )
                                }
                            }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = if (compactLayout) 6.dp else 8.dp)
                        ) {
                            Text(
                                text = option.text,
                                style = if (compactLayout) {
                                    MaterialTheme.typography.labelLarge
                                } else {
                                    MaterialTheme.typography.titleSmall
                                },
                                fontWeight = FontWeight.Bold,
                                color = chipText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // Center Interactive Keyhole Core Button (Unlock Latch, scaled cleanly to dialSizeDp)
                val coreScale by animateFloatAsState(
                    targetValue = if (lockFeedback == LockFeedbackState.UNLOCKED) 1.06f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "coreScale"
                )
                val baseCoreDp = (dialSizeDp * 0.305f).coerceIn(66.dp, 90.dp)
                val coreIconDp = (26f * dialScale).dp.coerceIn(20.dp, 28.dp)
                Surface(
                    onClick = onUnlockPressed,
                    enabled = lockFeedback != LockFeedbackState.UNLOCKED,
                    shape = CircleShape,
                    color = if (lockFeedback == LockFeedbackState.UNLOCKED) {
                        kagiColors.jadeContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(2.5.dp, accentColor),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .size(baseCoreDp * coreScale)
                        .testTag("lock_core_unlock_button")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = if (lockFeedback == LockFeedbackState.UNLOCKED) {
                                Icons.Filled.LockOpen
                            } else {
                                Icons.Filled.Lock
                            },
                            contentDescription = stringResource(R.string.cd_lock_core),
                            tint = accentColor,
                            modifier = Modifier.size(coreIconDp)
                        )
                        Spacer(modifier = Modifier.height(if (compactLayout) 1.dp else 2.dp))
                        Text(
                            text = if (lockFeedback == LockFeedbackState.UNLOCKED) "已解鎖" else "開鎖",
                            style = if (compactLayout) {
                                MaterialTheme.typography.labelMedium
                            } else {
                                MaterialTheme.typography.labelLarge
                            },
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FrequencyTelemetryBar(
    tier: ResonanceTier,
    hintMode: HapticHintMode,
    frequencyHz: Int,
    proximity: Float,
    accentColor: Color,
    hapticEnabled: Boolean,
    continuousVibrationEnabled: Boolean,
    unlocked: Boolean,
    compactLayout: Boolean = false
) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveAnim")
    val animDuration = (620 - (proximity * 420f)).roundToInt().coerceIn(160, 620)
    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = animDuration, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulsePhase"
    )

    val modeTierLabel = when (hintMode) {
        HapticHintMode.PULSE_PATTERN -> tier.patternLabelZh
        else -> tier.labelZh
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("frequency_telemetry_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 12.dp,
                    vertical = if (compactLayout) 7.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Vibration,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (unlocked) {
                            "鎖芯已完全開啟"
                        } else if (!hapticEnabled) {
                            "$modeTierLabel（靜音視覺）"
                        } else if (continuousVibrationEnabled) {
                            "持續共振・$modeTierLabel"
                        } else {
                            modeTierLabel
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!compactLayout) {
                        Text(
                            text = if (continuousVibrationEnabled && hapticEnabled && !unlocked) {
                                "持續震動中：轉動轉盤即可即時感受到頻率升降"
                            } else {
                                "滑動選項條或旋轉轉盤感受震動頻率變化"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Animated Frequency Bars + Hz Readout
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(22.dp)
                ) {
                    val weights = listOf(0.45f, 0.85f, 1.0f, 0.7f, 0.5f)
                    weights.forEachIndexed { idx, baseWeight ->
                        val mod = if (idx % 2 == 0) pulsePhase else 1f - pulsePhase
                        val heightFraction = (0.25f + (proximity * 0.55f + mod * 0.2f) * baseWeight)
                            .coerceIn(0.22f, 1f)
                        Box(
                            modifier = Modifier
                                .width(3.5.dp)
                                .height((20f * heightFraction).dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor)
                        )
                    }
                }
                Text(
                    text = "${frequencyHz}Hz",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
        }
    }
}

@Composable
private fun OptionSlideTrack(
    options: List<GrammarOption>,
    selectedIndex: Int,
    unlocked: Boolean,
    accentColor: Color,
    compactLayout: Boolean = false,
    onSelectIndex: (Int) -> Unit
) {
    val latestOnSelect by rememberUpdatedState(onSelectIndex)
    val latestUnlocked by rememberUpdatedState(unlocked)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("option_slide_track")
            .pointerInput(options.size) {
                detectHorizontalDragGestures { change, _ ->
                    if (latestUnlocked) return@detectHorizontalDragGestures
                    change.consume()
                    val fraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 0.999f)
                    val idx = (fraction * options.size).toInt().coerceIn(0, options.lastIndex)
                    latestOnSelect(idx)
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (compactLayout) 4.dp else 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEachIndexed { idx, opt ->
                val active = idx == selectedIndex
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) accentColor.copy(alpha = 0.22f) else Color.Transparent,
                    border = if (active) BorderStroke(1.5.dp, accentColor) else null,
                    modifier = Modifier
                        .weight(1f)
                        .height(if (compactLayout) 38.dp else 46.dp)
                        .testTag("slide_option_$idx")
                        .clickable(enabled = !unlocked) { onSelectIndex(idx) }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = opt.text,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun angleToOptionIndex(angleDeg: Float): Int {
    val normalized = ((angleDeg % 360f) + 360f) % 360f
    return ((normalized / 90f).roundToInt() % 4 + 4) % 4
}
