package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ProgressRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("請先使用 Google 帳號登入後再存取雲端進度。")
        check(uid == expectedUserId) { "目前登入帳號已變更，取消寫入操作。" }
        return uid
    }

    fun observeUserProgress(userId: String): Flow<UserProgress> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProgress::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: UserProgress(userId = uid)
                    } else {
                        UserProgress(userId = uid)
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeStageRecords(userId: String): Flow<List<StageRecord>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/stageRecords"
        emitAll(
            db.collection("users").document(uid).collection("stageRecords")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StageRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.stageNumber }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProgressInitialized(userId: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "highestUnlockedStage" to 1L,
                    "completedStageIds" to emptyList<String>(),
                    "unlockedBadgeIds" to emptyList<String>(),
                    "currentStreak" to 0L,
                    "bestStreak" to 0L,
                    "totalUnlocks" to 0L,
                    "totalAttempts" to 0L,
                    "hapticEnabled" to true,
                    "hapticHintMode" to HapticHintMode.FREQUENCY_GUIDE.name,
                    "furiganaEnabled" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordUnlockSuccess(
        userId: String,
        stage: GrammarStage,
        attemptsForThisRun: Int,
        existingProgress: UserProgress,
        existingRecords: List<StageRecord>
    ): Result<List<String>> {
        val userPath = "users/$userId"
        val stagePath = "users/$userId/stageRecords/${stage.id}"
        return try {
            val uid = requireUserId(userId)
            val userDocRef = db.collection("users").document(uid)
            val userSnap = userDocRef.get().await()
            if (!userSnap.exists()) {
                ensureUserProgressInitialized(uid).getOrThrow()
            }

            val firstTry = attemptsForThisRun <= 1
            val updatedCompleted = (existingProgress.completedStageIds + stage.id)
                .distinct()
                .take(100)
            val nextHighest = maxOf(
                existingProgress.highestUnlockedStage.toInt(),
                (stage.stageNumber + 1).coerceAtMost(GrammarCurriculum.stages.size)
            ).coerceIn(1, 100)

            val newCurrentStreak = if (firstTry) {
                (existingProgress.currentStreak.toInt() + 1).coerceAtMost(10000)
            } else {
                0
            }
            val newBestStreak = maxOf(existingProgress.bestStreak.toInt(), newCurrentStreak)
                .coerceIn(0, 10000)
            val newTotalUnlocks = (existingProgress.totalUnlocks.toInt() + 1).coerceAtMost(100000)
            val newTotalAttempts = (existingProgress.totalAttempts.toInt() + 1).coerceAtMost(100000)

            val existingRecord = existingRecords.firstOrNull { it.stageId == stage.id }
            val stageDocRef = userDocRef.collection("stageRecords").document(stage.id)
            val remoteRecordSnap = stageDocRef.get().await()
            val prevPerfectIds = existingRecords
                .filter { it.perfectUnlock }
                .map { it.stageId }
                .toMutableSet()
            val updatedPerfectFlag = (existingRecord?.perfectUnlock == true) || firstTry
            if (updatedPerfectFlag) {
                prevPerfectIds.add(stage.id)
            }

            val updatedBadges = GrammarCurriculum.evaluateUnlockedBadges(
                completedStageIds = updatedCompleted.toSet(),
                bestStreak = newBestStreak,
                perfectStageCount = prevPerfectIds.size
            ).take(50)

            val newlyEarnedBadges = updatedBadges.filterNot { it in existingProgress.unlockedBadgeIds }

            // Update stage record first
            if (!remoteRecordSnap.exists()) {
                val safeGrammarPoint = stage.grammarPoint.take(60).ifBlank { "語法關卡" }
                val createStagePayload = mapOf(
                    "stageNumber" to stage.stageNumber.toLong().coerceIn(1L, 100L),
                    "grammarPoint" to safeGrammarPoint,
                    "attempts" to attemptsForThisRun.toLong().coerceIn(1L, 10000L),
                    "perfectUnlock" to firstTry,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                stageDocRef.set(createStagePayload).await()
            } else {
                val prevAttempts = remoteRecordSnap.getLong("attempts") ?: 0L
                val prevPerfect = remoteRecordSnap.getBoolean("perfectUnlock") ?: false
                val updateStagePayload = mapOf(
                    "attempts" to (prevAttempts + attemptsForThisRun.toLong()).coerceIn(1L, 10000L),
                    "perfectUnlock" to (prevPerfect || firstTry),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                stageDocRef.update(updateStagePayload).await()
            }

            // Partial update on UserProgress (Action 1)
            val progressUpdate = mapOf(
                "highestUnlockedStage" to nextHighest.toLong(),
                "completedStageIds" to updatedCompleted,
                "unlockedBadgeIds" to updatedBadges,
                "currentStreak" to newCurrentStreak.toLong(),
                "bestStreak" to newBestStreak.toLong(),
                "totalUnlocks" to newTotalUnlocks.toLong(),
                "totalAttempts" to newTotalAttempts.toLong(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            userDocRef.update(progressUpdate).await()

            Result.success(newlyEarnedBadges)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$userPath | $stagePath")
            Result.failure(e)
        }
    }

    suspend fun recordWrongAttempt(
        userId: String,
        existingProgress: UserProgress
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val userDocRef = db.collection("users").document(uid)
            val snap = userDocRef.get().await()
            if (!snap.exists()) {
                ensureUserProgressInitialized(uid).getOrThrow()
            }
            val newTotalAttempts = (existingProgress.totalAttempts.toInt() + 1).coerceAtMost(100000)
            userDocRef.update(
                mapOf(
                    "currentStreak" to 0L,
                    "totalAttempts" to newTotalAttempts.toLong(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSettings(
        userId: String,
        hapticEnabled: Boolean,
        hapticHintMode: HapticHintMode,
        furiganaEnabled: Boolean
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val userDocRef = db.collection("users").document(uid)
            val snap = userDocRef.get().await()
            if (!snap.exists()) {
                ensureUserProgressInitialized(uid).getOrThrow()
            }
            userDocRef.update(
                mapOf(
                    "hapticEnabled" to hapticEnabled,
                    "hapticHintMode" to hapticHintMode.name,
                    "furiganaEnabled" to furiganaEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
