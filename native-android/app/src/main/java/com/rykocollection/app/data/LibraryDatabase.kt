package com.rykocollection.app.data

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
    val updatedAt: Long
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
    version = 1,
    exportSchema = false
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun libraryEntryDao(): LibraryEntryDao

    companion object {
        @Volatile private var INSTANCE: LibraryDatabase? = null

        fun get(context: Context): LibraryDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LibraryDatabase::class.java,
                    "ryko_library.db"
                ).build().also { INSTANCE = it }
            }
    }
}
