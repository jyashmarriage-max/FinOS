package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "local_transactions")
data class LocalTransactionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val accountId: String,
    val direction: String,
    val kind: String,
    val amountPaise: Long,
    val currency: String,
    val transactionTimeMs: Long,
    val displayMerchant: String,
    val rawDescription: String,
    val channel: String,
    val categoryId: String,
    val status: String,
    val referenceId: String?,
    val expectedRewardPointsScaled: Long?,
    val expectedRewardValuePaise: Long?,
    val bankConfirmedPointsScaled: Long?,
    val syncedToCloud: Boolean = true,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "sync_diagnostics")
data class SyncDiagnosticEntity(
    @PrimaryKey val sourceKey: String, // GMAIL, SMS, NOTIFICATIONS, PDF, CLOUD
    val lastSyncAtMs: Long,
    val acceptedSourceCount: Int,
    val uniqueTxCount: Int,
    val pendingFailureCount: Int,
    val lastStatus: String,
    val safeDiagnosticMessage: String
)

@Entity(tableName = "pending_ingestion_failures")
data class PendingIngestionFailureEntity(
    @PrimaryKey val externalUniqueId: String,
    val sourceType: String,
    val sender: String,
    val safeErrorCode: String,
    val retryCount: Int,
    val lastAttemptMs: Long
)

@Dao
interface FinOsLocalDao {
    @Query("SELECT * FROM local_transactions WHERE userId = :userId ORDER BY transactionTimeMs DESC")
    fun observeLocalTransactions(userId: String): Flow<List<LocalTransactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransactions(items: List<LocalTransactionEntity>)

    @Query("SELECT * FROM sync_diagnostics ORDER BY sourceKey ASC")
    fun observeSyncDiagnostics(): Flow<List<SyncDiagnosticEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncDiagnostic(item: SyncDiagnosticEntity)

    @Query("SELECT * FROM pending_ingestion_failures ORDER BY lastAttemptMs DESC")
    fun observePendingFailures(): Flow<List<PendingIngestionFailureEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFailure(item: PendingIngestionFailureEntity)

    @Query("DELETE FROM pending_ingestion_failures WHERE externalUniqueId = :id")
    suspend fun deleteFailure(id: String)

    @Query("DELETE FROM local_transactions WHERE userId = :userId")
    suspend fun clearUserCache(userId: String)
}

@Database(
    entities = [
        LocalTransactionEntity::class,
        SyncDiagnosticEntity::class,
        PendingIngestionFailureEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class FinOsDatabase : RoomDatabase() {
    abstract fun finOsDao(): FinOsLocalDao

    companion object {
        @Volatile
        private var INSTANCE: FinOsDatabase? = null

        fun getInstance(context: Context): FinOsDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FinOsDatabase::class.java,
                    "finos_local_cache.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
