package com.example.data

enum class HapticHintMode(
    val shortLabel: String,
    val displayName: String,
    val description: String
) {
    FREQUENCY_GUIDE(
        shortLabel = "頻率共鳴",
        displayName = "頻率共鳴引導（16Hz → 96Hz）",
        description = "滑動選項時依接近正確語法的程度切換低／中／高頻密集震動，像開鎖轉盤找到甜蜜點。"
    ),
    PULSE_PATTERN(
        shortLabel = "節奏暗號",
        displayName = "節奏暗號模式（單／雙／三連震）",
        description = "遠離為單拍慢震、接近為雙拍阻力震、對準正確答案為三連心跳共鳴震動。"
    ),
    EXAM_CHALLENGE(
        shortLabel = "實戰盲測",
        displayName = "實戰盲測模式（固定 24Hz）",
        description = "滑動過程一律為統一機械刻度震動不洩題，僅在確認開鎖時以不同震動區分對錯。"
    );

    companion object {
        fun fromRaw(raw: String?): HapticHintMode =
            entries.firstOrNull { it.name == raw } ?: FREQUENCY_GUIDE
    }
}

data class UserProgress(
    val highestUnlockedStage: Int = 1,
    val completedStageIds: List<String> = emptyList(),
    val unlockedBadgeIds: List<String> = emptyList(),
    val currentStreak: Int = 0,
    val bestStreak: Int = 0,
    val totalUnlocks: Int = 0,
    val totalAttempts: Int = 0,
    val hapticEnabled: Boolean = true,
    val continuousVibrationEnabled: Boolean = false,
    val hapticHintMode: HapticHintMode = HapticHintMode.FREQUENCY_GUIDE,
    val furiganaEnabled: Boolean = true
)

data class StageRecord(
    val stageId: String = "",
    val stageNumber: Int = 1,
    val grammarPoint: String = "",
    val attempts: Int = 1,
    val perfectUnlock: Boolean = false
)

data class CurriculumSyncMeta(
    val syncedVersion: Int = 0,
    val lastCheckedAtMillis: Long = 0L,
    val lastSyncedAtMillis: Long = 0L
)

data class CloudUserInfo(
    val uid: String,
    val displayName: String? = null,
    val email: String? = null
)
