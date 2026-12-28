package com.example.data

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private val VALID_FIRESTORE_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

class ProgressRepository(
    private val dao: ProgressDao,
    private val db: FirebaseFirestore?
) {

    constructor(context: Context) : this(
        dao = KagiDatabase.getInstance(context).progressDao(),
        db = FirestoreProvider.getDatabase(context)
    )

    private fun currentSignedInUid(): String? = try {
        Firebase.auth.currentUser?.uid?.takeIf { it.isNotBlank() && VALID_FIRESTORE_ID_REGEX.matches(it) }
    } catch (_: Exception) {
        null
    }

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
        val safeAttemptsThisRun = attemptsForThisRun.coerceAtLeast(1)
        val firstTry = safeAttemptsThisRun <= 1

        // Only built-in core stages are stored in UserProgress.completedStageIds and advance highestUnlockedStage.
        // Cloud news packs remain freely playable and track unlimited completions inside stageRecords.
        val existingBuiltinCompleted = existingProgress.completedStageIds
            .filter { it in GrammarCurriculum.builtinStageIds }
        val updatedBuiltinCompleted = if (stage.isBuiltinCore) {
            (existingBuiltinCompleted + stage.id).distinct()
        } else {
            existingBuiltinCompleted
        }

        val builtinCount = GrammarCurriculum.stages.size.coerceAtLeast(1)
        val nextHighest = if (stage.isBuiltinCore) {
            maxOf(
                existingProgress.highestUnlockedStage,
                (stage.stageNumber + 1).coerceAtMost(builtinCount)
            ).coerceIn(1, builtinCount)
        } else {
            existingProgress.highestUnlockedStage.coerceIn(1, builtinCount)
        }

        val newCurrentStreak = if (firstTry) {
            (existingProgress.currentStreak + 1).coerceAtMost(100_000)
        } else {
            0
        }
        val newBestStreak = maxOf(existingProgress.bestStreak, newCurrentStreak).coerceAtMost(100_000)
        val newTotalUnlocks = (existingProgress.totalUnlocks + 1).coerceAtMost(10_000_000)
        val newTotalAttempts = (existingProgress.totalAttempts + 1).coerceAtMost(10_000_000)

        val existingRecord = dao.getStageRecordOnce(stage.id)
        val updatedPerfectFlag = (existingRecord?.perfectUnlock == true) || firstTry
        val updatedRecordAttempts = ((existingRecord?.attempts ?: 0) + safeAttemptsThisRun).coerceIn(1, 100_000)

        val allClearedIds = existingRecords.map { it.stageId }.toMutableSet().apply {
            add(stage.id)
        }
        val perfectIds = existingRecords
            .filter { it.perfectUnlock }
            .map { it.stageId }
            .toMutableSet()
        if (updatedPerfectFlag) {
            perfectIds.add(stage.id)
        }

        val updatedBadges = GrammarCurriculum.evaluateUnlockedBadges(
            completedStageIds = updatedBuiltinCompleted.toSet(),
            bestStreak = newBestStreak,
            perfectStageCount = perfectIds.size,
            totalClearedCount = allClearedIds.size
        ).take(50)
        val newlyEarnedBadges = updatedBadges.filterNot { it in existingProgress.unlockedBadgeIds }

        val stageRecordEntity = StageRecordEntity(
            stageId = stage.id,
            stageNumber = stage.stageNumber.coerceIn(1, 1_000_000),
            grammarPoint = stage.grammarPoint.ifBlank { stage.category }.take(120),
            attempts = updatedRecordAttempts,
            perfectUnlock = updatedPerfectFlag,
            updatedAtMillis = System.currentTimeMillis()
        )
        dao.upsertStageRecord(stageRecordEntity)

        val updatedProgress = UserProgress(
            highestUnlockedStage = nextHighest,
            completedStageIds = updatedBuiltinCompleted,
            unlockedBadgeIds = updatedBadges,
            currentStreak = newCurrentStreak,
            bestStreak = newBestStreak,
            totalUnlocks = newTotalUnlocks,
            totalAttempts = newTotalAttempts,
            hapticEnabled = existingProgress.hapticEnabled,
            continuousVibrationEnabled = existingProgress.continuousVibrationEnabled,
            hapticHintMode = existingProgress.hapticHintMode,
            furiganaEnabled = existingProgress.furiganaEnabled
        )
        dao.upsertUserProgress(updatedProgress.toEntity())

        // Best-effort offline-safe cloud sync when signed in
        pushStageRecordToCloud(stageRecordEntity)
        pushProgressUpdateToCloud(updatedProgress, isSettingsOnly = false)

        return newlyEarnedBadges
    }

    suspend fun recordWrongAttempt(existingProgress: UserProgress) {
        val updatedProgress = existingProgress.copy(
            completedStageIds = existingProgress.completedStageIds.filter { it in GrammarCurriculum.builtinStageIds },
            currentStreak = 0,
            totalAttempts = (existingProgress.totalAttempts + 1).coerceAtMost(10_000_000)
        )
        dao.upsertUserProgress(updatedProgress.toEntity())
        pushProgressUpdateToCloud(updatedProgress, isSettingsOnly = false)
    }

    suspend fun updateSettings(
        existingProgress: UserProgress,
        hapticEnabled: Boolean = existingProgress.hapticEnabled,
        continuousVibrationEnabled: Boolean = existingProgress.continuousVibrationEnabled,
        hapticHintMode: HapticHintMode = existingProgress.hapticHintMode,
        furiganaEnabled: Boolean = existingProgress.furiganaEnabled
    ) {
        val updatedProgress = existingProgress.copy(
            completedStageIds = existingProgress.completedStageIds.filter { it in GrammarCurriculum.builtinStageIds },
            hapticEnabled = hapticEnabled,
            continuousVibrationEnabled = continuousVibrationEnabled,
            hapticHintMode = hapticHintMode,
            furiganaEnabled = furiganaEnabled
        )
        dao.upsertUserProgress(updatedProgress.toEntity())
        pushProgressUpdateToCloud(updatedProgress, isSettingsOnly = true)
    }

    suspend fun resetAllProgress(existingProgress: UserProgress) {
        val priorRecords = dao.getAllStageRecordsOnce()
        dao.clearStageRecords()

        val resetProgress = UserProgress(
            highestUnlockedStage = 1,
            completedStageIds = emptyList(),
            unlockedBadgeIds = emptyList(),
            currentStreak = 0,
            bestStreak = 0,
            totalUnlocks = 0,
            totalAttempts = 0,
            hapticEnabled = existingProgress.hapticEnabled,
            continuousVibrationEnabled = existingProgress.continuousVibrationEnabled,
            hapticHintMode = existingProgress.hapticHintMode,
            furiganaEnabled = existingProgress.furiganaEnabled
        )
        dao.upsertUserProgress(resetProgress.toEntity())

        // Best-effort cloud reset if signed in
        val uid = currentSignedInUid()
        val firestore = db
        if (uid != null && firestore != null) {
            priorRecords.forEach { rec ->
                if (VALID_FIRESTORE_ID_REGEX.matches(rec.stageId)) {
                    val recPath = "users/$uid/stageRecords/${rec.stageId}"
                    try {
                        firestore.collection("users").document(uid)
                            .collection("stageRecords").document(rec.stageId)
                            .delete().await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is FirebaseFirestoreException) {
                            handleFirestoreError(e, OperationType.DELETE, recPath)
                        }
                    }
                }
            }
            pushProgressUpdateToCloud(resetProgress, isSettingsOnly = false)
        }
    }

    suspend fun syncWithCloudIfSignedIn(): Result<Unit> {
        val uid = currentSignedInUid() ?: return Result.success(Unit)
        val firestore = db ?: return Result.success(Unit)
        val userDocPath = "users/$uid"
        val recordsPath = "users/$uid/stageRecords"

        return try {
            ensureInitialized()
            val localProgress = dao.getUserProgressOnce()?.toDomain() ?: UserProgress()
            val localRecords = dao.getAllStageRecordsOnce().associateBy { it.stageId }

            val remoteDoc = firestore.collection("users").document(uid).get().await()
            val remoteRecordsSnap = firestore.collection("users").document(uid)
                .collection("stageRecords").get().await()

            val remoteRecords = remoteRecordsSnap.documents.mapNotNull { parseRemoteStageRecord(it) }
                .associateBy { it.stageId }

            val mergedRecords = mutableMapOf<String, StageRecordEntity>()
            val allRecordIds = localRecords.keys + remoteRecords.keys
            for (stageId in allRecordIds) {
                val localRec = localRecords[stageId]
                val remoteRec = remoteRecords[stageId]
                val merged = when {
                    localRec != null && remoteRec != null -> localRec.copy(
                        attempts = maxOf(localRec.attempts, remoteRec.attempts).coerceIn(1, 100_000),
                        perfectUnlock = localRec.perfectUnlock || remoteRec.perfectUnlock
                    )
                    localRec != null -> localRec
                    else -> remoteRec!!
                }
                mergedRecords[stageId] = merged
            }

            if (mergedRecords.isNotEmpty()) {
                dao.upsertStageRecords(mergedRecords.values.toList())
            }

            val remoteProgress = if (remoteDoc.exists()) parseRemoteUserProgress(remoteDoc) else null
            val builtinCount = GrammarCurriculum.stages.size.coerceAtLeast(1)

            val mergedCompletedCore = (
                localProgress.completedStageIds.filter { it in GrammarCurriculum.builtinStageIds } +
                    (remoteProgress?.completedStageIds?.filter { it in GrammarCurriculum.builtinStageIds }.orEmpty())
                ).distinct()

            val mergedBestStreak = maxOf(localProgress.bestStreak, remoteProgress?.bestStreak ?: 0)
                .coerceAtMost(100_000)
            val mergedCurrentStreak = maxOf(localProgress.currentStreak, remoteProgress?.currentStreak ?: 0)
                .coerceAtMost(mergedBestStreak)
            val mergedTotalUnlocks = maxOf(localProgress.totalUnlocks, remoteProgress?.totalUnlocks ?: 0)
                .coerceAtMost(10_000_000)
            val mergedTotalAttempts = maxOf(localProgress.totalAttempts, remoteProgress?.totalAttempts ?: 0)
                .coerceAtMost(10_000_000)
            val mergedHighest = maxOf(
                localProgress.highestUnlockedStage,
                remoteProgress?.highestUnlockedStage ?: 1
            ).coerceIn(1, builtinCount)

            val perfectCount = mergedRecords.values.count { it.perfectUnlock }
            val recomputedBadges = GrammarCurriculum.evaluateUnlockedBadges(
                completedStageIds = mergedCompletedCore.toSet(),
                bestStreak = mergedBestStreak,
                perfectStageCount = perfectCount,
                totalClearedCount = mergedRecords.size
            )
            val mergedBadges = (
                localProgress.unlockedBadgeIds +
                    (remoteProgress?.unlockedBadgeIds.orEmpty()) +
                    recomputedBadges
                ).distinct().take(50)

            val mergedProgress = localProgress.copy(
                highestUnlockedStage = mergedHighest,
                completedStageIds = mergedCompletedCore,
                unlockedBadgeIds = mergedBadges,
                currentStreak = mergedCurrentStreak,
                bestStreak = mergedBestStreak,
                totalUnlocks = mergedTotalUnlocks,
                totalAttempts = mergedTotalAttempts
            )
            dao.upsertUserProgress(mergedProgress.toEntity())

            // Push merged user document
            if (!remoteDoc.exists()) {
                firestore.collection("users").document(uid)
                    .set(buildUserCreatePayload(uid, mergedProgress)).await()
            } else {
                firestore.collection("users").document(uid)
                    .update(buildUserFullSyncUpdatePayload(mergedProgress)).await()
            }

            // Push any locally-newer or missing stage records to cloud
            for (record in mergedRecords.values) {
                val remoteRec = remoteRecords[record.stageId]
                if (remoteRec == null ||
                    record.attempts > remoteRec.attempts ||
                    (record.perfectUnlock && !remoteRec.perfectUnlock)
                ) {
                    pushStageRecordToCloud(record)
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val path = if (e.message?.contains("stageRecords") == true) recordsPath else userDocPath
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.WRITE, path)
            } else {
                Log.w("ProgressSync", "Cloud sync skipped while offline: ${e.message}")
            }
            Result.failure(e)
        }
    }

    private suspend fun pushProgressUpdateToCloud(
        progress: UserProgress,
        isSettingsOnly: Boolean
    ): Result<Unit> {
        val uid = currentSignedInUid() ?: return Result.success(Unit)
        val firestore = db ?: return Result.success(Unit)
        val docRef = firestore.collection("users").document(uid)
        val path = docRef.path

        return try {
            val existingSnap = docRef.get().await()
            if (!existingSnap.exists()) {
                docRef.set(buildUserCreatePayload(uid, progress)).await()
            } else if (isSettingsOnly) {
                docRef.update(buildSettingsUpdatePayload(progress)).await()
            } else {
                // If an older cloud document predates continuousVibrationEnabled, include all mutable fields cleanly
                val hasContinuousField = existingSnap.contains("continuousVibrationEnabled")
                val payload = if (hasContinuousField) {
                    buildProgressOnlyUpdatePayload(progress)
                } else {
                    buildUserFullSyncUpdatePayload(progress)
                }
                docRef.update(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.UPDATE, path)
            } else {
                Log.w("ProgressSync", "Progress cloud push deferred: ${e.message}")
            }
            Result.failure(e)
        }
    }

    private suspend fun pushStageRecordToCloud(record: StageRecordEntity): Result<Unit> {
        val uid = currentSignedInUid() ?: return Result.success(Unit)
        val firestore = db ?: return Result.success(Unit)
        if (!VALID_FIRESTORE_ID_REGEX.matches(record.stageId)) return Result.success(Unit)

        val docRef = firestore.collection("users").document(uid)
            .collection("stageRecords").document(record.stageId)
        val path = docRef.path

        return try {
            val existingSnap = docRef.get().await()
            if (!existingSnap.exists()) {
                val createPayload = mapOf(
                    "stageNumber" to record.stageNumber.coerceIn(1, 1_000_000),
                    "grammarPoint" to record.grammarPoint.ifBlank { "語法題目" }.take(120),
                    "attempts" to record.attempts.coerceIn(1, 100_000),
                    "perfectUnlock" to record.perfectUnlock,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            } else {
                val updatePayload = mapOf(
                    "attempts" to record.attempts.coerceIn(1, 100_000),
                    "perfectUnlock" to record.perfectUnlock,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.WRITE, path)
            } else {
                Log.w("ProgressSync", "StageRecord cloud push deferred: ${e.message}")
            }
            Result.failure(e)
        }
    }

    private fun buildUserCreatePayload(uid: String, progress: UserProgress): Map<String, Any> {
        val safeBest = maxOf(progress.bestStreak, progress.currentStreak).coerceIn(0, 100_000)
        val safeCurrent = progress.currentStreak.coerceIn(0, safeBest)
        return mapOf(
            "userId" to uid,
            "highestUnlockedStage" to progress.highestUnlockedStage.coerceIn(1, 100),
            "completedStageIds" to progress.completedStageIds
                .filter { it in GrammarCurriculum.builtinStageIds }
                .distinct()
                .take(100),
            "unlockedBadgeIds" to progress.unlockedBadgeIds.distinct().take(50),
            "currentStreak" to safeCurrent,
            "bestStreak" to safeBest,
            "totalUnlocks" to progress.totalUnlocks.coerceIn(0, 10_000_000),
            "totalAttempts" to progress.totalAttempts.coerceIn(0, 10_000_000),
            "hapticEnabled" to progress.hapticEnabled,
            "continuousVibrationEnabled" to progress.continuousVibrationEnabled,
            "hapticHintMode" to progress.hapticHintMode.name,
            "furiganaEnabled" to progress.furiganaEnabled,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    private fun buildProgressOnlyUpdatePayload(progress: UserProgress): Map<String, Any> {
        val safeBest = maxOf(progress.bestStreak, progress.currentStreak).coerceIn(0, 100_000)
        val safeCurrent = progress.currentStreak.coerceIn(0, safeBest)
        return mapOf(
            "highestUnlockedStage" to progress.highestUnlockedStage.coerceIn(1, 100),
            "completedStageIds" to progress.completedStageIds
                .filter { it in GrammarCurriculum.builtinStageIds }
                .distinct()
                .take(100),
            "unlockedBadgeIds" to progress.unlockedBadgeIds.distinct().take(50),
            "currentStreak" to safeCurrent,
            "bestStreak" to safeBest,
            "totalUnlocks" to progress.totalUnlocks.coerceIn(0, 10_000_000),
            "totalAttempts" to progress.totalAttempts.coerceIn(0, 10_000_000),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    private fun buildSettingsUpdatePayload(progress: UserProgress): Map<String, Any> = mapOf(
        "hapticEnabled" to progress.hapticEnabled,
        "continuousVibrationEnabled" to progress.continuousVibrationEnabled,
        "hapticHintMode" to progress.hapticHintMode.name,
        "furiganaEnabled" to progress.furiganaEnabled,
        "updatedAt" to FieldValue.serverTimestamp()
    )

    private fun buildUserFullSyncUpdatePayload(progress: UserProgress): Map<String, Any> {
        val safeBest = maxOf(progress.bestStreak, progress.currentStreak).coerceIn(0, 100_000)
        val safeCurrent = progress.currentStreak.coerceIn(0, safeBest)
        return mapOf(
            "highestUnlockedStage" to progress.highestUnlockedStage.coerceIn(1, 100),
            "completedStageIds" to progress.completedStageIds
                .filter { it in GrammarCurriculum.builtinStageIds }
                .distinct()
                .take(100),
            "unlockedBadgeIds" to progress.unlockedBadgeIds.distinct().take(50),
            "currentStreak" to safeCurrent,
            "bestStreak" to safeBest,
            "totalUnlocks" to progress.totalUnlocks.coerceIn(0, 10_000_000),
            "totalAttempts" to progress.totalAttempts.coerceIn(0, 10_000_000),
            "hapticEnabled" to progress.hapticEnabled,
            "continuousVibrationEnabled" to progress.continuousVibrationEnabled,
            "hapticHintMode" to progress.hapticHintMode.name,
            "furiganaEnabled" to progress.furiganaEnabled,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    private fun parseRemoteUserProgress(doc: DocumentSnapshot): UserProgress? {
        val data = doc.data ?: return null
        val builtinCount = GrammarCurriculum.stages.size.coerceAtLeast(1)
        val highest = ((data["highestUnlockedStage"] as? Number)?.toInt() ?: 1).coerceIn(1, builtinCount)
        val completed = (data["completedStageIds"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it in GrammarCurriculum.builtinStageIds }
            .orEmpty()
        val badges = (data["unlockedBadgeIds"] as? List<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        val bestStreak = ((data["bestStreak"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val currentStreak = ((data["currentStreak"] as? Number)?.toInt() ?: 0).coerceIn(0, bestStreak)
        val totalUnlocks = ((data["totalUnlocks"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val totalAttempts = ((data["totalAttempts"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)

        return UserProgress(
            highestUnlockedStage = highest,
            completedStageIds = completed,
            unlockedBadgeIds = badges,
            currentStreak = currentStreak,
            bestStreak = bestStreak,
            totalUnlocks = totalUnlocks,
            totalAttempts = totalAttempts,
            hapticEnabled = (data["hapticEnabled"] as? Boolean) ?: true,
            continuousVibrationEnabled = (data["continuousVibrationEnabled"] as? Boolean) ?: false,
            hapticHintMode = HapticHintMode.fromRaw(data["hapticHintMode"] as? String),
            furiganaEnabled = (data["furiganaEnabled"] as? Boolean) ?: true
        )
    }

    private fun parseRemoteStageRecord(doc: DocumentSnapshot): StageRecordEntity? {
        val data = doc.data ?: return null
        val stageId = doc.id
        if (stageId.isBlank()) return null
        val stageNumber = ((data["stageNumber"] as? Number)?.toInt() ?: 1).coerceIn(1, 1_000_000)
        val grammarPoint = (data["grammarPoint"] as? String).orEmpty().take(120)
        val attempts = ((data["attempts"] as? Number)?.toInt() ?: 1).coerceIn(1, 100_000)
        val perfectUnlock = (data["perfectUnlock"] as? Boolean) ?: false
        return StageRecordEntity(
            stageId = stageId,
            stageNumber = stageNumber,
            grammarPoint = grammarPoint,
            attempts = attempts,
            perfectUnlock = perfectUnlock
        )
    }

    private fun UserProgress.toEntity(): UserProgressEntity = UserProgressEntity(
        id = 1,
        highestUnlockedStage = highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size.coerceAtLeast(1)),
        completedStageIdsCsv = completedStageIds
            .filter { it in GrammarCurriculum.builtinStageIds }
            .distinct()
            .joinToString(","),
        unlockedBadgeIdsCsv = unlockedBadgeIds.distinct().take(50).joinToString(","),
        currentStreak = currentStreak,
        bestStreak = bestStreak,
        totalUnlocks = totalUnlocks,
        totalAttempts = totalAttempts,
        hapticEnabled = hapticEnabled,
        continuousVibrationEnabled = continuousVibrationEnabled,
        hapticHintMode = hapticHintMode.name,
        furiganaEnabled = furiganaEnabled,
        updatedAtMillis = System.currentTimeMillis()
    )

    private fun UserProgressEntity.toDomain(): UserProgress = UserProgress(
        highestUnlockedStage = highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size.coerceAtLeast(1)),
        completedStageIds = completedStageIdsCsv
            .split(",")
            .filter { it.isNotBlank() && it in GrammarCurriculum.builtinStageIds },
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
