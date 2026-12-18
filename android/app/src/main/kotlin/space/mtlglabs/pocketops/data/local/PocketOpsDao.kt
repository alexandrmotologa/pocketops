package space.mtlglabs.pocketops.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PocketOpsDao {

    @Query(
        """
        SELECT * FROM approvals
        ORDER BY
          CASE WHEN status = 'PENDING' THEN 0 ELSE 1 END,
          CASE WHEN riskTier = 'CRITICAL' THEN 0 ELSE 1 END,
          slaExpiresAtEpochMs ASC
        """
    )
    fun observeApprovals(): Flow<List<ApprovalEntity>>

    @Query("SELECT * FROM approvals WHERE id = :id LIMIT 1")
    suspend fun getApprovalById(id: String): ApprovalEntity?

    @Query("SELECT id FROM approvals")
    suspend fun getAllApprovalIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApprovals(items: List<ApprovalEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApproval(item: ApprovalEntity)

    @Query("DELETE FROM approvals WHERE id NOT IN (:keepIds) AND hasPendingLocalSync = 0")
    suspend fun deleteStaleApprovals(keepIds: List<String>)

    @Query("SELECT * FROM pending_sync_actions ORDER BY createdAtEpochMs ASC")
    fun observePendingSyncActions(): Flow<List<PendingSyncActionEntity>>

    @Query("SELECT * FROM pending_sync_actions ORDER BY createdAtEpochMs ASC")
    suspend fun getPendingSyncActions(): List<PendingSyncActionEntity>

    @Query("SELECT DISTINCT approvalId FROM pending_sync_actions")
    suspend fun getApprovalIdsWithPendingSync(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPendingSyncAction(action: PendingSyncActionEntity)

    @Query("DELETE FROM pending_sync_actions WHERE actionId = :actionId")
    suspend fun deletePendingSyncAction(actionId: String)

    @Query("UPDATE pending_sync_actions SET attempts = attempts + 1, lastError = :error WHERE actionId = :actionId")
    suspend fun recordSyncAttemptError(actionId: String, error: String)

    @Query("SELECT * FROM audit_receipts ORDER BY createdAtEpochMs DESC")
    fun observeAuditReceipts(): Flow<List<AuditReceiptEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAuditReceipt(receipt: AuditReceiptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAuditReceipts(receipts: List<AuditReceiptEntity>)

    @Transaction
    suspend fun recordLocalDecision(
        updatedApproval: ApprovalEntity,
        pendingAction: PendingSyncActionEntity,
        auditReceipt: AuditReceiptEntity
    ) {
        upsertApproval(updatedApproval)
        insertPendingSyncAction(pendingAction)
        upsertAuditReceipt(auditReceipt)
    }

    @Transaction
    suspend fun replaceRemoteApprovalsPreservingLocalOutbox(remoteItems: List<ApprovalEntity>) {
        val pendingIds = getApprovalIdsWithPendingSync().toSet()
        val toInsert = remoteItems.filterNot { it.id in pendingIds }
        if (toInsert.isNotEmpty()) {
            upsertApprovals(toInsert)
        }
        val keepIds = (remoteItems.map { it.id } + pendingIds).distinct()
        if (keepIds.isNotEmpty()) {
            deleteStaleApprovals(keepIds)
        }
    }
}
