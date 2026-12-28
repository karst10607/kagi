package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.ProgressRepository
import com.example.haptics.LockHapticEngine
import com.example.ui.screens.BadgesAndSettingsScreen
import com.example.ui.screens.PracticeScreen
import com.example.ui.screens.StagesScreen
import com.example.ui.theme.LocalKagiColors

private enum class AppTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    PRACTICE(R.string.nav_practice, Icons.Filled.Key, Icons.Outlined.Key, "tab_practice"),
    STAGES(R.string.nav_stages, Icons.Filled.LockOpen, Icons.Outlined.LockOpen, "tab_stages"),
    BADGES(R.string.nav_badges, Icons.Filled.EmojiEvents, Icons.Outlined.EmojiEvents, "tab_badges")
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val hapticEngine = remember(context) { LockHapticEngine(context) }
    val kagiColors = LocalKagiColors.current

    val viewModel: GrammarLockViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                GrammarLockViewModel(repository = ProgressRepository(app))
            }
        }
    )

    val bundle by viewModel.progressBundle.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(AppTab.PRACTICE) }

    BackHandler(enabled = currentTab != AppTab.PRACTICE) {
        currentTab = AppTab.PRACTICE
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        if (useNavRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    Spacer(modifier = Modifier.height(16.dp))
                    AppTab.entries.forEach { tab ->
                        val selected = tab == currentTab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = stringResource(tab.labelRes)
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                selectedTextColor = kagiColors.brassBright,
                                indicatorColor = kagiColors.brass
                            ),
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    ShellTabContent(
                        bundle = bundle,
                        session = session,
                        currentTab = currentTab,
                        hapticEngine = hapticEngine,
                        viewModel = viewModel,
                        onSwitchTab = { currentTab = it }
                    )
                }
            }
        } else {
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedTextColor = kagiColors.brassBright,
                                    indicatorColor = kagiColors.brass,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            ) { innerPadding ->
                ShellTabContent(
                    bundle = bundle,
                    session = session,
                    currentTab = currentTab,
                    hapticEngine = hapticEngine,
                    viewModel = viewModel,
                    onSwitchTab = { currentTab = it },
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}

@Composable
private fun ShellTabContent(
    bundle: LocalProgressBundle,
    session: PracticeSessionState,
    currentTab: AppTab,
    hapticEngine: LockHapticEngine,
    viewModel: GrammarLockViewModel,
    onSwitchTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = bundle.progress
    val highestUnlocked = progress.highestUnlockedStage

    when (currentTab) {
        AppTab.PRACTICE -> {
            PracticeScreen(
                bundle = bundle,
                session = session,
                hapticEngine = hapticEngine,
                onSelectOption = { viewModel.selectOptionIndex(it) },
                onUnlockAttempt = { stage ->
                    viewModel.submitUnlockAttempt(
                        stage = stage,
                        bundle = bundle,
                        onUnlocked = { hapticEngine.playUnlockSuccess(progress.hapticEnabled) },
                        onJammed = { hapticEngine.playLockJam(progress.hapticEnabled) }
                    )
                },
                onNavigateStage = { targetStage ->
                    viewModel.openStage(targetStage, highestUnlocked)
                },
                onNextStage = {
                    viewModel.advanceToNextStage(highestUnlocked)
                },
                onReplayStage = {
                    viewModel.replayCurrentStage()
                },
                onToggleFurigana = {
                    viewModel.updateFuriganaEnabled(!progress.furiganaEnabled, progress)
                },
                onToggleContinuousVibration = {
                    viewModel.updateContinuousVibrationEnabled(
                        !progress.continuousVibrationEnabled,
                        progress
                    )
                },
                onSelectHintMode = { mode ->
                    viewModel.updateHapticHintMode(mode, progress)
                },
                onOpenStagesTab = { onSwitchTab(AppTab.STAGES) },
                onOpenBadgesTab = { onSwitchTab(AppTab.BADGES) },
                modifier = modifier
            )
        }

        AppTab.STAGES -> {
            StagesScreen(
                bundle = bundle,
                activeStageNumber = session.activeStageNumber,
                onSelectStage = { stageNum ->
                    viewModel.openStage(stageNum, highestUnlocked)
                    onSwitchTab(AppTab.PRACTICE)
                },
                modifier = modifier
            )
        }

        AppTab.BADGES -> {
            BadgesAndSettingsScreen(
                bundle = bundle,
                hapticEngine = hapticEngine,
                onToggleHaptic = { enabled ->
                    viewModel.updateHapticEnabled(enabled, progress)
                },
                onToggleContinuousVibration = { enabled ->
                    viewModel.updateContinuousVibrationEnabled(enabled, progress)
                },
                onSelectHintMode = { mode ->
                    viewModel.updateHapticHintMode(mode, progress)
                },
                onToggleFurigana = { enabled ->
                    viewModel.updateFuriganaEnabled(enabled, progress)
                },
                onResetProgress = {
                    viewModel.resetProgress(progress)
                },
                modifier = modifier
            )
        }
    }
}
