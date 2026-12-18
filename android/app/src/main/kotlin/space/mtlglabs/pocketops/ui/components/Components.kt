package space.mtlglabs.pocketops.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import space.mtlglabs.pocketops.domain.RiskPolicyEngine
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState
import space.mtlglabs.pocketops.ui.PinChallengeState
import space.mtlglabs.pocketops.ui.theme.MonoTabularStyle
import space.mtlglabs.pocketops.ui.theme.PocketOpsColors

@Composable
fun RiskBadge(riskTier: RiskTier, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val (bg, fg, label, icon) = when (riskTier) {
        RiskTier.CRITICAL -> listOf(
            if (dark) PocketOpsColors.CriticalCoralContainerDark else PocketOpsColors.CriticalCoralContainerLight,
            if (dark) PocketOpsColors.CriticalCoralDark else PocketOpsColors.CriticalCoral,
            "CRITICAL",
            Icons.Rounded.Warning
        )
        RiskTier.STANDARD -> listOf(
            if (dark) PocketOpsColors.ActionMintContainerDark else PocketOpsColors.ActionMintContainerLight,
            if (dark) PocketOpsColors.ActionMintDark else PocketOpsColors.ActionMint,
            "STANDARD",
            Icons.Rounded.VerifiedUser
        )
    }

    @Suppress("UNCHECKED_CAST")
    val bgColor = bg as Color
    val fgColor = fg as Color
    val text = label as String

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = if (riskTier == RiskTier.CRITICAL) Icons.Rounded.Warning else Icons.Rounded.VerifiedUser,
                contentDescription = "$text risk tier",
                tint = fgColor,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                color = fgColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun SlaBadge(seconds: Long, expired: Boolean, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val urgent = expired || seconds < 900L
    val bg = when {
        expired -> if (dark) PocketOpsColors.CriticalCoralContainerDark else PocketOpsColors.CriticalCoralContainerLight
        urgent -> if (dark) PocketOpsColors.AmberContainerDark else PocketOpsColors.AmberContainerLight
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when {
        expired -> if (dark) PocketOpsColors.CriticalCoralDark else PocketOpsColors.CriticalCoral
        urgent -> if (dark) PocketOpsColors.AmberWarningDark else PocketOpsColors.AmberWarning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = "SLA countdown",
                tint = fg,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = RiskPolicyEngine.formatSlaRemaining(seconds, expired),
                color = fg,
                style = MonoTabularStyle.copy(fontSize = 11.sp),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun SyncBadge(syncState: SyncState, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val (bg, fg, label) = when (syncState) {
        SyncState.SYNCED -> Triple(
            if (dark) PocketOpsColors.ActionMintContainerDark else PocketOpsColors.ActionMintContainerLight,
            if (dark) PocketOpsColors.ActionMintDark else PocketOpsColors.ActionMint,
            "Synced"
        )
        SyncState.PENDING_RETRY -> Triple(
            if (dark) PocketOpsColors.AmberContainerDark else PocketOpsColors.AmberContainerLight,
            if (dark) PocketOpsColors.AmberWarningDark else PocketOpsColors.AmberWarning,
            "Pending Retry"
        )
        SyncState.CONFLICT_RESOLVED -> Triple(
            if (dark) PocketOpsColors.IndigoContainerDark else PocketOpsColors.IndigoContainerLight,
            if (dark) PocketOpsColors.IndigoSoftDark else PocketOpsColors.SlateIndigo,
            "Conflict Resolved"
        )
        SyncState.FAILED -> Triple(
            if (dark) PocketOpsColors.CriticalCoralContainerDark else PocketOpsColors.CriticalCoralContainerLight,
            if (dark) PocketOpsColors.CriticalCoralDark else PocketOpsColors.CriticalCoral,
            "Sync Failed"
        )
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun CategoryPill(category: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = category,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun PinChallengeDialog(
    challenge: PinChallengeState,
    onSubmitPin: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var entered by remember(challenge.approval.id, challenge.errorMessage) { mutableStateOf("") }
    val isLocked = challenge.lockoutSeconds > 0L

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(20.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Critical approval lock",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Critical Approval PIN",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = challenge.approval.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.semantics {
                        contentDescription = "${entered.length} of 4 PIN digits entered"
                    }
                ) {
                    repeat(4) { idx ->
                        val filled = idx < entered.length
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(
                                    if (filled) MaterialTheme.colorScheme.primary
                                    else Color.Transparent
                                )
                                .border(
                                    width = 1.5.dp,
                                    color = if (filled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                        )
                    }
                }

                if (challenge.errorMessage != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = challenge.errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium
                    )
                } else {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Enter 4-digit PIN (default 2580)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("CLR", "0", "DEL")
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.forEach { key ->
                                when (key) {
                                    "CLR" -> {
                                        OutlinedButton(
                                            onClick = { entered = "" },
                                            enabled = !isLocked,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .size(width = 72.dp, height = 52.dp)
                                                .semantics { contentDescription = "Clear PIN" }
                                        ) {
                                            Text("CLR", maxLines = 1, softWrap = false, fontSize = 12.sp)
                                        }
                                    }
                                    "DEL" -> {
                                        IconButton(
                                            onClick = {
                                                if (entered.isNotEmpty()) {
                                                    entered = entered.dropLast(1)
                                                }
                                            },
                                            enabled = !isLocked,
                                            modifier = Modifier
                                                .size(width = 72.dp, height = 52.dp)
                                                .border(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.outline,
                                                    RoundedCornerShape(14.dp)
                                                )
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                                                contentDescription = "Delete digit"
                                            )
                                        }
                                    }
                                    else -> {
                                        Button(
                                            onClick = {
                                                if (entered.length < 4) {
                                                    val next = entered + key
                                                    entered = next
                                                    if (next.length == 4) {
                                                        onSubmitPin(next)
                                                    }
                                                }
                                            },
                                            enabled = !isLocked,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                contentColor = MaterialTheme.colorScheme.onSurface
                                            ),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.size(width = 72.dp, height = 52.dp)
                                        ) {
                                            Text(
                                                text = key,
                                                style = MonoTabularStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Cancel", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
