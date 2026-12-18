package space.mtlglabs.pocketops

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import space.mtlglabs.pocketops.data.security.BiometricHelper
import space.mtlglabs.pocketops.data.security.BiometricOutcome
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.ui.NavTab
import space.mtlglabs.pocketops.ui.PocketOpsUiState
import space.mtlglabs.pocketops.ui.PocketOpsViewModel
import space.mtlglabs.pocketops.ui.components.PinChallengeDialog
import space.mtlglabs.pocketops.ui.screens.AuditHistoryScreen
import space.mtlglabs.pocketops.ui.screens.DecisionDetailScreen
import space.mtlglabs.pocketops.ui.screens.MobileSettingsScreen
import space.mtlglabs.pocketops.ui.screens.QueueScreen
import space.mtlglabs.pocketops.ui.theme.PocketOpsTheme

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as PocketOpsApp
        val factory = PocketOpsViewModel.factory(
            repository = app.syncRepository,
            pinHasher = app.pinHasher,
            settingsStore = app.settingsStore
        )

        setContent {
            PocketOpsTheme {
                val vm: PocketOpsViewModel = viewModel(factory = factory)
                val state by vm.uiState.collectAsStateWithLifecycle()

                PocketOpsRoot(
                    state = state,
                    activity = this,
                    vm = vm
                )
            }
        }
    }
}

@Composable
private fun PocketOpsRoot(
    state: PocketOpsUiState,
    activity: FragmentActivity,
    vm: PocketOpsViewModel
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearSnackbar()
        }
    }

    val selected = state.selectedApproval
    BackHandler(enabled = selected != null) {
        vm.closeApprovalDetail()
    }

    state.pinChallenge?.let { challenge ->
        PinChallengeDialog(
            challenge = challenge,
            onSubmitPin = vm::submitPin,
            onDismiss = vm::dismissPinChallenge
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (selected == null) {
                NavigationBar {
                    NavigationBarItem(
                        selected = state.activeTab == NavTab.QUEUE,
                        onClick = { vm.selectTab(NavTab.QUEUE) },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (state.pendingQueueCount > 0) {
                                        Badge { Text("${state.pendingQueueCount}") }
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Inbox, contentDescription = "Approval Queue")
                            }
                        },
                        label = { Text("Queue", maxLines = 1, softWrap = false) }
                    )
                    NavigationBarItem(
                        selected = state.activeTab == NavTab.HISTORY,
                        onClick = { vm.selectTab(NavTab.HISTORY) },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (state.pendingSyncCount > 0) {
                                        Badge { Text("${state.pendingSyncCount}") }
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = "Audit History")
                            }
                        },
                        label = { Text("Audit", maxLines = 1, softWrap = false) }
                    )
                    NavigationBarItem(
                        selected = state.activeTab == NavTab.SETTINGS,
                        onClick = { vm.selectTab(NavTab.SETTINGS) },
                        icon = { Icon(Icons.Rounded.Tune, contentDescription = "Relay Settings") },
                        label = { Text("Settings", maxLines = 1, softWrap = false) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (selected != null) {
                DecisionDetailScreen(
                    approval = selected,
                    isSubmitting = state.isSubmitting,
                    onBack = vm::closeApprovalDetail,
                    onApproveClick = { action, editedReply ->
                        vm.requestDecision(
                            approval = selected,
                            action = action,
                            editedReply = editedReply,
                            launchBiometric = { onBioSuccess, onFallbackToPin ->
                                BiometricHelper.authenticate(
                                    activity = activity,
                                    title = "Authorize Critical Workflow",
                                    subtitle = selected.title
                                ) { outcome ->
                                    when (outcome) {
                                        BiometricOutcome.Authenticated -> onBioSuccess()
                                        BiometricOutcome.UsePinFallback -> onFallbackToPin()
                                        is BiometricOutcome.Error -> onFallbackToPin()
                                    }
                                }
                            }
                        )
                    },
                    onRejectClick = { reason ->
                        vm.requestDecision(
                            approval = selected,
                            action = DecisionAction.REJECT,
                            editedReply = "",
                            reason = reason
                        )
                    }
                )
            } else {
                when (state.activeTab) {
                    NavTab.QUEUE -> QueueScreen(
                        state = state,
                        onSelectCategory = vm::selectCategory,
                        onToggleCriticalOnly = vm::toggleCriticalOnly,
                        onSearchChange = vm::updateSearchQuery,
                        onRefresh = vm::refresh,
                        onFlushOutbox = vm::flushOutboxNow,
                        onInjectSample = { vm.injectSampleEvent("random") },
                        onOpenApproval = vm::openApproval
                    )
                    NavTab.HISTORY -> AuditHistoryScreen(
                        state = state,
                        onFlushOutbox = vm::flushOutboxNow
                    )
                    NavTab.SETTINGS -> MobileSettingsScreen(
                        state = state,
                        onSaveRelayConfig = vm::updateRelayConfig,
                        onTestConnection = { url, token -> vm.testRelayConnection(url, token) },
                        onUpdatePin = vm::updatePin,
                        onToggleBiometric = vm::setBiometricEnabled,
                        onToggleOffline = vm::setSimulateOffline,
                        onInjectSampleEvent = { vm.injectSampleEvent("random") }
                    )
                }
            }
        }
    }
}
