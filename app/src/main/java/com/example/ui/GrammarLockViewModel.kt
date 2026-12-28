package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BadgeDefinition
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.HapticHintMode
import com.example.data.ProgressRepository
import com.example.data.StageRecord
import com.example.data.UserProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LocalProgressBundle(
    val progress: UserProgress = UserProgress(),
    val stageRecords: List<StageRecord> = emptyList()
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
    val statusBannerMessage: String? = null
)

class GrammarLockViewModel(
    private val repository: ProgressRepository
) : ViewModel() {

    private var hasSyncedInitialStage = false

    val progressBundle: StateFlow<LocalProgressBundle> = combine(
        repository.observeUserProgress(),
        repository.observeStageRecords()
    ) { progress, records ->
        if (!hasSyncedInitialStage && (progress.completedStageIds.isNotEmpty() || progress.highestUnlockedStage > 1)) {
            hasSyncedInitialStage = true
            val startStage = progress.highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size)
            _sessionState.update { current ->
                if (current.lockFeedback == LockFeedbackState.IDLE && current.attemptsOnCurrentStage == 0) {
                    current.copy(activeStageNumber = startStage, selectedOptionIndex = 0)
                } else {
                    current
                }
            }
        }
        LocalProgressBundle(progress, records)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = LocalProgressBundle()
    )

    private val _sessionState = MutableStateFlow(PracticeSessionState())
    val sessionState: StateFlow<PracticeSessionState> = _sessionState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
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
        bundle: LocalProgressBundle,
        onUnlocked: () -> Unit,
        onJammed: () -> Unit
    ) {
        val current = _sessionState.value
        if (current.lockFeedback == LockFeedbackState.UNLOCKED) return

        val attemptCount = current.attemptsOnCurrentStage + 1
        val isCorrect = current.selectedOptionIndex == stage.correctOptionIndex

        if (isCorrect) {
            onUnlocked()
            _sessionState.update {
                it.copy(
                    attemptsOnCurrentStage = attemptCount,
                    lockFeedback = LockFeedbackState.UNLOCKED,
                    statusBannerMessage = null
                )
            }
            viewModelScope.launch {
                val newBadgeIds = repository.recordUnlockSuccess(
                    stage = stage,
                    attemptsForThisRun = attemptCount,
                    existingProgress = bundle.progress,
                    existingRecords = bundle.stageRecords
                )
                val newBadges = GrammarCurriculum.badges.filter { it.id in newBadgeIds }
                _sessionState.update { it.copy(newlyEarnedBadges = newBadges) }
            }
        } else {
            onJammed()
            _sessionState.update {
                it.copy(
                    attemptsOnCurrentStage = attemptCount,
                    lockFeedback = LockFeedbackState.JAMMED,
                    statusBannerMessage = "鎖芯卡榫未對齊（選錯重震）！再滑動或旋轉轉盤感受震動頻率變化。"
                )
            }
            viewModelScope.launch {
                repository.recordWrongAttempt(bundle.progress)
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
            repository.updateSettings(
                existingProgress = currentProgress,
                hapticEnabled = enabled
            )
        }
    }

    fun updateContinuousVibrationEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            repository.updateSettings(
                existingProgress = currentProgress,
                continuousVibrationEnabled = enabled
            )
        }
    }

    fun updateHapticHintMode(mode: HapticHintMode, currentProgress: UserProgress) {
        viewModelScope.launch {
            repository.updateSettings(
                existingProgress = currentProgress,
                hapticHintMode = mode
            )
        }
    }

    fun updateFuriganaEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            repository.updateSettings(
                existingProgress = currentProgress,
                furiganaEnabled = enabled
            )
        }
    }

    fun resetProgress(currentProgress: UserProgress) {
        viewModelScope.launch {
            repository.resetAllProgress(currentProgress)
            _sessionState.value = PracticeSessionState(activeStageNumber = 1)
        }
    }
}
