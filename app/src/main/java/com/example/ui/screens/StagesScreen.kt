package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.JlptLevel
import com.example.data.StageRecord
import com.example.ui.CloudProgressBundle
import com.example.ui.theme.LocalKagiColors

@Composable
fun StagesScreen(
    bundle: CloudProgressBundle,
    activeStageNumber: Int,
    onSelectStage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val kagiColors = LocalKagiColors.current
    val progress = bundle.progress
    val recordsById = bundle.stageRecords.associateBy { it.stageId }
    val totalStages = GrammarCurriculum.stages.size
    val completedSet = progress.completedStageIds.toSet()
    val highestUnlocked = progress.highestUnlockedStage.toInt().coerceIn(1, totalStages)
    val perfectCount = bundle.stageRecords.count { it.perfectUnlock }
    val completionRatio = if (totalStages > 0) completedSet.size.toFloat() / totalStages else 0f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Overall Unlock Progress Summary Card
            item(key = "summary_card") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, kagiColors.brass.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stages_summary_card")
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "UNLOCK PROGRESS",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = kagiColors.brass
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "語法鎖解鎖總覽",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "${(completionRatio * 100).toInt()}%",
                                style = MaterialTheme.typography.headlineMedium,
                                color = kagiColors.brassBright
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        LinearProgressIndicator(
                            progress = { completionRatio },
                            color = kagiColors.brass,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ProgressStatTile(
                                label = "已解鎖關卡",
                                value = "${completedSet.size}/$totalStages",
                                modifier = Modifier.weight(1f)
                            )
                            ProgressStatTile(
                                label = "一次開鎖",
                                value = "$perfectCount 關",
                                modifier = Modifier.weight(1f)
                            )
                            ProgressStatTile(
                                label = "最高連擊",
                                value = "${progress.bestStreak}",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Grouped JLPT Chapters (N5 / N4 / N3)
            JlptLevel.entries.forEach { level ->
                val levelStages = GrammarCurriculum.stages.filter { it.jlptLevel == level }
                val levelCleared = levelStages.count { it.id in completedSet }

                item(key = "header_${level.name}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "${level.label}・${level.subtitle}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (levelCleared == levelStages.size) {
                                kagiColors.jadeContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        ) {
                            Text(
                                text = "$levelCleared / ${levelStages.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (levelCleared == levelStages.size) {
                                    kagiColors.jade
                                } else {
                                    kagiColors.brass
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                items(items = levelStages, key = { it.id }) { stage ->
                    val isUnlocked = stage.stageNumber <= highestUnlocked
                    val isCompleted = stage.id in completedSet
                    val record = recordsById[stage.id]
                    val isCurrent = stage.stageNumber == activeStageNumber

                    StageRowCard(
                        stage = stage,
                        record = record,
                        isUnlocked = isUnlocked,
                        isCompleted = isCompleted,
                        isCurrent = isCurrent,
                        onClick = { if (isUnlocked) onSelectStage(stage.stageNumber) }
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ProgressStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StageRowCard(
    stage: GrammarStage,
    record: StageRecord?,
    isUnlocked: Boolean,
    isCompleted: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val kagiColors = LocalKagiColors.current
    val borderColor = when {
        isCurrent -> kagiColors.brass
        isCompleted -> kagiColors.jade.copy(alpha = 0.45f)
        isUnlocked -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    Surface(
        onClick = onClick,
        enabled = isUnlocked,
        shape = RoundedCornerShape(18.dp),
        color = if (isUnlocked) {
            MaterialTheme.colorScheme.surface
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
        },
        border = BorderStroke(if (isCurrent) 1.6.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stage_card_${stage.stageNumber}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Status Medallion
            Surface(
                shape = CircleShape,
                color = when {
                    isCompleted -> kagiColors.jadeContainer
                    isUnlocked -> kagiColors.brass.copy(alpha = 0.16f)
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when {
                            isCompleted -> Icons.Filled.CheckCircle
                            isUnlocked -> Icons.Filled.LockOpen
                            else -> Icons.Filled.Lock
                        },
                        contentDescription = stringResource(R.string.cd_stage_status),
                        tint = when {
                            isCompleted -> kagiColors.jade
                            isUnlocked -> kagiColors.brassBright
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "LOCK ${stage.stageNumber.toString().padStart(2, '0')}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isUnlocked) kagiColors.brass else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stage.grammarPoint,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isUnlocked) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = if (isUnlocked) {
                        "${stage.sentenceBefore}（＿）${stage.sentenceAfter}"
                    } else {
                        "解鎖上一道語法鎖即可開啟此句型"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Right-side badge (Perfect star or Active tag)
            if (record?.perfectUnlock == true) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = kagiColors.brass.copy(alpha = 0.18f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "一次開鎖",
                            tint = kagiColors.brassBright,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "完美",
                            style = MaterialTheme.typography.labelSmall,
                            color = kagiColors.brassBright
                        )
                    }
                }
            } else if (isCurrent) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = kagiColors.brass
                ) {
                    Text(
                        text = "進行中",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
