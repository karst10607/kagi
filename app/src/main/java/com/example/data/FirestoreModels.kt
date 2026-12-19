package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class HapticHintMode(val displayName: String, val description: String) {
    FREQUENCY_GUIDE(
        displayName = "頻率引導開鎖",
        description = "滑動選項時依接近正確語法的程度給予低／中／高頻共鳴震動，像開鎖遊戲般手感定位。"
    ),
    EXAM_CHALLENGE(
        displayName = "實戰盲測模式",
        description = "每個選項均為統一機械刻度震動，不透露答案提示，純粹考驗日語語法實力。"
    );

    companion object {
        fun fromRaw(raw: String?): HapticHintMode =
            entries.firstOrNull { it.name == raw } ?: FREQUENCY_GUIDE
    }
}

@Keep
@IgnoreExtraProperties
data class UserProgress(
    val userId: String = "",
    val highestUnlockedStage: Long = 1L,
    val completedStageIds: List<String> = emptyList(),
    val unlockedBadgeIds: List<String> = emptyList(),
    val currentStreak: Long = 0L,
    val bestStreak: Long = 0L,
    val totalUnlocks: Long = 0L,
    val totalAttempts: Long = 0L,
    val hapticEnabled: Boolean = true,
    val hapticHintMode: String = HapticHintMode.FREQUENCY_GUIDE.name,
    val furiganaEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedHintMode(): HapticHintMode = HapticHintMode.fromRaw(hapticHintMode)
}

@Keep
@IgnoreExtraProperties
data class StageRecord(
    @DocumentId val stageId: String = "",
    val stageNumber: Long = 1L,
    val grammarPoint: String = "",
    val attempts: Long = 1L,
    val perfectUnlock: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
