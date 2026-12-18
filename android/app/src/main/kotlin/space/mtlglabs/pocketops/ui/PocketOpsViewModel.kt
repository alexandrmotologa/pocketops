package space.mtlglabs.pocketops.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.sse.EventSource
import space.mtlglabs.pocketops.data.remote.RelayClientFactory
import space.mtlglabs.pocketops.data.remote.SseStreamClient
import space.mtlglabs.pocketops.data.security.EncryptedSettingsStore
import space.mtlglabs.pocketops.data.security.PinHasher
import space.mtlglabs.pocketops.data.security.PinVerifyResult
import space.mtlglabs.pocketops.data.sync.SyncRepository
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.AuthMethod
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RelaySettings
import space.mtlglabs.pocketops.domain.RelayUrlValidation
import space.mtlglabs.pocketops.domain.RelayUrlValidator
import space.mtlglabs.pocketops.domain.RiskPolicyEngine
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState

enum class NavTab {
    QUEUE,
    HISTORY,
    SETTINGS
}

data class PinChallengeState(
    val approval: ApprovalItem,
    val action: DecisionAction,
    val editedReply: String,
    val reason: String,
    val errorMessage: String? = null,
    val lockoutSeconds: Long = 0L,
    val lockoutUntilEpochMs: Long = 0L
)

data class PocketOpsUiState(
    val activeTab: NavTab = NavTab.QUEUE,
    val selectedCategory: String = "All",
    val criticalOnly: Boolean = false,
    val searchQuery: String = "",
    val selectedApprovalId: String? = null,
    val approvals: List<ApprovalItem> = emptyList(),
    val filteredApprovals: List<ApprovalItem> = emptyList(),
    val auditEntries: List<AuditEntry> = emptyList(),
    val pendingSyncCount: Int = 0,
    val settings: RelaySettings = RelaySettings(),
    val isRefreshing: Boolean = false,
    val isSubmitting: Boolean = false,
    val sseConnected: Boolean = false,
    val connectionBanner: String? = null,
    val snackbarMessage: String? = null,
    val pinChallenge: PinChallengeState? = null
) {
    val selectedApproval: ApprovalItem?
        get() = approvals.firstOrNull { it.id == selectedApprovalId }

    val pendingQueueCount: Int
        get() = approvals.count { it.status == ApprovalStatus.PENDING }

    val criticalQueueCount: Int
        get() = approvals.count { it.status == ApprovalStatus.PENDING && it.riskTier == RiskTier.CRITICAL }
}

private data class FilterCriteria(
    val tab: NavTab,
    val category: String,
    val criticalOnly: Boolean,
    val searchQuery: String,
    val selectedApprovalId: String?
)

private data class TransientState(
    val isRefreshing: Boolean = false,
    val isSubmitting: Boolean = false,
    val sseConnected: Boolean = false,
    val connectionBanner: String? = null,
    val snackbarMessage: String? = null,
    val pinChallenge: PinChallengeState? = null
)

