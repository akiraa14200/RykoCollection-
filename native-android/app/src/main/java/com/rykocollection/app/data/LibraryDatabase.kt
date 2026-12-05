package com.rykocollection.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Durable local copy of a user's library.
 *
 * The provider + providerId pair is the stable identity: AniList and other
 * catalogue providers may use overlapping numeric IDs.
 */
@Entity(tableName = "library_entries", primaryKeys = ["mediaType", "provider", "providerId"])
data class LibraryEntryEntity(
    val mediaType: String,
    val provider: String,
    val providerId: String,
    val localId: Int,
    val title: String,
    val cover: String,
    val format: String,
    val status: String,
    val progress: Int,
    val total: Int,
    val savedAt: Long,
    /** JSON array; kept as text to avoid introducing a Room type converter. */
    val genresJson: String,
    val score: Double?,
    val notes: String?,
    val repeatCount: Int,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val progressVolumes: Int = 0,
    @ColumnInfo(defaultValue = "'[]'") val advancedScoresJson: String = "[]",
    val startedAtYear: Int? = null,
    val startedAtMonth: Int? = null,
    val startedAtDay: Int? = null,
    val completedAtYear: Int? = null,
    val completedAtMonth: Int? = null,
    val completedAtDay: Int? = null,
    @ColumnInfo(defaultValue = "0") val priority: Int = 0,
    @ColumnInfo(defaultValue = "0") val isPrivate: Boolean = false,
    @ColumnInfo(defaultValue = "0") val hiddenFromStatusLists: Boolean = false,
    @ColumnInfo(defaultValue = "'[]'") val customListsJson: String = "[]",
    val anilistEntryId: Int? = null,
    @ColumnInfo(defaultValue = "'POINT_100'") val scoreFormat: String = "POINT_100",
    @ColumnInfo(defaultValue = "0") val remoteUpdatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val localRevision: Long = 0L,
    @ColumnInfo(defaultValue = "0") val lastSyncedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val dirty: Boolean = false,
    @ColumnInfo(defaultValue = "0") val deletedLocally: Boolean = false,
    val lastReadAt: Long? = null,
    @ColumnInfo(defaultValue = "'[]'") val dirtyFieldsJson: String = "[]"
)

@Dao
interface LibraryEntryDao {
    @Query("SELECT * FROM library_entries ORDER BY savedAt DESC")
    suspend fun getAll(): List<LibraryEntryEntity>

    @Query("SELECT * FROM library_entries WHERE mediaType = :mediaType ORDER BY savedAt DESC")
    suspend fun getByType(mediaType: String): List<LibraryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LibraryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<LibraryEntryEntity>)

    @Query("DELETE FROM library_entries WHERE mediaType = :mediaType AND provider = :provider AND providerId = :providerId")
    suspend fun delete(mediaType: String, provider: String, providerId: String)

    @Query("SELECT COUNT(*) FROM library_entries")
    suspend fun count(): Int
}

@Entity(tableName = "sync_outbox", indices = [Index(value = ["entryKey", "createdAt"])])
data class SyncOperationEntity(
    @PrimaryKey val operationId: String,
    val entryKey: String,
    val mediaType: String,
    val provider: String,
    val providerId: String,
    val operationType: String,
    val payloadJson: String,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val attemptCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface SyncOutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(operation: SyncOperationEntity)

    @Query("SELECT * FROM sync_outbox ORDER BY createdAt ASC")
    suspend fun pending(): List<SyncOperationEntity>

    @Query("SELECT COUNT(*) FROM sync_outbox")
    suspend fun count(): Int

    @Query("DELETE FROM sync_outbox WHERE operationId = :operationId")
    suspend fun complete(operationId: String)

    @Query("DELETE FROM sync_outbox WHERE entryKey = :entryKey")
    suspend fun completeForEntry(entryKey: String)

    @Query("UPDATE sync_outbox SET attemptCount = attemptCount + 1, lastError = :error WHERE operationId = :operationId")
    suspend fun recordFailure(operationId: String, error: String)
}

@Entity(tableName = "anilist_sync_deletions", indices = [Index(value = ["mediaType", "provider", "providerId"], unique = true)])
data class AniListDeletionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaType: String,
    val provider: String,
    val providerId: String,
    val anilistEntryId: Int?,
    val queuedAt: Long,
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    val lastError: String? = null
)

@Dao
interface AniListDeletionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(deletion: AniListDeletionEntity)

    @Query("SELECT * FROM anilist_sync_deletions ORDER BY queuedAt ASC")
    suspend fun pending(): List<AniListDeletionEntity>

    @Query("DELETE FROM anilist_sync_deletions WHERE id = :id")
    suspend fun complete(id: Long)

    @Query("DELETE FROM anilist_sync_deletions WHERE mediaType = :mediaType AND provider = :provider AND providerId = :providerId")
    suspend fun cancelForEntry(mediaType: String, provider: String, providerId: String)

    @Query("UPDATE anilist_sync_deletions SET attempts = attempts + 1, lastError = :error WHERE id = :id")
    suspend fun recordFailure(id: Long, error: String)
}

