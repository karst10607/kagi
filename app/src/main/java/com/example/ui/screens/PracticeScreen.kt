package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CurriculumPack
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.HapticHintMode
import com.example.data.QuestionType
import com.example.haptics.LockHapticEngine
import com.example.ui.LocalProgressBundle
import com.example.ui.LockFeedbackState
import com.example.ui.PracticeSessionState
import com.example.ui.components.LockpickDialSection
import com.example.ui.theme.LocalKagiColors

@Composable
fun PracticeScreen(
    bundle: LocalProgressBundle,
    session: PracticeSessionState,
    allPacks: List<CurriculumPack>,
    allStages: List<GrammarStage>,
    hapticEngine: LockHapticEngine,
    onSelectOption: (Int, Int) -> Unit,
    onUnlockAttempt: (GrammarStage) -> Unit,
    onNavigateRelative: (GrammarStage, Int) -> Unit,
    onNextStage: (GrammarStage) -> Unit,
    onReplayStage: () -> Unit,
    onToggleFurigana: () -> Unit,
    onToggleContinuousVibration: () -> Unit,
    onSelectHintMode: (HapticHintMode) -> Unit,
    onOpenStagesTab: () -> Unit,
    onOpenBadgesTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val kagiColors = LocalKagiColors.current
    val progress = bundle.progress
    val stage = allStages.firstOrNull { it.id == session.activeStageId } ?: GrammarCurriculum.stages.first()
    val packStages = allStages.filter { it.packId == stage.packId }.ifEmpty { GrammarCurriculum.stages }
    val activePack = allPacks.firstOrNull { it.packId == stage.packId } ?: GrammarCurriculum.builtinPack
    val currentIndexInPack = packStages.indexOfFirst { it.id == stage.id }.coerceAtLeast(0)
    val highestUnlockedCore = progress.highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size)

    val clearedIds = bundle.stageRecords.map { it.stageId }.toSet() + progress.completedStageIds.toSet()
    val packClearedCount = packStages.count { it.id in clearedIds }
    val packTotalCount = packStages.size
    val badgeCount = progress.unlockedBadgeIds.size
    val totalBadges = GrammarCurriculum.badges.size
    val selectedOption = stage.options.getOrElse(session.selectedOptionIndex) { stage.options.first() }
    val isStageAlreadyCleared = stage.id in clearedIds

    val canGoPrev = currentIndexInPack > 0
    val nextStageCandidate = packStages.getOrNull(currentIndexInPack + 1)
    val canGoNext = nextStageCandidate != null && (
        !stage.isBuiltinCore || nextStageCandidate.stageNumber <= highestUnlockedCore
        )
    val hasNextStageInPack = nextStageCandidate != null
    val scrollState = rememberScrollState()

    LaunchedEffect(session.lockFeedback, stage.id) {
        if (session.lockFeedback == LockFeedbackState.UNLOCKED) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        val viewportHeight = maxHeight
        val isCompactHeight = viewportHeight < 720.dp
        val maxDialSizeDp = when {
            viewportHeight < 580.dp -> 208.dp
            viewportHeight < 650.dp -> 228.dp
            viewportHeight < 720.dp -> 248.dp
            viewportHeight < 800.dp -> 276.dp
            else -> 296.dp
        }
        val sectionGap = if (isCompactHeight) 6.dp else 10.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .verticalScroll(scrollState)
                .padding(
                    horizontal = if (isCompactHeight) 14.dp else 16.dp,
                    vertical = if (isCompactHeight) 6.dp else 12.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Compact Unlock Progress & Achievement Badges Header Card
            Surface(
                shape = RoundedCornerShape(if (isCompactHeight) 14.dp else 18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("practice_progress_header")
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (isCompactHeight) 12.dp else 14.dp,
                        vertical = if (isCompactHeight) 7.dp else 12.dp
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = if (isCompactHeight) 32.dp else 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onOpenStagesTab)
                                .padding(vertical = 2.dp, horizontal = 4.dp)
                                .testTag("header_progress_link")
                        ) {
                            Text(
                                text = activePack.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "$packClearedCount / $packTotalCount 題",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = kagiColors.brassBright
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = kagiColors.vermilion.copy(alpha = 0.14f)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.LocalFireDepartment,
                                        contentDescription = null,
                                        tint = kagiColors.vermilion,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "${progress.currentStreak}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = kagiColors.vermilion
                                    )
                                }
                            }

                            Surface(
                                onClick = onOpenBadgesTab,
                                shape = RoundedCornerShape(10.dp),
                                color = kagiColors.brass.copy(alpha = 0.15f),
                                modifier = Modifier.testTag("header_badges_chip")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.EmojiEvents,
                                        contentDescription = stringResource(R.string.cd_badge_icon),
                                        tint = kagiColors.brassBright,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "$badgeCount/$totalBadges",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = kagiColors.brassBright
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 6.dp))

                    LinearProgressIndicator(
                        progress = {
                            if (packTotalCount > 0) packClearedCount.toFloat() / packTotalCount.toFloat() else 0f
                        },
                        color = kagiColors.brass,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (isCompactHeight) 4.dp else 6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }

            Spacer(modifier = Modifier.height(sectionGap))

            // 2. Stage Selector Bar & Japanese Grammar/Vocab Sentence Card
            Surface(
                shape = RoundedCornerShape(if (isCompactHeight) 18.dp else 22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = 1.2.dp,
                    color = when (session.lockFeedback) {
                        LockFeedbackState.UNLOCKED -> kagiColors.jade.copy(alpha = 0.7f)
                        LockFeedbackState.JAMMED -> kagiColors.vermilion.copy(alpha = 0.65f)
                        LockFeedbackState.IDLE -> kagiColors.brass.copy(alpha = 0.3f)
                    }
                ),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sentence_display_card")
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (isCompactHeight) 12.dp else 16.dp,
                        vertical = if (isCompactHeight) 8.dp else 14.dp
                    )
                ) {
                    val navIconSize = if (isCompactHeight) 36.dp else 44.dp
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = { onNavigateRelative(stage, -1) },
                                enabled = canGoPrev,
                                modifier = Modifier
                                    .size(navIconSize)
                                    .testTag("prev_stage_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.cd_prev_option),
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "LOCK ${(currentIndexInPack + 1).toString().padStart(2, '0')}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = kagiColors.brass
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            text = "${stage.jlptLevel.label}・${stage.questionType.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (isStageAlreadyCleared) {
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = "已通關",
                                            tint = kagiColors.jade,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = stage.category,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            IconButton(
                                onClick = { onNavigateRelative(stage, 1) },
                                enabled = canGoNext,
                                modifier = Modifier
                                    .size(navIconSize)
                                    .testTag("next_unlocked_stage_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = stringResource(R.string.cd_next_option),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onToggleContinuousVibration,
                                modifier = Modifier
                                    .size(navIconSize)
                                    .testTag("quick_continuous_vibration_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Waves,
                                    contentDescription = "持續震動開關",
                                    tint = if (progress.continuousVibrationEnabled && progress.hapticEnabled) {
                                        kagiColors.jade
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = onToggleFurigana,
                                modifier = Modifier
                                    .size(navIconSize)
                                    .testTag("toggle_furigana_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Translate,
                                    contentDescription = stringResource(R.string.cd_furigana_toggle),
                                    tint = if (progress.furiganaEnabled) {
                                        kagiColors.brassBright
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 4.dp else 6.dp))

                    val blankHighlightColor = when (session.lockFeedback) {
                        LockFeedbackState.UNLOCKED -> kagiColors.jade
                        LockFeedbackState.JAMMED -> kagiColors.vermilion
                        LockFeedbackState.IDLE -> kagiColors.brassBright
                    }

                    val annotatedSentence = buildAnnotatedString {
                        append(stage.sentenceBefore)
                        append(" ")
                        withStyle(
                            SpanStyle(
                                color = blankHighlightColor,
                                fontWeight = FontWeight.Bold,
                                textDecoration = TextDecoration.Underline,
                                background = blankHighlightColor.copy(alpha = 0.14f)
                            )
                        ) {
                            append(" ${selectedOption.text} ")
                        }
                        append(" ")
                        append(stage.sentenceAfter)
                    }

                    Text(
                        text = annotatedSentence,
                        style = if (isCompactHeight) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.headlineSmall
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                            .testTag("japanese_sentence_text")
                    )

                    if (progress.furiganaEnabled && stage.furiganaHint.isNotBlank()) {
                        Spacer(modifier = Modifier.height(if (isCompactHeight) 3.dp else 6.dp))
                        Text(
                            text = stage.furiganaHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(if (isCompactHeight) 6.dp else 10.dp))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stage.translationZh,
                            style = if (isCompactHeight) {
                                MaterialTheme.typography.bodySmall
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                            modifier = Modifier.padding(
                                horizontal = 10.dp,
                                vertical = if (isCompactHeight) 6.dp else 9.dp
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(sectionGap))

            // 3. Quick Vibration Mode Switcher (Immediately switchable while testing dial)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_haptic_mode_strip"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HapticHintMode.entries.forEach { mode ->
                    val selected = progress.hapticHintMode == mode
                    Surface(
                        onClick = {
                            onSelectHintMode(mode)
                            val prox = hapticEngine.computeProximity(
                                session.selectedOptionIndex * 90f,
                                stage.correctOptionIndex * 90f
                            )
                            hapticEngine.playOptionNotchVibration(
                                proximity = prox,
                                hintMode = mode,
                                enabled = progress.hapticEnabled
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            kagiColors.brass.copy(alpha = 0.2f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) kagiColors.brass else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = if (isCompactHeight) 36.dp else 46.dp)
                            .testTag("quick_mode_${mode.name}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(
                                horizontal = 6.dp,
                                vertical = if (isCompactHeight) 5.dp else 8.dp
                            )
                        ) {
                            Text(
                                text = mode.shortLabel,
                                style = if (isCompactHeight) {
                                    MaterialTheme.typography.labelMedium
                                } else {
                                    MaterialTheme.typography.labelLarge
                                },
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) kagiColors.brassBright else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(sectionGap))

            // 4. Jammed / Status Alert Banner
            AnimatedVisibility(
                visible = session.statusBannerMessage != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    border = BorderStroke(1.dp, kagiColors.vermilion.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .testTag("status_feedback_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = kagiColors.vermilion,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = session.statusBannerMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            // 5. Interactive Rotary Lockpick Dial + Option Slide Track + Frequency Meter (Adaptive Sizing)
            LockpickDialSection(
                stageKey = stage.id,
                options = stage.options,
                correctOptionIndex = stage.correctOptionIndex,
                selectedOptionIndex = session.selectedOptionIndex.coerceIn(0, stage.options.lastIndex),
                lockFeedback = session.lockFeedback,
                hapticEnabled = progress.hapticEnabled,
                continuousVibrationEnabled = progress.continuousVibrationEnabled,
                hintMode = progress.hapticHintMode,
                hapticEngine = hapticEngine,
                onOptionChanged = { idx -> onSelectOption(idx, stage.options.size) },
                onUnlockPressed = { onUnlockAttempt(stage) },
                maxDialSizeDp = maxDialSizeDp,
                compactLayout = isCompactHeight
            )

            Spacer(modifier = Modifier.height(if (isCompactHeight) 8.dp else 14.dp))

            // 6. Primary Unlock CTA OR Explanation + News Source + Next Stage Card
            if (session.lockFeedback != LockFeedbackState.UNLOCKED) {
                Button(
                    onClick = { onUnlockAttempt(stage) },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = kagiColors.brass,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("confirm_unlock_button")
                ) {
                    Text(
                        text = "${stringResource(R.string.unlock_action)}：「${selectedOption.text}」",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                UnlockSuccessCard(
                    stage = stage,
                    session = session,
                    nextLockNumber = currentIndexInPack + 2,
                    hasNextStage = hasNextStageInPack,
                    onNextStage = { onNextStage(stage) },
                    onReplayStage = onReplayStage,
                    onViewBadges = onOpenBadgesTab
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun UnlockSuccessCard(
    stage: GrammarStage,
    session: PracticeSessionState,
    nextLockNumber: Int,
    hasNextStage: Boolean,
    onNextStage: () -> Unit,
    onReplayStage: () -> Unit,
    onViewBadges: () -> Unit
) {
    val kagiColors = LocalKagiColors.current
    val pointPrefix = if (stage.questionType == QuestionType.VOCAB) "詞彙重點" else "語法重點"

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = kagiColors.jadeContainer,
        border = BorderStroke(1.5.dp, kagiColors.jade.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("unlock_success_card")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = kagiColors.jade.copy(alpha = 0.2f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = kagiColors.jade,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = if (session.attemptsOnCurrentStage <= 1) {
                            "完美一擊・開鎖成功！"
                        } else {
                            "語法鎖已開啟！"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = kagiColors.jade
                    )
                    Text(
                        text = "$pointPrefix：${stage.grammarPoint}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stage.explanationZh,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            // News source attribution when available (Requirement 1)
            if (stage.sourceTitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, kagiColors.jade.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("news_source_card")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Article,
                            contentDescription = null,
                            tint = kagiColors.brassBright,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "新聞出處：${stage.sourceTitle}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (stage.sourceUrl.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stage.sourceUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (session.newlyEarnedBadges.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = kagiColors.brass.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, kagiColors.brass),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("newly_earned_badge_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.EmojiEvents,
                            contentDescription = null,
                            tint = kagiColors.brassBright,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "獲得新成就徽章！",
                                style = MaterialTheme.typography.labelLarge,
                                color = kagiColors.brassBright
                            )
                            Text(
                                text = session.newlyEarnedBadges.joinToString("、") { it.title },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onReplayStage,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, kagiColors.jade.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .height(50.dp)
                        .testTag("replay_stage_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = kagiColors.jade,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "重練",
                        color = kagiColors.jade
                    )
                }

                Button(
                    onClick = if (hasNextStage) onNextStage else onViewBadges,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = kagiColors.jade,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("next_stage_button")
                ) {
                    Text(
                        text = if (hasNextStage) {
                            "下一題（LOCK ${nextLockNumber.toString().padStart(2, '0')}）"
                        } else {
                            "本題庫完鎖！查看徽章"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
