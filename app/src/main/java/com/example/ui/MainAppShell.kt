package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.ProgressRepository
import com.example.data.UiState
import com.example.data.signOut
import com.example.haptics.LockHapticEngine
import com.example.ui.screens.BadgesAndSettingsScreen
import com.example.ui.screens.PracticeScreen
import com.example.ui.screens.StagesScreen
import com.example.ui.theme.LocalKagiColors
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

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
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        val uid = user.uid
        key(uid) {
            AuthenticatedAppShell(
                currentUserId = uid,
                userDisplayName = user.displayName.orEmpty(),
                userEmail = user.email.orEmpty()
            )
        }
    }
}

@Composable
private fun AuthenticatedAppShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val hapticEngine = remember(context) { LockHapticEngine(context) }
    val kagiColors = LocalKagiColors.current

    val viewModel: GrammarLockViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                GrammarLockViewModel(
                    repository = ProgressRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val cloudState by viewModel.cloudState.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(AppTab.PRACTICE) }

    // Return to primary Practice screen on system back from secondary tabs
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
                        cloudState = cloudState,
                        session = session,
                        currentTab = currentTab,
                        hapticEngine = hapticEngine,
                        userDisplayName = userDisplayName,
                        userEmail = userEmail,
                        viewModel = viewModel,
                        onSwitchTab = { currentTab = it },
                        onSignOut = {
                            signOut(credentialManager = credentialManager, scope = scope)
                        }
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
                    cloudState = cloudState,
                    session = session,
                    currentTab = currentTab,
                    hapticEngine = hapticEngine,
                    userDisplayName = userDisplayName,
                    userEmail = userEmail,
                    viewModel = viewModel,
                    onSwitchTab = { currentTab = it },
                    onSignOut = {
                        signOut(credentialManager = credentialManager, scope = scope)
                    },
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}

@Composable
private fun ShellTabContent(
    cloudState: UiState<CloudProgressBundle>,
    session: PracticeSessionState,
    currentTab: AppTab,
    hapticEngine: LockHapticEngine,
    userDisplayName: String,
    userEmail: String,
    viewModel: GrammarLockViewModel,
    onSwitchTab: (AppTab) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val kagiColors = LocalKagiColors.current

    when (cloudState) {
        is UiState.Loading -> {
            Box(
                modifier = modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = kagiColors.brass,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "正在同步解鎖進度與徽章…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        is UiState.Error -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "雲端進度同步發生異常",
                        style = MaterialTheme.typography.titleMedium,
                        color = kagiColors.vermilion
                    )
                    Text(
                        text = cloudState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = onSignOut) {
                        Text(stringResource(R.string.sign_out_action))
                    }
                }
            }
        }

        is UiState.Success -> {
            val bundle = cloudState.data
            val progress = bundle.progress
            val highestUnlocked = progress.highestUnlockedStage.toInt()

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
                        userDisplayName = userDisplayName,
                        userEmail = userEmail,
                        onToggleHaptic = { enabled ->
                            viewModel.updateHapticEnabled(enabled, progress)
                        },
                        onSelectHintMode = { mode ->
                            viewModel.updateHapticHintMode(mode, progress)
                        },
                        onToggleFurigana = { enabled ->
                            viewModel.updateFuriganaEnabled(enabled, progress)
                        },
                        onSignOut = onSignOut,
                        modifier = modifier
                    )
                }
            }
        }
    }
}
