package io.homeassistant.companion.android.hatail

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow
import androidx.room3.Room
import androidx.room3.RoomDatabase
import java.io.File

/** IDs are supplied by the gateway; an existing claim must never be sent a second time. */
@Entity(tableName = "outgoing_claims")
internal data class SmsOutgoingClaim(
    @PrimaryKey val id: String,
    val claimedAt: Long,
    val recipient: String = "",
    val state: String = "claimed",
    val updatedAt: Long = claimedAt,
    val reportedState: String = "",
    @ColumnInfo(defaultValue = "''") val commandText: String = "",
)

/** The same ID is reused for every upload attempt, including after a process restart. */
@Entity(tableName = "unsupported_orders")
internal data class SmsUnsupportedOrder(
    @PrimaryKey val id: String,
    val reason: String,
    val firstSeenAt: Long,
    val rejectAttemptAt: Long = 0,
)

@Entity(tableName = "incoming_queue")
internal data class SmsIncomingRecord(
    @PrimaryKey val id: String,
    val sender: String,
    val body: String,
    val receivedAt: Long,
)

@Entity(tableName = "sms_history")
internal data class SmsHistoryRecord(
    @PrimaryKey val id: String,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val uploaded: Boolean = false,
)

@Entity(tableName = "manual_orders", primaryKeys = ["serverId", "requestId"])
internal data class SmsManualReceipt(
    val serverId: Int,
    val requestId: String,
    val smsId: String,
    val fingerprint: String,
    val tracker: String,
    val commandKey: String,
    val receivedAt: Long,
    val expiresAt: Long,
    val reportedState: String = "",
)

@Dao
internal interface SmsStoreDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rememberManual(receipt: SmsManualReceipt): Long

    @Query("SELECT * FROM manual_orders WHERE serverId = :serverId AND requestId = :requestId")
    suspend fun manualReceipt(serverId: Int, requestId: String): SmsManualReceipt?

    @Query("SELECT * FROM manual_orders WHERE serverId = :serverId ORDER BY receivedAt")
    suspend fun manualReceipts(serverId: Int): List<SmsManualReceipt>

    @Query("UPDATE manual_orders SET reportedState = :state WHERE serverId = :serverId AND requestId = :requestId")
    suspend fun manualAcknowledged(serverId: Int, requestId: String, state: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun recordHistory(message: SmsHistoryRecord): Long

    @Query("SELECT * FROM sms_history ORDER BY receivedAt DESC, id DESC LIMIT 100")
    fun history(): Flow<List<SmsHistoryRecord>>

    @Query("SELECT * FROM sms_history ORDER BY receivedAt DESC, id DESC LIMIT 100")
    suspend fun recentHistory(): List<SmsHistoryRecord>

    @Query("UPDATE sms_history SET uploaded = 1 WHERE id = :id")
    suspend fun markUploaded(id: String)

    @Transaction
    suspend fun capture(message: SmsIncomingRecord) {
        recordHistory(SmsHistoryRecord(message.id, message.sender, message.body, message.receivedAt))
        queueIncoming(message)
    }

    @Transaction
    suspend fun uploadAccepted(id: String) {
        markUploaded(id)
        acknowledgeIncoming(id)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun claim(message: SmsOutgoingClaim): Long

    @Query("SELECT * FROM outgoing_claims WHERE commandText != '' ORDER BY claimedAt DESC, id DESC LIMIT 100")
    suspend fun recentCommands(): List<SmsOutgoingClaim>

    @Query("SELECT * FROM outgoing_claims WHERE id = :id")
    suspend fun claimFor(id: String): SmsOutgoingClaim?

    @Query("UPDATE outgoing_claims SET state = :state, updatedAt = :updatedAt WHERE id = :id AND state = 'claimed'")
    suspend fun setState(id: String, state: String, updatedAt: Long)

    @Query("SELECT * FROM outgoing_claims WHERE state IN ('sent', 'failed') AND state != reportedState ORDER BY updatedAt LIMIT :limit")
    suspend fun pendingStates(limit: Int): List<SmsOutgoingClaim>

    @Query("UPDATE outgoing_claims SET reportedState = :state WHERE id = :id AND state = :state AND updatedAt = :updatedAt")
    suspend fun acknowledgeState(id: String, state: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun quarantine(order: SmsUnsupportedOrder): Long

    @Query("SELECT * FROM unsupported_orders WHERE id = :id")
    suspend fun unsupported(id: String): SmsUnsupportedOrder?

    @Query("SELECT * FROM unsupported_orders WHERE rejectAttemptAt <= :before ORDER BY firstSeenAt LIMIT :limit")
    suspend fun dueRejections(before: Long, limit: Int): List<SmsUnsupportedOrder>

    @Query("UPDATE unsupported_orders SET rejectAttemptAt = :at WHERE id = :id")
    suspend fun markRejectAttempt(id: String, at: Long)

    @Query("DELETE FROM unsupported_orders WHERE id = :id")
    suspend fun acknowledgeRejected(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun queueIncoming(message: SmsIncomingRecord): Long

    @Query("SELECT * FROM incoming_queue ORDER BY receivedAt, id LIMIT :limit")
    suspend fun pendingIncoming(limit: Int): List<SmsIncomingRecord>

    @Query("DELETE FROM incoming_queue WHERE id = :id")
    suspend fun acknowledgeIncoming(id: String)
}

@Database(
    entities = [
        SmsOutgoingClaim::class,
        SmsIncomingRecord::class,
        SmsUnsupportedOrder::class,
        SmsHistoryRecord::class,
        SmsManualReceipt::class,
    ],
    version = 4,
    exportSchema = false,
)
internal abstract class SmsDatabase : RoomDatabase() {
    abstract fun sms(): SmsStoreDao

    companion object {
        fun open(context: Context): SmsDatabase = Room.databaseBuilder(
            context.applicationContext,
            SmsDatabase::class.java,
            File(context.noBackupFilesDir, "hatail_sms.db").absolutePath,
        ).addMigrations(object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS sms_history (id TEXT NOT NULL PRIMARY KEY, sender TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, uploaded INTEGER NOT NULL)",
                )
                connection.execSQL(
                    "INSERT OR IGNORE INTO sms_history SELECT id, sender, body, receivedAt, 0 FROM incoming_queue",
                )
            }
        }, object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS manual_orders (serverId INTEGER NOT NULL, requestId TEXT NOT NULL, smsId TEXT NOT NULL, fingerprint TEXT NOT NULL, tracker TEXT NOT NULL, commandKey TEXT NOT NULL, receivedAt INTEGER NOT NULL, expiresAt INTEGER NOT NULL, reportedState TEXT NOT NULL, PRIMARY KEY(serverId, requestId))",
                )
            }
        }, object : Migration(3, 4) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE outgoing_claims ADD COLUMN commandText TEXT NOT NULL DEFAULT ''")
            }
        }).build()
    }
}
