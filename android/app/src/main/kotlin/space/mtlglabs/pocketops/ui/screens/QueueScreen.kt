package space.mtlglabs.pocketops.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.ui.PocketOpsUiState
import space.mtlglabs.pocketops.ui.components.CategoryPill
import space.mtlglabs.pocketops.ui.components.RiskBadge
import space.mtlglabs.pocketops.ui.components.SlaBadge
import space.mtlglabs.pocketops.ui.theme.MonoTabularStyle
import space.mtlglabs.pocketops.ui.theme.PocketOpsColors
import space.mtlglabs.pocketops.ui.theme.PocketOpsTheme

private val Categories = listOf("All", "Finance", "Support", "HR", "Ops")

@Composable
fun QueueScreen(
    state: PocketOpsUiState,
    onSelectCategory: (String) -> Unit,
    onToggleCriticalOnly: () -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onFlushOutbox: () -> Unit,
    onInjectSample: () -> Unit,
    onOpenApproval: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        QueueHeader(
            pendingCount = state.pendingQueueCount,
            criticalCount = state.criticalQueueCount,
            sseConnected = state.sseConnected,
            simulateOffline = state.settings.simulateOffline,
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh
        )

        if (state.isRefreshing) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (state.pendingSyncCount > 0 || state.connectionBanner != null) {
            SyncStatusBanner(
                pendingSyncCount = state.pendingSyncCount,
                bannerText = state.connectionBanner,
                onFlushOutbox = onFlushOutbox
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                singleLine = true,
                placeholder = { Text("Search workflow, requester, or title") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search approvals"
                    )
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                FilterChip(
                    selected = state.criticalOnly,
                    onClick = onToggleCriticalOnly,
                    label = { Text("Critical Only", maxLines = 1, softWrap = false) }
                )
                Categories.forEach { cat ->
                    FilterChip(
                        selected = state.selectedCategory == cat,
                        onClick = { onSelectCategory(cat) },
                        label = { Text(cat, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }

        if (state.filteredApprovals.isEmpty()) {
            EmptyQueueCard(
                hasAnyApprovals = state.approvals.any { it.status == ApprovalStatus.PENDING },
                onRefresh = onRefresh,
                onInjectSample = onInjectSample
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(state.filteredApprovals, key = { it.id }) { item ->
                    ApprovalQueueCard(
                        item = item,
                        onClick = { onOpenApproval(item.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueHeader(
    pendingCount: Int,
    criticalCount: Int,
    sseConnected: Boolean,
    simulateOffline: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val liveColor = when {
        simulateOffline -> if (dark) PocketOpsColors.AmberWarningDark else PocketOpsColors.AmberWarning
        sseConnected -> if (dark) PocketOpsColors.ActionMintDark else PocketOpsColors.ActionMint
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "PocketOps",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (sseConnected && !simulateOffline) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                            contentDescription = "Relay stream status",
                            tint = liveColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when {
                                simulateOffline -> "Offline"
                                sseConnected -> "Live SSE"
                                else -> "Cached"
                            },
                            color = liveColor,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "$pendingCount pending • $criticalCount critical gate",
                style = MonoTabularStyle.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }

        IconButton(
            onClick = onRefresh,
            enabled = !isRefreshing,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = "Refresh approval queue" }
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "Refresh approval queue"
            )
        }
    }
}

@Composable
private fun SyncStatusBanner(
    pendingSyncCount: Int,
    bannerText: String?,
    onFlushOutbox: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = "Offline sync status",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (pendingSyncCount > 0) {
                        "$pendingSyncCount decision(s) queued in Room outbox"
                    } else {
                        bannerText ?: ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (pendingSyncCount > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onFlushOutbox,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Sync Now", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun ApprovalQueueCard(
    item: ApprovalItem,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = "${item.riskTier.name} approval: ${item.title}"
            }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RiskBadge(item.riskTier)
                    CategoryPill(item.category)
                }
                SlaBadge(seconds = item.slaRemainingSeconds, expired = item.slaExpired)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "${item.workflowName} • ${item.requester}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "POLICY DELTA",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = item.policyDelta,
                            style = MonoTabularStyle.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (item.riskTier == RiskTier.CRITICAL) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Inspect decision",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyQueueCard(
    hasAnyApprovals: Boolean,
    onRefresh: () -> Unit,
    onInjectSample: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = if (hasAnyApprovals) "No matching approvals" else "Approval queue is clear",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasAnyApprovals) {
                    "Clear category or search filters to view all pending decisions."
                } else {
                    "Connect to the Go companion relay or inject a sample workflow pause event."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Retry Sync", maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = onInjectSample,
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Inject Sample", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 800)
@Composable
private fun QueueScreenPreview() {
    PocketOpsTheme(darkTheme = false) {
        QueueScreen(
            state = PocketOpsUiState(
                sseConnected = true,
                filteredApprovals = listOf(
                    ApprovalItem(
                        id = "apr-fin-4201",
                        workflowName = "n8n: Stripe Enterprise Refund Guard",
                        sourceSystem = "Stripe",
                        category = "Finance",
                        title = "$420.00 Enterprise Refund vs $50.00 Cap",
                        requester = "Northstar Logistics",
                        riskTier = RiskTier.CRITICAL,
                        status = ApprovalStatus.PENDING,
                        proposedAction = "Issue $420 refund",
                        policyLimit = "USD 50.00 cap",
                        policyDelta = "USD 420.00 vs 50.00 cap (+370.00 / 8.4x)",
                        requestedAmount = 420.0,
                        policyCapAmount = 50.0,
                        currency = "USD",
                        aiRationale = "Duplicate SSO seat charge verified.",
                        aiConfidence = 0.91,
                        enrichmentSource = "deterministic",
                        proposedReply = "Approved $420 refund.",
                        editedReply = "",
                        slaExpiresAtEpochMs = System.currentTimeMillis() + 900_000L,
                        slaRemainingSeconds = 885L,
                        slaExpired = false,
                        createdAtEpochMs = System.currentTimeMillis()
                    )
                )
            ),
            onSelectCategory = {},
            onToggleCriticalOnly = {},
            onSearchChange = {},
            onRefresh = {},
            onFlushOutbox = {},
            onInjectSample = {},
            onOpenApproval = {}
        )
    }
}
