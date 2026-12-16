package com.randomphoto.app.data
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.randomphoto.app.domain.PhotoFormat
import com.randomphoto.app.domain.TimeRules
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "photo")
data class PhotoEntity(
    @PrimaryKey val id: Long,
    val bucketId: String,
    val folder: String,
    val displayName: String,
    val relativePath: String,
    val mime: String?,
    val size: Long,
    val width: Int,
    val height: Int,
    val dateTakenMs: Long?,
    val dateAddedMs: Long,
    val dateModifiedMs: Long,
    val exifIndexed: Boolean = false,
    val lat: Double? = null,
    val lng: Double? = null,
    val city: String? = null,
    val focalLengthMm: Double? = null,
    val aperture: Double? = null,
    val exposureTimeSec: Double? = null,
    val iso: Int? = null,
    val isUltraHdr: Boolean = false,
    val isMotionPhoto: Boolean = false,
)
val PhotoEntity.contentUri: Uri
    get() = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
val PhotoEntity.effectiveTimeMs: Long
    get() = TimeRules.resolveTimestamp(dateTakenMs, dateAddedMs, dateModifiedMs)
val PhotoEntity.addressLabel: String?
    get() = PhotoFormat.addressLabel(city, lat, lng)
val PhotoEntity.fullPath: String
    get() = PhotoFormat.fullPath(relativePath, displayName)
@Entity(tableName = "deck")
data class DeckEntity(@PrimaryKey val pos: Int, val photoId: Long)
@Entity(tableName = "pending_delete")
data class PendingDeleteEntity(@PrimaryKey val photoId: Long, val markedAt: Long)
data class PhotoSyncKey(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "dateModifiedMs") val dateModifiedMs: Long,
    @ColumnInfo(name = "exifIndexed") val exifIndexed: Boolean,
)
@Dao
interface PhotoDao {
    @Query("SELECT * FROM photo")
    fun observeAll(): Flow<List<PhotoEntity>>
    @Query("SELECT * FROM photo WHERE id = :id")
    fun observeById(id: Long): Flow<PhotoEntity?>
    @Query("SELECT * FROM photo WHERE id = :id")
    suspend fun getById(id: Long): PhotoEntity?
    @Query("SELECT * FROM photo WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<PhotoEntity>
    @Query("SELECT id, dateModifiedMs, exifIndexed FROM photo")
    suspend fun loadSyncKeys(): List<PhotoSyncKey>
    @Query("SELECT id FROM photo WHERE city IS NULL AND lat IS NOT NULL")
    suspend fun idsWithGpsMissingCity(): List<Long>
    @Query("SELECT id FROM photo WHERE lat IS NULL")
    suspend fun idsMissingGps(): List<Long>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(photos: List<PhotoEntity>)
    @Query("DELETE FROM photo WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
    @Query("DELETE FROM pending_delete WHERE photoId IN (:ids)")
    suspend fun deletePending(ids: List<Long>)
    @Query("SELECT COUNT(*) FROM photo")
    fun observeCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE exifIndexed = 0")
    fun observeUnindexedCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))")
    fun observeCountInScope(allScope: Int, buckets: List<String>): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))")
    suspend fun countInScope(allScope: Int, buckets: List<String>): Int
    @Query("SELECT id FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))")
    suspend fun scopeIds(allScope: Int, buckets: List<String>): List<Long>
}
@Dao
interface DeckDao {
    @Query("DELETE FROM deck")
    suspend fun clear()
    @Insert
    suspend fun insertAll(items: List<DeckEntity>)
    @Query("SELECT photoId FROM deck ORDER BY pos")
    suspend fun getAllIds(): List<Long>
}
@Dao
interface PendingDeleteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PendingDeleteEntity)
    @Query("DELETE FROM pending_delete WHERE photoId = :photoId")
    suspend fun delete(photoId: Long)
    @Query("DELETE FROM pending_delete WHERE photoId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
    @Query("SELECT photoId FROM pending_delete")
    suspend fun getIds(): List<Long>
    @Query("SELECT photoId FROM pending_delete")
    fun observeIds(): Flow<List<Long>>
    @Query("SELECT COUNT(*) FROM pending_delete")
    fun observeCount(): Flow<Int>
    @Query("SELECT photo.* FROM photo INNER JOIN pending_delete ON photo.id = pending_delete.photoId ORDER BY pending_delete.markedAt DESC")
    fun observePendingPhotos(): Flow<List<PhotoEntity>>
}
@Database(entities = [PhotoEntity::class, PendingDeleteEntity::class, DeckEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun pendingDeleteDao(): PendingDeleteDao
    abstract fun deckDao(): DeckDao
    companion object {
        @Volatile
        private var instance: AppDatabase? = null
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `deck` (`pos` INTEGER NOT NULL, `photoId` INTEGER NOT NULL, PRIMARY KEY(`pos`))")
                db.execSQL("DROP TABLE IF EXISTS `recent_seen`")
            }
        }
        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "random_photo.db")
                    .addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
