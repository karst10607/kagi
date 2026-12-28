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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.example.data.CurriculumPack
import com.example.data.CurriculumPackOrigin
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.JlptLevel
import com.example.data.QuestionType
import com.example.data.StageRecord
import com.example.ui.LocalProgressBundle
import com.example.ui.theme.LocalKagiColors

private const val FILTER_ALL = "ALL"

@Composable
fun StagesScreen(
    bundle: LocalProgressBundle,
    allPacks: List<CurriculumPack>,
    allStages: List<GrammarStage>,
    activeStageId: String,
    isSyncing: Boolean,
    onCheckUpdates: () -> Unit,
    onSelectStage: (GrammarStage) -> Unit,
    modifier: Modifier = Modifier
) {
    val kagiColors = LocalKagiColors.current
    val progress = bundle.progress
    val recordsById = bundle.stageRecords.associateBy { it.stageId }
    val clearedIds = recordsById.keys + progress.completedStageIds.toSet()
    val totalStages = allStages.size.coerceAtLeast(1)
    val clearedTotalCount = allStages.count { it.id in clearedIds }
    val highestUnlockedCore = progress.highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size)
    val perfectCount = bundle.stageRecords.count { it.perfectUnlock }
    val completionRatio = clearedTotalCount.toFloat() / totalStages.toFloat()

    var selectedPackId by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var selectedLevelName by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var selectedTypeName by rememberSaveable { mutableStateOf(FILTER_ALL) }

    val selectedLevel = JlptLevel.entries.firstOrNull { it.name == selectedLevelName }
    val selectedType = QuestionType.entries.firstOrNull { it.name == selectedTypeName }

    // Ensure selectedPackId still exists if packs pruned
    val effectivePackId = if (selectedPackId == FILTER_ALL || allPacks.any { it.packId == selectedPackId }) {
        selectedPackId
    } else {
        FILTER_ALL
    }

    val filteredStages = allStages.filter { stage ->
        val packMatch = effectivePackId == FILTER_ALL || stage.packId == effectivePackId
        val levelMatch = selectedLevel == null || stage.jlptLevel == selectedLevel
        val typeMatch = selectedType == null || stage.questionType == selectedType
        packMatch && levelMatch && typeMatch
    }

    val packsById = allPacks.associateBy { it.packId }
    val groupedPacks = allPacks.mapNotNull { pack ->
        val stagesInPack = filteredStages.filter { it.packId == pack.packId }
        if (stagesInPack.isEmpty()) null else pack to stagesInPack
    }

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
            // 1. Overall Unlock Progress Summary Card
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "UNLOCK PROGRESS",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = kagiColors.brass
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "題庫與解鎖總覽",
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
                                label = "累計通關",
                                value = "$clearedTotalCount/${allStages.size}",
                                modifier = Modifier.weight(1f)
                            )
                            ProgressStatTile(
                                label = "一次開鎖",
                                value = "$perfectCount 題",
                                modifier = Modifier.weight(1f)
                            )
                            ProgressStatTile(
                                label = "題庫包",
                                value = "${allPacks.size} 包",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2. Interactive Filter Controls Card (Pack, JLPT N5-N1, QuestionType)
            item(key = "filter_card") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stages_filter_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Pack filter strip
                        Text(
                            text = "題庫包",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("pack_filter_row")
                        ) {
                            item(key = "pack_all") {
                                KagiFilterChip(
                                    label = "全部題庫 (${allStages.size})",
                                    selected = effectivePackId == FILTER_ALL,
                                    onClick = { selectedPackId = FILTER_ALL },
                                    testTag = "filter_pack_ALL"
                                )
                            }
                            items(items = allPacks, key = { "pack_chip_${it.packId}" }) { pack ->
                                val count = allStages.count { it.packId == pack.packId }
                                KagiFilterChip(
                                    label = "${pack.title} ($count)",
                                    selected = effectivePackId == pack.packId,
                                    onClick = { selectedPackId = pack.packId },
                                    testTag = "filter_pack_${pack.packId}"
                                )
                            }
                        }

                        // JLPT Level filter strip (ALL / N5 / N4 / N3 / N2 / N1)
                        Text(
                            text = "JLPT 等級",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("jlpt_filter_row")
                        ) {
                            item(key = "level_all") {
                                KagiFilterChip(
                                    label = "全部",
                                    selected = selectedLevel == null,
                                    onClick = { selectedLevelName = FILTER_ALL },
                                    testTag = "filter_level_ALL"
                                )
                            }
                            items(items = JlptLevel.entries, key = { "level_${it.name}" }) { level ->
                                KagiFilterChip(
                                    label = level.label,
                                    selected = selectedLevel == level,
                                    onClick = { selectedLevelName = level.name },
                                    testTag = "filter_level_${level.name}"
                                )
                            }
                        }

                        // Question Type filter strip (ALL / GRAMMAR / VOCAB)
                        Text(
                            text = "題型分類",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("question_type_filter_row")
                        ) {
                            KagiFilterChip(
                                label = "全部",
                                selected = selectedType == null,
                                onClick = { selectedTypeName = FILTER_ALL },
                                testTag = "filter_type_ALL"
                            )
                            QuestionType.entries.forEach { qType ->
                                KagiFilterChip(
                                    label = qType.label,
                                    selected = selectedType == qType,
                                    onClick = { selectedTypeName = qType.name },
                                    testTag = "filter_type_${qType.name}"
                                )
                            }
                        }
                    }
                }
            }

            // 3. Empty state if filter matches no cached questions yet
            if (groupedPacks.isEmpty()) {
                item(key = "empty_filter_state") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("empty_stages_filter_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Newspaper,
                                contentDescription = null,
                                tint = kagiColors.brass,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "目前離線題庫中尚未有符合此條件的題目",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "N2／N1 與詞彙題型可透過雲端同步，或於「成就徽章／設定」頁匯入本機 .json 私人題庫包離線練習。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = onCheckUpdates,
                                enabled = !isSyncing,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = kagiColors.brass,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("stages_check_updates_button")
                            ) {
                                if (isSyncing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("檢查更新中…")
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("檢查雲端新聞題庫更新")
                                }
                            }
                        }
                    }
                }
            } else {
                // 4. Merged Pack Sections (Built-in Linear Core + Free-Play Cloud News Packs)
                groupedPacks.forEach { (pack, packStages) ->
                    val packCleared = packStages.count { it.id in clearedIds }

                    item(key = "pack_header_${pack.packId}") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = pack.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = when (pack.origin) {
                                            CurriculumPackOrigin.BUILTIN -> MaterialTheme.colorScheme.surfaceContainerHigh
                                            CurriculumPackOrigin.LOCAL_IMPORT -> kagiColors.brass.copy(alpha = 0.2f)
                                            CurriculumPackOrigin.PERSONAL_CLOUD,
                                            CurriculumPackOrigin.PUBLIC_CLOUD -> kagiColors.jadeContainer
                                        }
                                    ) {
                                        Text(
                                            text = pack.origin.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when (pack.origin) {
                                                CurriculumPackOrigin.BUILTIN,
                                                CurriculumPackOrigin.LOCAL_IMPORT -> kagiColors.brassBright
                                                CurriculumPackOrigin.PERSONAL_CLOUD,
                                                CurriculumPackOrigin.PUBLIC_CLOUD -> kagiColors.jade
                                            },
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (pack.sourceName.isNotBlank()) {
                                    Text(
                                        text = pack.sourceName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (packCleared == packStages.size) {
                                    kagiColors.jadeContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                }
                            ) {
                                Text(
                                    text = "$packCleared / ${packStages.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (packCleared == packStages.size) {
                                        kagiColors.jade
                                    } else {
                                        kagiColors.brass
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    items(items = packStages, key = { it.id }) { stage ->
                        val isUnlocked = !stage.isBuiltinCore || stage.stageNumber <= highestUnlockedCore
                        val isCompleted = stage.id in clearedIds
                        val record = recordsById[stage.id]
                        val isCurrent = stage.id == activeStageId

                        StageRowCard(
                            stage = stage,
                            pack = packsById[stage.packId],
                            record = record,
                            isUnlocked = isUnlocked,
                            isCompleted = isCompleted,
                            isCurrent = isCurrent,
                            onClick = { if (isUnlocked) onSelectStage(stage) }
                        )
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun KagiFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val kagiColors = LocalKagiColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            kagiColors.brass.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.4.dp else 1.dp,
            color = if (selected) kagiColors.brass else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) kagiColors.brassBright else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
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
    pack: CurriculumPack?,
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
            .testTag("stage_card_${stage.id}")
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
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "${stage.jlptLevel.label}・${stage.questionType.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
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
                        "解鎖上一道基礎語法鎖即可開啟此句型"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (stage.sourceTitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "出處：${stage.sourceTitle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = kagiColors.brass.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (pack != null && !pack.isBuiltin) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = pack.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = kagiColors.brass.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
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
