package space.mtlglabs.pocketops.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.AuthMethod
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState
import space.mtlglabs.pocketops.ui.PocketOpsUiState
import space.mtlglabs.pocketops.ui.components.CategoryPill
import space.mtlglabs.pocketops.ui.components.SyncBadge
import space.mtlglabs.pocketops.ui.theme.MonoTabularStyle
import space.mtlglabs.pocketops.ui.theme.PocketOpsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AuditHistoryScreen(
    state: PocketOpsUiState,
    onFlushOutbox: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Column {
                Text(
                    text = "Audit History",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${state.auditEntries.size} signed receipts • ${state.pendingSyncCount} pending sync",
                    style = MonoTabularStyle.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.pendingSyncCount > 0) {
                TextButton(
                    onClick = onFlushOutbox,
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Flush", maxLines = 1, softWrap = false)
                }
            }
        }

        if (state.auditEntries.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No decisions recorded yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Approved, edited, or rejected workflow items appear here with HMAC receipts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(state.auditEntries, key = { it.actionId }) { entry ->
                    AuditReceiptCard(entry)
                }
            }
        }
    }
}

@Composable
private fun AuditReceiptCard(entry: AuditEntry) {
    val actionLabel = when (entry.status) {
        ApprovalStatus.APPROVED -> "Approved"
        ApprovalStatus.EDITED_AND_APPROVED -> "Edited & Approved"
        ApprovalStatus.REJECTED -> "Rejected"
        ApprovalStatus.PENDING -> "Pending"
    }
    val timeText = SimpleDateFormat("MMM dd, HH:mm:ss", Locale.US)
        .format(Date(entry.createdAtEpochMs))

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SyncBadge(entry.syncState)
                    CategoryPill(entry.category)
                }
                Text(
                    text = timeText,
                    style = MonoTabularStyle.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "$actionLabel via ${entry.authMethod.name} • Callback: ${entry.callbackStatus}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (entry.editedReply.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Edited reply: \"${entry.editedReply}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }

            if (entry.reason.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Reason: ${entry.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Receipt ${entry.receiptId} • ${entry.signature.take(28)}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (entry.lastError.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = entry.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun AuditHistoryPreview() {
    PocketOpsTheme {
        AuditHistoryScreen(
            state = PocketOpsUiState(
                auditEntries = listOf(
                    AuditEntry(
                        actionId = "act-1",
                        receiptId = "rcpt-99f2a1",
                        approvalId = "apr-fin-4201",
                        workflowName = "Stripe Refund Guard",
                        category = "Finance",
                        title = "$420.00 Enterprise Refund vs $50.00 Cap",
                        riskTier = RiskTier.CRITICAL,
                        policyDelta = "+370.00",
                        action = DecisionAction.EDIT_AND_APPROVE,
                        status = ApprovalStatus.EDITED_AND_APPROVED,
                        authMethod = AuthMethod.PIN,
                        operatorId = "alex.m@mtlglabs.space",
                        editedReply = "Approved $420 refund after controller verification.",
                        reason = "",
                        signature = "t=1766066000,v1=7a91cc08ef43",
                        syncState = SyncState.SYNCED,
                        callbackStatus = "DELIVERED",
                        lastError = "",
                        createdAtEpochMs = System.currentTimeMillis()
                    )
                )
            ),
            onFlushOutbox = {}
        )
    }
}
