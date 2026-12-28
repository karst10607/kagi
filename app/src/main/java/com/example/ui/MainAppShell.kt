package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.auth.attemptSilentGoogleSignIn
import com.example.auth.launchInteractiveGoogleSignIn
import com.example.auth.signOutGoogleCloud
import com.example.data.CloudUserInfo
import com.example.data.CurriculumPack
import com.example.data.CurriculumSyncRepository
import com.example.data.GrammarStage
import com.example.data.ProgressRepository
import com.example.haptics.LockHapticEngine
import com.example.ui.screens.BadgesAndSettingsScreen
import com.example.ui.screens.PracticeScreen
import com.example.ui.screens.StagesScreen
import com.example.ui.theme.LocalKagiColors
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val coroutineScope = rememberCoroutineScope()
    val kagiColors = LocalKagiColors.current

    val viewModel: GrammarLockViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                GrammarLockViewModel(
                    progressRepository = ProgressRepository(app),
                    curriculumRepository = CurriculumSyncRepository(app)
                )
            }
        }
    )

    var cloudUser by remember { mutableStateOf<CloudUserInfo?>(readCurrentCloudUser()) }
    var cloudAuthMessage by remember { mutableStateOf<String?>(null) }
    var isCloudAuthBusy by remember { mutableStateOf(false) }

    // Non-blocking auth state observer (offline-first: never blocks startup or gameplay)
    DisposableEffect(Unit) {
        val firebaseAuth = try {
            Firebase.auth
        } catch (_: Exception) {
            null
        }
        val listener = FirebaseAuth.AuthStateListener { auth ->
            val user = auth.currentUser
            cloudUser = user?.let {
                CloudUserInfo(uid = it.uid, displayName = it.displayName, email = it.email)
            }
            if (user != null) {
                viewModel.syncCloudProgressNow()
                viewModel.checkCurriculumUpdates(forceRefresh = false)
            }
        }
        firebaseAuth?.addAuthStateListener(listener)
        onDispose {
            firebaseAuth?.removeAuthStateListener(listener)
        }
    }

    // Best-effort silent reconnect if previously authorized with Google (zero UI disruption)
    LaunchedEffect(Unit) {
        attemptSilentGoogleSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = coroutineScope,
            onAuthSuccess = {
                cloudUser = readCurrentCloudUser()
                viewModel.syncCloudProgressNow()
                viewModel.checkCurriculumUpdates(forceRefresh = false)
            },
            onUnauthenticated = { /* Remain smoothly in offline/local mode */ }
        )
    }

    val bundle by viewModel.progressBundle.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val allPacks by viewModel.allPacks.collectAsStateWithLifecycle()
    val allStages by viewModel.allStages.collectAsStateWithLifecycle()
    val syncUiState by viewModel.syncUiState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(AppTab.PRACTICE) }

    BackHandler(enabled = currentTab != AppTab.PRACTICE) {
        currentTab = AppTab.PRACTICE
    }

    val onSignInCloud = {
        isCloudAuthBusy = true
        cloudAuthMessage = null
        launchInteractiveGoogleSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = coroutineScope,
            onAuthSuccess = {
                isCloudAuthBusy = false
                cloudUser = readCurrentCloudUser()
                viewModel.syncCloudProgressNow { msg -> cloudAuthMessage = msg }
                viewModel.checkCurriculumUpdates(forceRefresh = false)
            },
            onAuthError = { err ->
                isCloudAuthBusy = false
                cloudAuthMessage = err
            },
            onAuthCancelled = {
                isCloudAuthBusy = false
            }
        )
    }

    val onSignOutCloud = {
        isCloudAuthBusy = true
        signOutGoogleCloud(
            credentialManager = credentialManager,
            scope = coroutineScope,
            onSignOutComplete = {
                isCloudAuthBusy = false
                cloudUser = null
                cloudAuthMessage = "已登出雲端帳號，本機進度與離線題庫皆保留。"
            }
        )
    }

    val importPackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val rawText = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            stream.bufferedReader(Charsets.UTF_8).readText()
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (rawText != null) {
                    viewModel.importLocalPackJson(rawText)
                } else {
                    viewModel.importLocalPackJson("")
                }
            }
        }
    }

    val onImportLocalPack = {
        importPackLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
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
                        allPacks = allPacks,
                        allStages = allStages,
                        syncUiState = syncUiState,
                        cloudUser = cloudUser,
                        isCloudAuthBusy = isCloudAuthBusy,
                        cloudAuthMessage = cloudAuthMessage,
                        currentTab = currentTab,
                        hapticEngine = hapticEngine,
                        viewModel = viewModel,
                        onSwitchTab = { currentTab = it },
                        onSignInCloud = onSignInCloud,
                        onSignOutCloud = onSignOutCloud,
                        onSyncCloudProgress = {
                            viewModel.syncCloudProgressNow { msg -> cloudAuthMessage = msg }
                        },
                        onImportLocalPack = onImportLocalPack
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
                    allPacks = allPacks,
                    allStages = allStages,
                    syncUiState = syncUiState,
                    cloudUser = cloudUser,
                    isCloudAuthBusy = isCloudAuthBusy,
                    cloudAuthMessage = cloudAuthMessage,
                    currentTab = currentTab,
                    hapticEngine = hapticEngine,
                    viewModel = viewModel,
                    onSwitchTab = { currentTab = it },
                    onSignInCloud = onSignInCloud,
                    onSignOutCloud = onSignOutCloud,
                    onSyncCloudProgress = {
                        viewModel.syncCloudProgressNow { msg -> cloudAuthMessage = msg }
                    },
                    onImportLocalPack = onImportLocalPack,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}