class PocketOpsViewModel(
    private val repository: SyncRepository,
    private val pinHasher: PinHasher,
    private val settingsFlow: StateFlow<RelaySettings>,
    private val updateSettingsAction: ((RelaySettings) -> RelaySettings) -> Unit,
    private val enableLiveSync: Boolean = true
) : ViewModel() {

    private val filterCriteria = MutableStateFlow(
        FilterCriteria(
            tab = NavTab.QUEUE,
            category = "All",
            criticalOnly = false,
            searchQuery = "",
            selectedApprovalId = null
        )
    )
    private val transient = MutableStateFlow(TransientState())
    private val tickerEpochSec = MutableStateFlow(System.currentTimeMillis() / 1000L)

    private var activeSse: EventSource? = null
    private var sseJob: Job? = null
    private var sseBackoffIndex = 0
    private val sharedSseClient by lazy {
        SseStreamClient(RelayClientFactory.buildOkHttpClient { settingsFlow.value.apiToken })
    }

    val uiState: StateFlow<PocketOpsUiState> = combine(
        repository.approvals,
        repository.auditEntries,
        repository.pendingSyncCount,
        settingsFlow,
        filterCriteria,
        transient,
        tickerEpochSec
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val rawApprovals = values[0] as List<ApprovalItem>
        @Suppress("UNCHECKED_CAST")
        val history = values[1] as List<AuditEntry>
        val pendingSync = values[2] as Int
        val settings = values[3] as RelaySettings
        val criteria = values[4] as FilterCriteria
        val trans = values[5] as TransientState
        val nowMs = (values[6] as Long) * 1000L

        val liveApprovals = rawApprovals.map { item ->
            if (item.status == ApprovalStatus.PENDING) {
                val remSec = ((item.slaExpiresAtEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
                item.copy(
                    slaRemainingSeconds = remSec,
                    slaExpired = remSec <= 0L
                )
            } else {
                item
            }
        }

        val pendingOnly = liveApprovals.filter { it.status == ApprovalStatus.PENDING }
        val filtered = pendingOnly.filter { item ->
            val catOk = criteria.category == "All" || item.category.equals(criteria.category, ignoreCase = true)
            val riskOk = !criteria.criticalOnly || item.riskTier == RiskTier.CRITICAL
            val q = criteria.searchQuery.trim()
            val queryOk = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.workflowName.contains(q, ignoreCase = true) ||
                item.requester.contains(q, ignoreCase = true)
            catOk && riskOk && queryOk
        }

        val resolvedChallenge = trans.pinChallenge?.let { ch ->
            if (ch.lockoutUntilEpochMs > nowMs) {
                val remSec = ((ch.lockoutUntilEpochMs - nowMs) + 999L) / 1000L
                ch.copy(
                    lockoutSeconds = remSec,
                    errorMessage = "PIN locked for ${remSec}s after 5 failed attempts."
                )
            } else if (ch.lockoutUntilEpochMs > 0L) {
                ch.copy(lockoutSeconds = 0L, lockoutUntilEpochMs = 0L, errorMessage = null)
            } else {
                ch
            }
        }

        PocketOpsUiState(
            activeTab = criteria.tab,
            selectedCategory = criteria.category,
            criticalOnly = criteria.criticalOnly,
            searchQuery = criteria.searchQuery,
            selectedApprovalId = criteria.selectedApprovalId,
            approvals = liveApprovals,
            filteredApprovals = filtered,
            auditEntries = history,
            pendingSyncCount = pendingSync,
            settings = settings,
            isRefreshing = trans.isRefreshing,
            isSubmitting = trans.isSubmitting,
            sseConnected = trans.sseConnected,
            connectionBanner = trans.connectionBanner,
            snackbarMessage = trans.snackbarMessage,
            pinChallenge = resolvedChallenge
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PocketOpsUiState()
    )

    init {
        pinHasher.ensureDefaultPinIfUnset()
        if (enableLiveSync) {
            startSlaTicker()
            refresh()
            reconnectSse()
        }
    }

    private fun startSlaTicker() {
        viewModelScope.launch {
            while (true) {
                delay(1_000L)
                tickerEpochSec.value = System.currentTimeMillis() / 1000L
            }
        }
    }

    fun selectTab(tab: NavTab) {
        filterCriteria.update { it.copy(tab = tab, selectedApprovalId = null) }
    }

    fun selectCategory(category: String) {
        filterCriteria.update { it.copy(category = category) }
    }

    fun toggleCriticalOnly() {
        filterCriteria.update { it.copy(criticalOnly = !it.criticalOnly) }
    }

    fun updateSearchQuery(query: String) {
        filterCriteria.update { it.copy(searchQuery = query) }
    }

    fun openApproval(id: String) {
        filterCriteria.update { it.copy(selectedApprovalId = id) }
    }

    fun closeApprovalDetail() {
        filterCriteria.update { it.copy(selectedApprovalId = null) }
    }

    fun clearSnackbar() {
        transient.update { it.copy(snackbarMessage = null) }
    }

    fun refresh() {
        val currentSettings = settingsFlow.value
        if (enableLiveSync && !currentSettings.simulateOffline && !transient.value.sseConnected) {
            reconnectSse()
        }
        viewModelScope.launch {
            transient.update { it.copy(isRefreshing = true) }
            val settings = settingsFlow.value
            val result = repository.refreshFromRelay(settings)
            result.onSuccess { summary ->
                val banner = when {
                    settings.simulateOffline -> "Offline simulation enabled. Decisions queue in Room outbox."
                    summary.errorMessage != null -> summary.errorMessage
                    else -> null
                }
                val msg = when {
                    summary.syncedCount > 0 -> "Synced ${summary.syncedCount} queued decision(s) to relay."
                    summary.conflictCount > 0 -> "${summary.conflictCount} queued decision(s) resolved via server state."
                    else -> null
                }
                transient.update {
                    it.copy(
                        isRefreshing = false,
                        connectionBanner = banner,
                        snackbarMessage = msg ?: it.snackbarMessage
                    )
                }
            }.onFailure { err ->
                transient.update {
                    it.copy(
                        isRefreshing = false,
                        connectionBanner = "Relay unreachable (${err.message ?: "offline"}). Working from Room cache."
                    )
                }
            }
        }
    }

    fun flushOutboxNow() {
        viewModelScope.launch {
            transient.update { it.copy(isRefreshing = true) }
            val summary = repository.flushPendingActions(settingsFlow.value)
            val msg = when {
                summary.syncedCount > 0 -> "Replayed ${summary.syncedCount} offline decision(s)."
                summary.conflictCount > 0 -> "Resolved ${summary.conflictCount} conflict(s)."
                summary.remainingPendingCount > 0 -> "Still offline: ${summary.remainingPendingCount} queued."
                else -> "Outbox is empty."
            }
            transient.update {
                it.copy(
                    isRefreshing = false,
                    snackbarMessage = msg,
                    connectionBanner = summary.errorMessage
                )
            }
            if (summary.syncedCount > 0 || summary.conflictCount > 0) {
                refresh()
            }
        }
    }

    fun requestDecision(
        approval: ApprovalItem,
        action: DecisionAction,
        editedReply: String,
        reason: String = "",
        launchBiometric: ((onBiometricSuccess: () -> Unit, onFallbackToPin: () -> Unit) -> Unit)? = null
    ) {
        val gate = RiskPolicyEngine.evaluateGate(approval, action)
        if (!gate.requiresStrongAuth) {
            executeDecision(approval, action, AuthMethod.ONE_TAP, editedReply, reason)
            return
        }

        val settings = settingsFlow.value
        if (settings.biometricEnabled && launchBiometric != null) {
            launchBiometric(
                { executeDecision(approval, action, AuthMethod.BIOMETRIC, editedReply, reason) },
                {
                    transient.update {
                        it.copy(
                            pinChallenge = PinChallengeState(
                                approval = approval,
                                action = action,
                                editedReply = editedReply,
                                reason = reason
                            )
                        )
                    }
                }
            )
        } else {
            transient.update {
                it.copy(
                    pinChallenge = PinChallengeState(
                        approval = approval,
                        action = action,
                        editedReply = editedReply,
                        reason = reason
                    )
                )
            }
        }
    }

    fun openPinChallenge(approval: ApprovalItem, action: DecisionAction, editedReply: String, reason: String = "") {
        transient.update {
            it.copy(
                pinChallenge = PinChallengeState(
                    approval = approval,
                    action = action,
                    editedReply = editedReply,
                    reason = reason
                )
            )
        }
    }

    fun dismissPinChallenge() {
        transient.update { it.copy(pinChallenge = null) }
    }

    fun submitPin(pin: String) {
        val challenge = transient.value.pinChallenge ?: return
        if (!pinHasher.isValidPinFormat(pin)) {
            transient.update {
                it.copy(pinChallenge = challenge.copy(errorMessage = "Enter a 4-digit PIN."))
            }
            return
        }

        when (val res = pinHasher.verifyPin(pin)) {
            PinVerifyResult.Success -> {
                transient.update { it.copy(pinChallenge = null) }
                executeDecision(
                    approval = challenge.approval,
                    action = challenge.action,
                    authMethod = AuthMethod.PIN,
                    editedReply = challenge.editedReply,
                    reason = challenge.reason
                )
            }
            PinVerifyResult.NotConfigured -> {
                transient.update {
                    it.copy(pinChallenge = challenge.copy(errorMessage = "Configure a 4-digit PIN in Settings first."))
                }
            }
            is PinVerifyResult.Invalid -> {
                transient.update {
                    it.copy(
                        pinChallenge = challenge.copy(
                            errorMessage = "Incorrect PIN. ${res.remainingAttempts} attempt(s) remaining."
                        )
                    )
                }
            }
            is PinVerifyResult.LockedOut -> {
                val lockedUntil = System.currentTimeMillis() + (res.remainingSeconds * 1000L)
                transient.update {
                    it.copy(
                        pinChallenge = challenge.copy(
                            errorMessage = "PIN locked for ${res.remainingSeconds}s after 5 failed attempts.",
                            lockoutSeconds = res.remainingSeconds,
                            lockoutUntilEpochMs = lockedUntil
                        )
                    )
                }
            }
        }
    }

    fun executeDecision(
        approval: ApprovalItem,
        action: DecisionAction,
        authMethod: AuthMethod,
        editedReply: String,
        reason: String
    ) {
        viewModelScope.launch {
            transient.update { it.copy(isSubmitting = true) }
            val result = repository.submitDecision(
                approval = approval,
                action = action,
                authMethod = authMethod,
                editedReply = editedReply,
                reason = reason,
                settings = settingsFlow.value
            )
            result.onSuccess { syncState ->
                val verb = when (action) {
                    DecisionAction.APPROVE -> "Approved"
                    DecisionAction.EDIT_AND_APPROVE -> "Edited & Approved"
                    DecisionAction.REJECT -> "Rejected"
                }
                val suffix = when (syncState) {
                    SyncState.SYNCED -> "and synced to relay."
                    SyncState.PENDING_RETRY -> "locally; queued in Room outbox."
                    SyncState.CONFLICT_RESOLVED -> "with server conflict reconciliation."
                    SyncState.FAILED -> "with sync warning."
                }
                filterCriteria.update { it.copy(selectedApprovalId = null) }
                transient.update {
                    it.copy(
                        isSubmitting = false,
                        snackbarMessage = "$verb $suffix"
                    )
                }
            }.onFailure { err ->
                transient.update {
                    it.copy(
                        isSubmitting = false,
                        snackbarMessage = err.message ?: "Decision failed."
                    )
                }
            }
        }
    }

    fun updateRelayConfig(url: String, token: String, operatorName: String) {
        when (val validation = RelayUrlValidator.validate(url)) {
            is RelayUrlValidation.Invalid -> {
                transient.update { it.copy(snackbarMessage = validation.message) }
                return
            }
            is RelayUrlValidation.Valid -> {
                updateSettingsAction {
                    it.copy(
                        relayBaseUrl = validation.normalizedUrl,
                        apiToken = token,
                        operatorName = operatorName
                    )
                }
                transient.update { it.copy(snackbarMessage = "Relay configuration saved.") }
                if (enableLiveSync) {
                    sseBackoffIndex = 0
                    reconnectSse()
                    refresh()
                }
            }
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        updateSettingsAction { it.copy(biometricEnabled = enabled) }
    }

    fun setSimulateOffline(offline: Boolean) {
        updateSettingsAction { it.copy(simulateOffline = offline) }
        if (!offline && enableLiveSync) {
            reconnectSse()
            refresh()
        } else if (offline) {
            activeSse?.cancel()
            activeSse = null
            transient.update {
                it.copy(
                    sseConnected = false,
                    connectionBanner = "Offline simulation active. Decisions queue in Room outbox."
                )
            }
        }
    }

    fun updatePin(newPin: String) {
        if (!pinHasher.isValidPinFormat(newPin)) {
            transient.update { it.copy(snackbarMessage = "PIN must be exactly 4 digits.") }
            return
        }
        pinHasher.setPin(newPin)
        transient.update { it.copy(snackbarMessage = "Critical approval PIN updated.") }
    }

    fun testRelayConnection(
        candidateUrl: String = settingsFlow.value.relayBaseUrl,
        candidateToken: String = settingsFlow.value.apiToken
    ) {
        val validation = RelayUrlValidator.validate(candidateUrl)
        if (validation is RelayUrlValidation.Invalid) {
            transient.update { it.copy(snackbarMessage = validation.message) }
            return
        }
        val validUrl = (validation as RelayUrlValidation.Valid).normalizedUrl
        val probeSettings = settingsFlow.value.copy(
            relayBaseUrl = validUrl,
            apiToken = candidateToken.trim()
        )
        viewModelScope.launch {
            transient.update { it.copy(isRefreshing = true) }
            repository.testConnection(probeSettings)
                .onSuccess { health ->
                    transient.update {
                        it.copy(
                            isRefreshing = false,
                            connectionBanner = null,
                            snackbarMessage = "Relay online: ${health.pendingCount} pending (${health.criticalCount} critical)."
                        )
                    }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(
                            isRefreshing = false,
                            connectionBanner = "Connection test failed: ${err.message ?: "unreachable"}",
                            snackbarMessage = "Relay connection failed."
                        )
                    }
                }
        }
    }

    fun injectSampleEvent(scenario: String = "random") {
        viewModelScope.launch {
            transient.update { it.copy(isRefreshing = true) }
            repository.injectSampleEvent(settingsFlow.value, scenario)
                .onSuccess { item ->
                    transient.update {
                        it.copy(
                            isRefreshing = false,
                            snackbarMessage = "Injected: ${item.title}"
                        )
                    }
                    filterCriteria.update { it.copy(tab = NavTab.QUEUE, selectedApprovalId = null) }
                }
                .onFailure { err ->
                    transient.update {
                        it.copy(
                            isRefreshing = false,
                            snackbarMessage = "Inject failed: ${err.message}"
                        )
                    }
                }
        }
    }

    private fun reconnectSse() {
        sseJob?.cancel()
        activeSse?.cancel()
        val settings = settingsFlow.value
        if (settings.simulateOffline) return
        if (RelayUrlValidator.validate(settings.relayBaseUrl) is RelayUrlValidation.Invalid) {
            transient.update { it.copy(sseConnected = false) }
            return
        }

        sseJob = viewModelScope.launch {
            activeSse = sharedSseClient.connect(
                baseUrl = settings.relayBaseUrl,
                onEvent = { refresh() },
                onStateChange = { connected ->
                    val wasConnected = transient.value.sseConnected
                    if (connected) sseBackoffIndex = 0
                    transient.update {
                        it.copy(
                            sseConnected = connected,
                            connectionBanner = if (connected && !settingsFlow.value.simulateOffline) null else it.connectionBanner
                        )
                    }
                    if (connected && !wasConnected) {
                        refresh()
                    }
                },
                onDisconnected = { scheduleSseReconnect() }
            )
        }
    }

    private fun scheduleSseReconnect() {
        if (!enableLiveSync || settingsFlow.value.simulateOffline) return
        val delaysMs = longArrayOf(3_000L, 6_000L, 15_000L)
        val waitMs = delaysMs[sseBackoffIndex.coerceAtMost(delaysMs.lastIndex)]
        if (sseBackoffIndex < delaysMs.lastIndex) {
            sseBackoffIndex++
        }
        sseJob?.cancel()
        sseJob = viewModelScope.launch {
            delay(waitMs)
            reconnectSse()
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeSse?.cancel()
        sseJob?.cancel()
    }

    companion object {
        fun factory(
            repository: SyncRepository,
            pinHasher: PinHasher,
            settingsStore: EncryptedSettingsStore
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return PocketOpsViewModel(
                    repository = repository,
                    pinHasher = pinHasher,
                    settingsFlow = settingsStore.settingsFlow,
                    updateSettingsAction = settingsStore::updateSettings,
                    enableLiveSync = true
                ) as T
            }
        }
    }
}
