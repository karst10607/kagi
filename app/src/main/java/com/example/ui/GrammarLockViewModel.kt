package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BadgeDefinition
import com.example.data.CurriculumPack
import com.example.data.CurriculumSyncRepository
import com.example.data.CurriculumSyncResult
import com.example.data.GrammarCurriculum
import com.example.data.GrammarStage
import com.example.data.HapticHintMode
import com.example.data.LocalPackImportResult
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
    val activeStageId: String = GrammarCurriculum.stages.first().id,
    val selectedOptionIndex: Int = 0,
    val attemptsOnCurrentStage: Int = 0,
    val lockFeedback: LockFeedbackState = LockFeedbackState.IDLE,
    val newlyEarnedBadges: List<BadgeDefinition> = emptyList(),
    val statusBannerMessage: String? = null
)

data class CurriculumSyncUiState(
    val isSyncing: Boolean = false,
    val syncedVersion: Int = 0,
    val lastSyncedAtMillis: Long = 0L,
    val lastCheckedAtMillis: Long = 0L,
    val statusMessage: String? = null
)

class GrammarLockViewModel(
    private val progressRepository: ProgressRepository,
    private val curriculumRepository: CurriculumSyncRepository
) : ViewModel() {

    private var hasSyncedInitialStage = false

    val progressBundle: StateFlow<LocalProgressBundle> = combine(
        progressRepository.observeUserProgress(),
        progressRepository.observeStageRecords()
    ) { progress, records ->
        if (!hasSyncedInitialStage && (progress.completedStageIds.isNotEmpty() || progress.highestUnlockedStage > 1)) {
            hasSyncedInitialStage = true
            val startStage = GrammarCurriculum.stageByNumber(
                progress.highestUnlockedStage.coerceIn(1, GrammarCurriculum.stages.size)
            )
            _sessionState.update { current ->
                if (current.lockFeedback == LockFeedbackState.IDLE && current.attemptsOnCurrentStage == 0) {
                    current.copy(activeStageId = startStage.id, selectedOptionIndex = 0)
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

    val allPacks: StateFlow<List<CurriculumPack>> = curriculumRepository.observeAllPacks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = listOf(GrammarCurriculum.builtinPack)
        )

    val allStages: StateFlow<List<GrammarStage>> = curriculumRepository.observeAllStages()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = GrammarCurriculum.stages
        )

    private val _syncStatusOverlay = MutableStateFlow<Pair<Boolean, String?>>(false to null)

    val syncUiState: StateFlow<CurriculumSyncUiState> = combine(
        curriculumRepository.observeSyncMeta(),
        _syncStatusOverlay
    ) { meta, (isSyncing, statusMessage) ->
        CurriculumSyncUiState(
            isSyncing = isSyncing,
            syncedVersion = meta.syncedVersion,
            lastSyncedAtMillis = meta.lastSyncedAtMillis,
            lastCheckedAtMillis = meta.lastCheckedAtMillis,
            statusMessage = statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = CurriculumSyncUiState()
    )

    private val _sessionState = MutableStateFlow(PracticeSessionState())
    val sessionState: StateFlow<PracticeSessionState> = _sessionState.asStateFlow()

    init {
        viewModelScope.launch {
            progressRepository.ensureInitialized()
            // Background offline-safe curriculum check & cloud progress sync
            checkCurriculumUpdates(forceRefresh = false)
            progressRepository.syncWithCloudIfSignedIn()
        }
    }

    fun selectOptionIndex(index: Int, optionCount: Int = 4) {
        val maxIdx = (optionCount - 1).coerceAtLeast(0)
        val clamped = index.coerceIn(0, maxIdx)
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

    fun openStage(stage: GrammarStage, highestUnlockedStage: Int) {
        if (stage.isBuiltinCore && stage.stageNumber > highestUnlockedStage) {
            _sessionState.update {
                it.copy(statusBannerMessage = "請先解鎖內建第 $highestUnlockedStage 關，才能開啟後續基礎語法鎖。")
            }
            return
        }
        _sessionState.value = PracticeSessionState(
            activeStageId = stage.id,
            selectedOptionIndex = 0,
            attemptsOnCurrentStage = 0,
            lockFeedback = LockFeedbackState.IDLE
        )
    }

    fun navigateRelativeInPack(
        currentStage: GrammarStage,
        delta: Int,
        stages: List<GrammarStage>,
        highestUnlockedStage: Int
    ) {
        val packStages = stages.filter { it.packId == currentStage.packId }
        val currentIdx = packStages.indexOfFirst { it.id == currentStage.id }
        if (currentIdx == -1) return
        val targetStage = packStages.getOrNull(currentIdx + delta) ?: return
        openStage(targetStage, highestUnlockedStage)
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
                val newBadgeIds = progressRepository.recordUnlockSuccess(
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
                progressRepository.recordWrongAttempt(bundle.progress)
            }
        }
    }

    fun advanceToNextStage(
        currentStage: GrammarStage,
        stages: List<GrammarStage>,
        highestUnlockedStage: Int
    ) {
        val packStages = stages.filter { it.packId == currentStage.packId }
        val currentIdx = packStages.indexOfFirst { it.id == currentStage.id }
        if (currentIdx == -1) return
        val nextStage = packStages.getOrNull(currentIdx + 1) ?: return
        val allowedMax = if (currentStage.isBuiltinCore) {
            maxOf(highestUnlockedStage, nextStage.stageNumber)
        } else {
            highestUnlockedStage
        }
        openStage(nextStage, allowedMax)
    }

    fun replayCurrentStage() {
        val stageId = _sessionState.value.activeStageId
        _sessionState.value = PracticeSessionState(
            activeStageId = stageId,
            selectedOptionIndex = 0,
            attemptsOnCurrentStage = 0,
            lockFeedback = LockFeedbackState.IDLE
        )
    }

    fun checkCurriculumUpdates(forceRefresh: Boolean = true) {
        if (_syncStatusOverlay.value.first) return
        viewModelScope.launch {
            _syncStatusOverlay.value = true to if (forceRefresh) "正在檢查雲端與私人題庫更新…" else null
            val message = when (val result = curriculumRepository.checkAndSyncCurriculum(forceRefresh)) {
                is CurriculumSyncResult.Updated -> {
                    val personalNote = if (result.personalPacksSynced > 0) {
                        "（含 ${result.personalPacksSynced} 個個人私人題庫包）"
                    } else {
                        ""
                    }
                    "已同步題庫 v${result.version}：更新 ${result.downloadedPacks} 包、${result.totalCachedStages} 題$personalNote，支援離線遊玩"
                }
                is CurriculumSyncResult.UpToDate ->
                    if (forceRefresh) {
                        "已是最新題庫（v${result.version}，本機快取共 ${result.cachedPacks} 個擴充題庫包）"
                    } else {
                        null
                    }
                CurriculumSyncResult.NoRemoteCatalog ->
                    if (forceRefresh) {
                        "雲端尚未發布公開題庫包；可透過「匯入本機題庫（.json）」建立個人專屬題庫。"
                    } else {
                        null
                    }
                is CurriculumSyncResult.OfflineOrError ->
                    if (forceRefresh) result.message else null
            }
            _syncStatusOverlay.value = false to message
        }
    }

    fun importLocalPackJson(rawJson: String, onComplete: (String) -> Unit = {}) {
        if (_syncStatusOverlay.value.first) return
        viewModelScope.launch {
            _syncStatusOverlay.value = true to "正在解析並匯入題庫檔…"
            val message = when (
                val result = curriculumRepository.importPackFromJson(
                    rawJson = rawJson,
                    syncToPersonalCloudIfSignedIn = true
                )
            ) {
                is LocalPackImportResult.Imported -> {
                    if (result.syncedToPersonalCloud) {
                        "已匯入「${result.packTitle}」（${result.stageCount} 題），並同步至您的個人私人雲端（僅本人可見）。"
                    } else {
                        result.note ?: "已匯入「${result.packTitle}」（${result.stageCount} 題）至本機離線題庫。"
                    }
                }
                is LocalPackImportResult.Failed -> "匯入失敗：${result.message}"
            }
            _syncStatusOverlay.value = false to message
            onComplete(message)
        }
    }

    fun deleteCustomPack(pack: CurriculumPack, onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            val activeBelongsToPack = allStages.value
                .firstOrNull { it.id == _sessionState.value.activeStageId }
                ?.packId == pack.packId
            val result = curriculumRepository.deleteCustomOrLocalPack(pack)
            if (activeBelongsToPack) {
                _sessionState.value = PracticeSessionState(
                    activeStageId = GrammarCurriculum.stages.first().id
                )
            }
            val msg = if (result.isSuccess) {
                "已移除題庫包「${pack.title}」。"
            } else {
                "已從本機移除「${pack.title}」（雲端刪除將於下次連線同步）。"
            }
            _syncStatusOverlay.value = false to msg
            onComplete(msg)
        }
    }

    fun syncCloudProgressNow(onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            val result = progressRepository.syncWithCloudIfSignedIn()
            if (result.isSuccess) {
                onComplete("雲端與本機進度已完成雙向同步")
            } else {
                onComplete("目前離線或同步失敗，進度已安全保留於本機")
            }
        }
    }

    fun updateHapticEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            progressRepository.updateSettings(
                existingProgress = currentProgress,
                hapticEnabled = enabled
            )
        }
    }

    fun updateContinuousVibrationEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            progressRepository.updateSettings(
                existingProgress = currentProgress,
                continuousVibrationEnabled = enabled
            )
        }
    }

    fun updateHapticHintMode(mode: HapticHintMode, currentProgress: UserProgress) {
        viewModelScope.launch {
            progressRepository.updateSettings(
                existingProgress = currentProgress,
                hapticHintMode = mode
            )
        }
    }

    fun updateFuriganaEnabled(enabled: Boolean, currentProgress: UserProgress) {
        viewModelScope.launch {
            progressRepository.updateSettings(
                existingProgress = currentProgress,
                furiganaEnabled = enabled
            )
        }
    }

    fun resetProgress(currentProgress: UserProgress) {
        viewModelScope.launch {
            progressRepository.resetAllProgress(currentProgress)
            _sessionState.value = PracticeSessionState(activeStageId = GrammarCurriculum.stages.first().id)
        }
    }
}