@Entity(tableName = "anilist_sync_conflicts", indices = [Index(value = ["mediaType", "provider", "providerId"], unique = true)])
data class AniListSyncConflictEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaType: String, val provider: String, val providerId: String,
    val title: String, val cover: String,
    val localSnapshotJson: String, val remoteSnapshotJson: String,
    val localUpdatedAt: Long, val remoteUpdatedAt: Long, val createdAt: Long
)

@Dao
interface AniListSyncConflictDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(conflict: AniListSyncConflictEntity)
    @Query("SELECT * FROM anilist_sync_conflicts ORDER BY createdAt ASC") suspend fun pending(): List<AniListSyncConflictEntity>
    @Query("DELETE FROM anilist_sync_conflicts WHERE id = :id") suspend fun complete(id: Long)
}

@Entity(tableName = "api_response_cache")
data class ApiResponseCacheEntity(
    @PrimaryKey val cacheKey: String,
    val payload: String,
    val savedAt: Long,
    val payloadBytes: Int
)

@Dao
interface ApiResponseCacheDao {
    @Query("SELECT * FROM api_response_cache WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): ApiResponseCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: ApiResponseCacheEntity)

    @Query("DELETE FROM api_response_cache WHERE savedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("SELECT COUNT(*) FROM api_response_cache")
    suspend fun count(): Int

    @Query("SELECT COALESCE(SUM(payloadBytes), 0) FROM api_response_cache")
    suspend fun totalBytes(): Long

    @Query("DELETE FROM api_response_cache WHERE cacheKey IN (SELECT cacheKey FROM api_response_cache ORDER BY savedAt ASC LIMIT :limit)")
    suspend fun deleteOldest(limit: Int)

    @Query("DELETE FROM api_response_cache")
    suspend fun clearAll()
}

@Database(
    entities = [LibraryEntryEntity::class, AniListDeletionEntity::class, AniListSyncConflictEntity::class, SyncOperationEntity::class, ApiResponseCacheEntity::class],
    version = 7,
    exportSchema = false
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun libraryEntryDao(): LibraryEntryDao
    abstract fun aniListDeletionDao(): AniListDeletionDao
    abstract fun aniListSyncConflictDao(): AniListSyncConflictDao
    abstract fun syncOutboxDao(): SyncOutboxDao
    abstract fun apiResponseCacheDao(): ApiResponseCacheDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library_entries ADD COLUMN progressVolumes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN advancedScoresJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN startedAtYear INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN startedAtMonth INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN startedAtDay INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN completedAtYear INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN completedAtMonth INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN completedAtDay INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN isPrivate INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN hiddenFromStatusLists INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN customListsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN anilistEntryId INTEGER")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN scoreFormat TEXT NOT NULL DEFAULT 'POINT_100'")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN remoteUpdatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN localRevision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN lastSyncedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS anilist_sync_deletions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, mediaType TEXT NOT NULL, provider TEXT NOT NULL, providerId TEXT NOT NULL, anilistEntryId INTEGER, queuedAt INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, lastError TEXT)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_anilist_sync_deletions_mediaType_provider_providerId ON anilist_sync_deletions(mediaType, provider, providerId)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS anilist_sync_conflicts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, mediaType TEXT NOT NULL, provider TEXT NOT NULL, providerId TEXT NOT NULL, title TEXT NOT NULL, cover TEXT NOT NULL, localSnapshotJson TEXT NOT NULL, remoteSnapshotJson TEXT NOT NULL, localUpdatedAt INTEGER NOT NULL, remoteUpdatedAt INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_anilist_sync_conflicts_mediaType_provider_providerId ON anilist_sync_conflicts(mediaType, provider, providerId)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library_entries ADD COLUMN dirty INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN deletedLocally INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE library_entries ADD COLUMN lastReadAt INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_outbox (operationId TEXT NOT NULL PRIMARY KEY, entryKey TEXT NOT NULL, mediaType TEXT NOT NULL, provider TEXT NOT NULL, providerId TEXT NOT NULL, operationType TEXT NOT NULL, payloadJson TEXT NOT NULL, createdAt INTEGER NOT NULL, attemptCount INTEGER NOT NULL DEFAULT 0, lastError TEXT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_outbox_entryKey_createdAt ON sync_outbox(entryKey, createdAt)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library_entries ADD COLUMN dirtyFieldsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS api_response_cache (cacheKey TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL, savedAt INTEGER NOT NULL, payloadBytes INTEGER NOT NULL)")
            }
        }

        @Volatile private var INSTANCE: LibraryDatabase? = null

        fun get(context: Context): LibraryDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LibraryDatabase::class.java,
                    "ryko_library.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).build().also { INSTANCE = it }
            }
    }
}
