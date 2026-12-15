package com.randomphoto.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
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

@Entity(tableName = "recent_seen")
data class RecentSeenEntity(
    @PrimaryKey val photoId: Long,
    val seq: Long,
)

@Entity(tableName = "pending_delete")
data class PendingDeleteEntity(
    @PrimaryKey val photoId: Long,
    val markedAt: Long,
)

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
    suspend fun getById(id: Long): PhotoEntity?

    @Query("SELECT * FROM photo")
    suspend fun getAll(): List<PhotoEntity>

    @Query("SELECT id, dateModifiedMs, exifIndexed FROM photo")
    suspend fun loadSyncKeys(): List<PhotoSyncKey>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(photos: List<PhotoEntity>)

    @Query(
        "UPDATE photo SET dateTakenMs = :dateTakenMs, exifIndexed = :exifIndexed, lat = :lat, lng = :lng, city = :city, " +
            "focalLengthMm = :focalLengthMm, aperture = :aperture, exposureTimeSec = :exposureTimeSec, iso = :iso, " +
            "isUltraHdr = :isUltraHdr, isMotionPhoto = :isMotionPhoto WHERE id = :id"
    )
    suspend fun updateExif(
        id: Long,
        dateTakenMs: Long?,
        exifIndexed: Boolean,
        lat: Double?,
        lng: Double?,
        city: String?,
        focalLengthMm: Double?,
        aperture: Double?,
        exposureTimeSec: Double?,
        iso: Int?,
        isUltraHdr: Boolean,
        isMotionPhoto: Boolean,
    )

    @Query("DELETE FROM photo WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM recent_seen WHERE photoId IN (:ids)")
    suspend fun deleteRecentSeen(ids: List<Long>)

    @Query("DELETE FROM pending_delete WHERE photoId IN (:ids)")
    suspend fun deletePending(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM photo")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))")
    suspend fun countInScope(allScope: Int, buckets: List<String>): Int

    @Query(
        "SELECT * FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets)) " +
            "AND id NOT IN (SELECT photoId FROM pending_delete) " +
            "AND id NOT IN (SELECT photoId FROM recent_seen) ORDER BY RANDOM() LIMIT :limit"
    )
    suspend fun randomCandidates(allScope: Int, buckets: List<String>, limit: Int): List<PhotoEntity>

    @Query("DELETE FROM recent_seen WHERE photoId IN (SELECT id FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets)))")
    suspend fun clearRecentSeenInScope(allScope: Int, buckets: List<String>)

    @Query("SELECT * FROM photo WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<PhotoEntity>
}

@Dao
interface RecentSeenDao {
    @Query("SELECT * FROM recent_seen")
    suspend fun getAll(): List<RecentSeenEntity>

    @Query("SELECT COALESCE(MAX(seq), 0) FROM recent_seen")
    suspend fun maxSeq(): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: RecentSeenEntity)

    @Query("DELETE FROM recent_seen WHERE photoId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM recent_seen")
    suspend fun deleteAll()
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

    @Query("SELECT COUNT(*) FROM pending_delete")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM pending_delete ORDER BY markedAt DESC")
    suspend fun getAll(): List<PendingDeleteEntity>

    @Query(
        "SELECT photo.* FROM photo INNER JOIN pending_delete ON photo.id = pending_delete.photoId " +
            "ORDER BY pending_delete.markedAt DESC"
    )
    fun observePendingPhotos(): Flow<List<PhotoEntity>>
}

@Database(
    entities = [PhotoEntity::class, RecentSeenEntity::class, PendingDeleteEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun recentSeenDao(): RecentSeenDao
    abstract fun pendingDeleteDao(): PendingDeleteDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "random_photo.db",
                ).build().also { instance = it }
            }
    }
}
