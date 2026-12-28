package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ProgressRepository(private val dao: ProgressDao) {

    constructor(context: Context) : this(KagiDatabase.getInstance(context).progressDao())

    fun observeUserProgress(): Flow<UserProgress> =
        dao.observeUserProgress().map { entity -> entity?.toDomain() ?: UserProgress() }

    fun observeStageRecords(): Flow<List<StageRecord>> =
        dao.observeStageRecords().map { list -> list.map { it.toDomain() } }

    suspend fun ensureInitialized() {
        if (dao.getUserProgressOnce() == null) {
            dao.upsertUserProgress(UserProgressEntity())
        }
    }

    suspend fun recordUnlockSuccess(
        stage: GrammarStage,
        attemptsForThisRun: Int,
        existingProgress: UserProgress,
        existingRecords: List<StageRecord>
    ): List<String> {
        val firstTry = attemptsForThisRun <= 1
        val updatedCompleted = (existingProgress.completedStageIds + stage.id).distinct()
        val nextHighest = maxOf(
            existingProgress.highestUnlockedStage,
            (stage.stageNumber + 1).coerceAtMost(GrammarCurriculum.stages.size)
        ).coerceIn(1, GrammarCurriculum.stages.size)

        val newCurrentStreak = if (firstTry) existingProgress.currentStreak + 1 else 0
        val newBestStreak = maxOf(existingProgress.bestStreak, newCurrentStreak)
        val newTotalUnlocks = existingProgress.totalUnlocks + 1
        val newTotalAttempts = existingProgress.totalAttempts + 1

        val existingRecord = dao.getStageRecordOnce(stage.id)
        val updatedPerfectFlag = (existingRecord?.perfectUnlock == true) || firstTry

        val perfectIds = existingRecords
            .filter { it.perfectUnlock }
            .map { it.stageId }
            .toMutableSet()
        if (updatedPerfectFlag) {
            perfectIds.add(stage.id)
        }

        val updatedBadges = GrammarCurriculum.evaluateUnlockedBadges(
            completedStageIds = updatedCompleted.toSet(),
            bestStreak = newBestStreak,
            perfectStageCount = perfectIds.size
        )
        val newlyEarnedBadges = updatedBadges.filterNot { it in existingProgress.unlockedBadgeIds }

        dao.upsertStageRecord(
            StageRecordEntity(
                stageId = stage.id,
                stageNumber = stage.stageNumber,
                grammarPoint = stage.grammarPoint,
                attempts = (existingRecord?.attempts ?: 0) + attemptsForThisRun,
                perfectUnlock = updatedPerfectFlag,
                updatedAtMillis = System.currentTimeMillis()
            )
        )

        dao.upsertUserProgress(
            UserProgressEntity(
                id = 1,
                highestUnlockedStage = nextHighest,
                completedStageIdsCsv = updatedCompleted.joinToString(","),
                unlockedBadgeIdsCsv = updatedBadges.joinToString(","),
                currentStreak = newCurrentStreak,
                bestStreak = newBestStreak,
                totalUnlocks = newTotalUnlocks,
                totalAttempts = newTotalAttempts,
                hapticEnabled = existingProgress.hapticEnabled,
                continuousVibrationEnabled = existingProgress.continuousVibrationEnabled,
                hapticHintMode = existingProgress.hapticHintMode.name,
                furiganaEnabled = existingProgress.furiganaEnabled,
                updatedAtMillis = System.currentTimeMillis()
            )
        )

        return newlyEarnedBadges
    }

    suspend fun recordWrongAttempt(existingProgress: UserProgress) {
        dao.upsertUserProgress(
            UserProgressEntity(
                id = 1,
                highestUnlockedStage = existingProgress.highestUnlockedStage,
                completedStageIdsCsv = existingProgress.completedStageIds.joinToString(","),
                unlockedBadgeIdsCsv = existingProgress.unlockedBadgeIds.joinToString(","),
                currentStreak = 0,
                bestStreak = existingProgress.bestStreak,
                totalUnlocks = existingProgress.totalUnlocks,
                totalAttempts = existingProgress.totalAttempts + 1,
                hapticEnabled = existingProgress.hapticEnabled,
                continuousVibrationEnabled = existingProgress.continuousVibrationEnabled,
                hapticHintMode = existingProgress.hapticHintMode.name,
                furiganaEnabled = existingProgress.furiganaEnabled,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateSettings(
        existingProgress: UserProgress,
        hapticEnabled: Boolean = existingProgress.hapticEnabled,
        continuousVibrationEnabled: Boolean = existingProgress.continuousVibrationEnabled,
        hapticHintMode: HapticHintMode = existingProgress.hapticHintMode,
        furiganaEnabled: Boolean = existingProgress.furiganaEnabled
    ) {
        dao.upsertUserProgress(
            UserProgressEntity(
                id = 1,
                highestUnlockedStage = existingProgress.highestUnlockedStage,
                completedStageIdsCsv = existingProgress.completedStageIds.joinToString(","),
                unlockedBadgeIdsCsv = existingProgress.unlockedBadgeIds.joinToString(","),
                currentStreak = existingProgress.currentStreak,
                bestStreak = existingProgress.bestStreak,
                totalUnlocks = existingProgress.totalUnlocks,
                totalAttempts = existingProgress.totalAttempts,
                hapticEnabled = hapticEnabled,
                continuousVibrationEnabled = continuousVibrationEnabled,
                hapticHintMode = hapticHintMode.name,
                furiganaEnabled = furiganaEnabled,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun resetAllProgress(existingProgress: UserProgress) {
        dao.clearStageRecords()
        dao.upsertUserProgress(
            UserProgressEntity(
                id = 1,
                highestUnlockedStage = 1,
                completedStageIdsCsv = "",
                unlockedBadgeIdsCsv = "",
                currentStreak = 0,
                bestStreak = 0,
                totalUnlocks = 0,
                totalAttempts = 0,
                hapticEnabled = existingProgress.hapticEnabled,
                continuousVibrationEnabled = existingProgress.continuousVibrationEnabled,
                hapticHintMode = existingProgress.hapticHintMode.name,
                furiganaEnabled = existingProgress.furiganaEnabled,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    private fun UserProgressEntity.toDomain(): UserProgress = UserProgress(
        highestUnlockedStage = highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size),
        completedStageIds = completedStageIdsCsv.split(",").filter { it.isNotBlank() },
        unlockedBadgeIds = unlockedBadgeIdsCsv.split(",").filter { it.isNotBlank() },
        currentStreak = currentStreak,
        bestStreak = bestStreak,
        totalUnlocks = totalUnlocks,
        totalAttempts = totalAttempts,
        hapticEnabled = hapticEnabled,
        continuousVibrationEnabled = continuousVibrationEnabled,
        hapticHintMode = HapticHintMode.fromRaw(hapticHintMode),
        furiganaEnabled = furiganaEnabled
    )

    private fun StageRecordEntity.toDomain(): StageRecord = StageRecord(
        stageId = stageId,
        stageNumber = stageNumber,
        grammarPoint = grammarPoint,
        attempts = attempts,
        perfectUnlock = perfectUnlock
    )
}