private fun readCurrentCloudUser(): CloudUserInfo? = try {
    Firebase.auth.currentUser?.let {
        CloudUserInfo(uid = it.uid, displayName = it.displayName, email = it.email)
    }
} catch (_: Exception) {
    null
}

@Composable
private fun ShellTabContent(
    bundle: LocalProgressBundle,
    session: PracticeSessionState,
    allPacks: List<CurriculumPack>,
    allStages: List<GrammarStage>,
    syncUiState: CurriculumSyncUiState,
    cloudUser: CloudUserInfo?,
    isCloudAuthBusy: Boolean,
    cloudAuthMessage: String?,
    currentTab: AppTab,
    hapticEngine: LockHapticEngine,
    viewModel: GrammarLockViewModel,
    onSwitchTab: (AppTab) -> Unit,
    onSignInCloud: () -> Unit,
    onSignOutCloud: () -> Unit,
    onSyncCloudProgress: () -> Unit,
    onImportLocalPack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = bundle.progress
    val highestUnlocked = progress.highestUnlockedStage

    when (currentTab) {
        AppTab.PRACTICE -> {
            PracticeScreen(
                bundle = bundle,
                session = session,
                allPacks = allPacks,
                allStages = allStages,
                hapticEngine = hapticEngine,
                onSelectOption = { idx, count -> viewModel.selectOptionIndex(idx, count) },
                onUnlockAttempt = { stage ->
                    viewModel.submitUnlockAttempt(
                        stage = stage,
                        bundle = bundle,
                        onUnlocked = { hapticEngine.playUnlockSuccess(progress.hapticEnabled) },
                        onJammed = { hapticEngine.playLockJam(progress.hapticEnabled) }
                    )
                },
                onNavigateRelative = { currentStage, delta ->
                    viewModel.navigateRelativeInPack(currentStage, delta, allStages, highestUnlocked)
                },
                onNextStage = { currentStage ->
                    viewModel.advanceToNextStage(currentStage, allStages, highestUnlocked)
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
                allPacks = allPacks,
                allStages = allStages,
                activeStageId = session.activeStageId,
                isSyncing = syncUiState.isSyncing,
                onCheckUpdates = { viewModel.checkCurriculumUpdates(forceRefresh = true) },
                onSelectStage = { stage ->
                    viewModel.openStage(stage, highestUnlocked)
                    onSwitchTab(AppTab.PRACTICE)
                },
                modifier = modifier
            )
        }

        AppTab.BADGES -> {
            BadgesAndSettingsScreen(
                bundle = bundle,
                allPacks = allPacks,
                totalStagesCount = allStages.size,
                syncUiState = syncUiState,
                cloudUser = cloudUser,
                isCloudAuthBusy = isCloudAuthBusy,
                cloudAuthMessage = cloudAuthMessage,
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
                onCheckCurriculumUpdates = {
                    viewModel.checkCurriculumUpdates(forceRefresh = true)
                },
                onImportLocalPack = onImportLocalPack,
                onDeleteCustomPack = { pack ->
                    viewModel.deleteCustomPack(pack)
                },
                onSignInCloud = onSignInCloud,
                onSignOutCloud = onSignOutCloud,
                onSyncCloudProgress = onSyncCloudProgress,
                onResetProgress = {
                    viewModel.resetProgress(progress)
                },
                modifier = modifier
            )
        }
    }
}
