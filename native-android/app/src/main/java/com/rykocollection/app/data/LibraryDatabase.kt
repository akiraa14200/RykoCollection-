package com.rykocollection.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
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
    @ColumnInfo(defaultValue = "0") val lastSyncedAt: Long = 0L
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

@Database(
    entities = [LibraryEntryEntity::class],
    version = 2,
    exportSchema = false
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun libraryEntryDao(): LibraryEntryDao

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

        @Volatile private var INSTANCE: LibraryDatabase? = null

        fun get(context: Context): LibraryDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LibraryDatabase::class.java,
                    "ryko_library.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
    }
}
