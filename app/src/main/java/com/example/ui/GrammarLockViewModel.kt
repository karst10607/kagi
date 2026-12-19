package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BadgeDefinition
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.HapticHintMode
import com.example.data.ProgressRepository
import com.example.data.StageRecord
import com.example.data.UiState
import com.example.data.UserProgress
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CloudProgressBundle(
    val progress: UserProgress,
    val stageRecords: List<StageRecord>
)

enum class LockFeedbackState {
    IDLE,
    UNLOCKED,
    JAMMED
}

data class PracticeSessionState(
    val activeStageNumber: Int = 1,
    val selectedOptionIndex: Int = 0,
    val attemptsOnCurrentStage: Int = 0,
    val lockFeedback: LockFeedbackState = LockFeedbackState.IDLE,
    val newlyEarnedBadges: List<BadgeDefinition> = emptyList(),
    val statusBannerMessage: String? = null,
    val isSubmitting: Boolean = false
)

class GrammarLockViewModel(
    private val repository: ProgressRepository,
    private val currentUserId: String
) : ViewModel() {

    private var hasSyncedInitialStage = false

    val cloudState: StateFlow<UiState<CloudProgressBundle>> = combine(
        repository.observeUserProgress(currentUserId),
        repository.observeStageRecords(currentUserId)
    ) { progress, records ->
        if (!hasSyncedInitialStage && progress.userId.isNotBlank()) {
            hasSyncedInitialStage = true
            val startStage = progress.highestUnlockedStage.toInt()
                .coerceIn(1, GrammarCurriculum.stages.size)
            _sessionState.update { current ->
                if (current.lockFeedback == LockFeedbackState.IDLE && current.attemptsOnCurrentStage == 0) {
                    current.copy(activeStageNumber = startStage, selectedOptionIndex = 0)
                } else {
                    current
                }
            }
        }
        UiState.Success(CloudProgressBundle(progress, records)) as UiState<CloudProgressBundle>
    }.catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing user progress", rootError)
        emit(UiState.Error(rootError.message ?: "無法載入雲端解鎖進度，請確認網路連線。"))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading
    )

    private val _sessionState = MutableStateFlow(PracticeSessionState())
    val sessionState: StateFlow<PracticeSessionState> = _sessionState.asStateFlow()

    init {
        viewModelScope.launch {
            val result = repository.ensureUserProgressInitialized(currentUserId)
            result.onFailure { err ->
                Log.w(TAG, "Initial progress bootstrap warning: ${err.message}")
            }
        }
    }

    fun selectOptionIndex(index: Int) {
        val clamped = index.coerceIn(0, 3)
        _sessionState.update { current ->
            if (current.lockFeedback == LockFeedbackState.UNLOCKED) {
                current
            } else {
                current.copy(
                    selectedOptionIndex = clamped,
                    lockFeedback = if (current.lockFeedback == LockFeedbackState.JAMMED) {
                        LockFeedbackState.IDLE
                    } else {
                        current.lockFeedback
                    },
                    statusBannerMessage = null
                )
            }
        }
    }

    fun openStage(stageNumber: Int, highestUnlockedStage: Int) {
        val clamped = stageNumber.coerceIn(1, GrammarCurriculum.stages.size)
        if (clamped > highestUnlockedStage) {
            _sessionState.update {
                it.copy(statusBannerMessage = "請先解鎖第 $highestUnlockedStage 關，才能開啟後續語法鎖。")
            }
            return
        }
        _sessionState.value = PracticeSessionState(
            activeStageNumber = clamped,
            selectedOptionIndex = 0,
            attemptsOnCurrentStage = 0,
            lockFeedback = LockFeedbackState.IDLE
        )
    }

    fun submitUnlockAttempt(
        stage: GrammarStage,
        bundle: CloudProgressBundle,
        onUnlocked: () -> Unit,
        onJammed: () -> Unit
    ) {
        val current = _sessionState.value
        if (current.isSubmitting || current.lockFeedback == LockFeedbackState.UNLOCKED) return

        val attemptCount = current.attemptsOnCurrentStage + 1
        val isCorrect = current.selectedOptionIndex == stage.correctOptionIndex

        if (isCorrect) {
            onUnlocked()
            _sessionState.update {
                it.copy(
                    attemptsOnCurrentStage = attemptCount,
                    lockFeedback = LockFeedbackState.UNLOCKED,
                    isSubmitting = true,
                    statusBannerMessage = null
                )
            }
            viewModelScope.launch {
                val res = repository.recordUnlockSuccess(
                    userId = currentUserId,
                    stage = stage,
                    attemptsForThisRun = attemptCount,
                    existingProgress = bundle.progress,
                    existingRecords = bundle.stageRecords
                )
                res.onSuccess { newBadgeIds ->
                    val newBadges = GrammarCurriculum.badges.filter { it.id in newBadgeIds }
                    _sessionState.update {
                        it.copy(
                            isSubmitting = false,
                            newlyEarnedBadges = newBadges
                        )
                    }
                }.onFailure { err ->
                    _sessionState.update {
                        it.copy(
                            isSubmitting = false,
                            statusBannerMessage = "已解鎖本關，但雲端同步發生錯誤：${err.localizedMessage ?: "請稍後重試"}"
                        )
                    }
                }
            }
        } else {
            onJammed()
            _sessionState.update {
                it.copy(
                    attemptsOnCurrentStage = attemptCount,
                    lockFeedback = LockFeedbackState.JAMMED,
                    statusBannerMessage = "鎖芯卡榫未對齊！再轉動轉盤感受頻率變化並確認句意。"
                )
            }
            viewModelScope.launch {
                repository.recordWrongAttempt(
                    userId = currentUserId,
                    existingProgress = bundle.progress
                )
            }
        }
    }

    fun advanceToNextStage(highestUnlockedStage: Int) {
        val currentStage = _sessionState.value.activeStageNumber
        val next = (currentStage + 1).coerceAtMost(GrammarCurriculum.stages.size)
        val allowedMax = maxOf(highestUnlockedStage, next)
        openStage(next, allowedMax)
    }

    fun replayCurrentStage() {
        val stageNum = _sessionState.value.activeStageNumber
        _sessionState.value = PracticeSessionState(
            activeStageNumber = stageNum,
            selectedOptionIndex = 0,
            attemptsOnCurrentStage = 0,
            lockFeedback = LockFeedbackState.IDLE
        )
    }

    fun updateHapticEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            val res = repository.updateSettings(
                userId = currentUserId,
                hapticEnabled = enabled,
                hapticHintMode = currentProgress.resolvedHintMode(),
                furiganaEnabled = currentProgress.furiganaEnabled
            )
            res.onFailure { err ->
                _sessionState.update {
                    it.copy(statusBannerMessage = "設定儲存失敗：${err.localizedMessage ?: "未知錯誤"}")
                }
            }
        }
    }

    fun updateHapticHintMode(mode: HapticHintMode, currentProgress: UserProgress) {
        viewModelScope.launch {
            val res = repository.updateSettings(
                userId = currentUserId,
                hapticEnabled = currentProgress.hapticEnabled,
                hapticHintMode = mode,
                furiganaEnabled = currentProgress.furiganaEnabled
            )
            res.onFailure { err ->
                _sessionState.update {
                    it.copy(statusBannerMessage = "模式切換失敗：${err.localizedMessage ?: "未知錯誤"}")
                }
            }
        }
    }

    fun updateFuriganaEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            val res = repository.updateSettings(
                userId = currentUserId,
                hapticEnabled = currentProgress.hapticEnabled,
                hapticHintMode = currentProgress.resolvedHintMode(),
                furiganaEnabled = enabled
            )
            res.onFailure { err ->
                _sessionState.update {
                    it.copy(statusBannerMessage = "設定儲存失敗：${err.localizedMessage ?: "未知錯誤"}")
                }
            }
        }
    }

    fun clearBanner() {
        _sessionState.update { it.copy(statusBannerMessage = null) }
    }

    private companion object {
        const val TAG = "GrammarLockVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
