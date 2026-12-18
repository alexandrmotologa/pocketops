package space.mtlglabs.pocketops.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ApprovalEntity::class,
        PendingSyncActionEntity::class,
        AuditReceiptEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class PocketOpsDatabase : RoomDatabase() {
    abstract fun dao(): PocketOpsDao

    companion object {
        @Volatile
        private var instance: PocketOpsDatabase? = null

        fun getInstance(context: Context): PocketOpsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PocketOpsDatabase::class.java,
                    "pocketops.db"
                ).build().also { instance = it }
            }
        }
    }
}
