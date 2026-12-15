package com.randomphoto.app.data
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.randomphoto.app.domain.PhotoFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.Locale
class PhotoRepository(context: Context) {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val db = AppDatabase.get(appContext)
    private val photoDao = db.photoDao()
    private val recentSeenDao = db.recentSeenDao()
    private val pendingDao = db.pendingDeleteDao()
    val photos: Flow<List<PhotoEntity>> = photoDao.observeAll()
    val pendingPhotos: Flow<List<PhotoEntity>> = pendingDao.observePendingPhotos()
    val pendingCount: Flow<Int> = pendingDao.observeCount()
    val pendingIdsFlow: Flow<List<Long>> = pendingDao.observeIds()
    fun observePhoto(id: Long): Flow<PhotoEntity?> = photoDao.observeById(id)
    fun observePhotoCount(): Flow<Int> = photoDao.observeCount()
    fun observeUnindexedCount(): Flow<Int> = photoDao.observeUnindexedCount()
    fun observeScopeCount(allScope: Boolean, buckets: List<String>): Flow<Int> =
        photoDao.observeCountInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun getPhoto(id: Long): PhotoEntity? = photoDao.getById(id)
    suspend fun getPhotos(ids: List<Long>): List<PhotoEntity> =
        if (ids.isEmpty()) emptyList() else ids.distinct().chunked(500).flatMap { photoDao.getByIds(it) }
    suspend fun idsWithGpsMissingCity(): List<Long> = photoDao.idsWithGpsMissingCity()
    suspend fun idsMissingGps(): List<Long> = photoDao.idsMissingGps()
    /**
     * 第一段：MediaStore 分页元数据快扫，过滤 IS_PENDING=0、IS_TRASHED=0；
     * 清理系统中已不存在的照片记录（含待删除区与最近已看）。返回需要 EXIF 索引的 id。
     */
    suspend fun syncMetadata(): List<Long>? = withContext(Dispatchers.IO) {
        try {
            val existing = photoDao.loadSyncKeys().associateBy { it.id }
            val seenIds = HashSet<Long>()
            val needsExif = ArrayList<Long>()
            var offset = 0
            while (true) {
                val page = queryPage(offset, PAGE_SIZE) ?: return@withContext null
                if (page.isEmpty()) break
                val toUpsert = ArrayList<PhotoEntity>()
                for (entity in page) {
                    seenIds.add(entity.id)
                    val old = existing[entity.id]
                    if (old == null || old.dateModifiedMs != entity.dateModifiedMs) {
                        toUpsert.add(entity)
                        needsExif.add(entity.id)
                    } else if (!old.exifIndexed) {
                        needsExif.add(entity.id)
                    }
                }
                toUpsert.chunked(200).forEach { photoDao.upsertAll(it) }
                if (page.size < PAGE_SIZE) break
                offset += PAGE_SIZE
            }
            existing.keys.filter { it !in seenIds }.chunked(500).forEach { chunk ->
                photoDao.deleteByIds(chunk)
                photoDao.deleteRecentSeen(chunk)
                photoDao.deletePending(chunk)
            }
            needsExif
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    private fun queryPage(offset: Int, limit: Int): List<PhotoEntity>? {
        val projection = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DATE_MODIFIED,
        )
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Images.Media.IS_PENDING} = 0 AND ${MediaStore.Images.Media.IS_TRASHED} = 0")
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
        }
        val c = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, args, null) ?: return null
        c.use { cur ->
            val idIdx = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketIdIdx = cur.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            val bucketNameIdx = cur.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val nameIdx = cur.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val relPathIdx = cur.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            val mimeIdx = cur.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
            val sizeIdx = cur.getColumnIndex(MediaStore.Images.Media.SIZE)
            val widthIdx = cur.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val heightIdx = cur.getColumnIndex(MediaStore.Images.Media.HEIGHT)
            val takenIdx = cur.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val addedIdx = cur.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
            val modifiedIdx = cur.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
            val result = ArrayList<PhotoEntity>(cur.count)
            while (cur.moveToNext()) {
                val id = cur.getLong(idIdx)
                val displayName = cur.getStringOrNull(nameIdx) ?: "IMG_$id"
                val relativePath = cur.getStringOrNull(relPathIdx) ?: ""
                val folder = cur.getStringOrNull(bucketNameIdx)?.takeIf { it.isNotBlank() }
                    ?: PhotoFormat.folderDisplayName(relativePath, displayName).ifBlank { "其他" }
                result.add(
                    PhotoEntity(
                        id = id,
                        bucketId = cur.getStringOrNull(bucketIdIdx) ?: "folder:$folder",
                        folder = folder,
                        displayName = displayName,
                        relativePath = relativePath,
                        mime = cur.getStringOrNull(mimeIdx),
                        size = cur.longOrZero(sizeIdx),
                        width = cur.intOrZero(widthIdx),
                        height = cur.intOrZero(heightIdx),
                        dateTakenMs = cur.longOrZero(takenIdx).takeIf { it > 0L },
                        dateAddedMs = cur.longOrZero(addedIdx) * 1000L,
                        dateModifiedMs = cur.longOrZero(modifiedIdx) * 1000L,
                    )
                )
            }
            return result
        }
    }
    private fun Cursor.getStringOrNull(index: Int): String? = if (index < 0 || isNull(index)) null else getString(index)
    private fun Cursor.longOrZero(index: Int): Long = if (index < 0) 0L else getLong(index)
    private fun Cursor.intOrZero(index: Int): Int = if (index < 0) 0 else getInt(index)
    /**
     * 第二段：后台 EXIF 并发索引（每批 30 张、5 并发，批量写回，避免逐行触发整表刷新）。
     */
    suspend fun indexExif(ids: List<Long>, hasLocationPermission: Boolean) {
        if (ids.isEmpty()) return
        withContext(Dispatchers.IO) {
            val byId = getPhotos(ids).associateBy { it.id }
            val validIds = ids.filter { it in byId }
            coroutineScope {
                validIds.chunked(EXIF_BATCH).forEach { chunk ->
                    val batch = ArrayList<PhotoEntity>()
                    chunk.chunked(EXIF_CONCURRENCY).forEach { wave ->
                        batch.addAll(wave.map { async { indexOne(byId.getValue(it), hasLocationPermission) } }.awaitAll())
                    }
                    if (batch.isNotEmpty()) photoDao.upsertAll(batch)
                }
            }
        }
    }
    private fun indexOne(photo: PhotoEntity, hasLocationPermission: Boolean): PhotoEntity {
        return try {
            val exif = openExif(photo, hasLocationPermission)
            val exifTime = PhotoFormat.parseExifDateTime(exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            var lat = photo.lat
            var lng = photo.lng
            if (hasLocationPermission && exif != null) {
                try {
                    exif.latLong?.let { if (it.size >= 2) { lat = it[0]; lng = it[1] } }
                } catch (_: Exception) {
                    // 无定位权限或文件无 GPS：保持原值
                }
            }
            val focal = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0) ?: 0.0
            val aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0) ?: 0.0
            val exposure = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) ?: 0.0
            val iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)?.takeIf { it > 0 }
                ?: exif?.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)?.takeIf { it > 0 }
            val city = if (lat != null && lng != null) CityDatabase.cityAt(appContext, lat, lng) else photo.city
            val (ultraHdr, motion) = detectFlags(photo, exif)
            photo.copy(
                dateTakenMs = exifTime ?: photo.dateTakenMs,
                exifIndexed = true,
                lat = lat,
                lng = lng,
                city = city,
                focalLengthMm = focal.takeIf { it > 0.0 },
                aperture = aperture.takeIf { it > 0.0 },
                exposureTimeSec = exposure.takeIf { it > 0.0 },
                iso = iso,
                isUltraHdr = ultraHdr,
                isMotionPhoto = motion,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            photo.copy(exifIndexed = true)
        }
    }
    private fun openExif(photo: PhotoEntity, hasLocationPermission: Boolean): ExifInterface? {
        val uri: Uri = if (hasLocationPermission) {
            try { MediaStore.setRequireOriginal(photo.contentUri) } catch (_: Exception) { photo.contentUri }
        } else photo.contentUri
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd -> ExifInterface(pfd.fileDescriptor) }
        } catch (_: Exception) {
            try { resolver.openInputStream(uri)?.use { ExifInterface(it) } } catch (_: Exception) { null }
        }
    }
    /** 检测 Ultra HDR / Motion Photo 标记；优先复用已解析 XMP，避免再次读取文件头。 */
    private fun detectFlags(photo: PhotoEntity, exif: ExifInterface?): Pair<Boolean, Boolean> {
        val mime = photo.mime?.lowercase(Locale.US).orEmpty()
        val name = photo.displayName
        val isJpeg = mime == "image/jpeg" || mime == "image/jpg" || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)
        val isHeic = mime == "image/heic" || mime == "image/heif" || name.endsWith(".heic", true) || name.endsWith(".heif", true)
        if (!isJpeg && !isHeic) return photo.isUltraHdr to photo.isMotionPhoto
        val text = (exif?.getAttribute(ExifInterface.TAG_XMP) ?: readHeaderText(photo))?.lowercase(Locale.US)
            ?: return photo.isUltraHdr to photo.isMotionPhoto
        val ultraHdr = isJpeg && (text.contains("hdrgm") || text.contains("urn:iso:std:iso:ts:21496"))
        val motion = text.contains("microvideo") || text.contains("motionphoto") || text.contains("gcamera:motion")
        return ultraHdr to motion
    }
    private fun readHeaderText(photo: PhotoEntity): String? {
        val buffer = ByteArray(HEADER_BYTES)
        var read = 0
        try {
            resolver.openInputStream(photo.contentUri)?.use { input ->
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n <= 0) break
                    read += n
                }
            }
        } catch (_: Exception) {
            return null
        }
        return if (read <= 0) null else String(buffer, 0, read, Charsets.ISO_8859_1)
    }
    // ---- 随机流队列 ----
    private fun bucketsForQuery(buckets: List<String>): List<String> = buckets.ifEmpty { listOf("__none__") }
    suspend fun countInScope(allScope: Boolean, buckets: List<String>): Int =
        photoDao.countInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun countAvailableInScope(allScope: Boolean, buckets: List<String>): Int =
        photoDao.countAvailableInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun randomCandidates(allScope: Boolean, buckets: List<String>, limit: Int): List<PhotoEntity> =
        photoDao.randomCandidates(if (allScope) 1 else 0, bucketsForQuery(buckets), limit)
    suspend fun clearRecentSeenInScope(allScope: Boolean, buckets: List<String>) =
        photoDao.clearRecentSeenInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun markSeen(photoId: Long, capacity: Int) {
        if (capacity <= 0) return
        recentSeenDao.insertNext(photoId)
        recentSeenDao.trimTo(capacity)
    }
    suspend fun recentSeenIds(): Set<Long> = recentSeenDao.getAll().map { it.photoId }.toSet()
    suspend fun clearRecentSeenForIds(ids: List<Long>) {
        ids.chunked(500).forEach { recentSeenDao.deleteByIds(it) }
    }
    // ---- 待删除区 ----
    suspend fun addPending(photoId: Long) {
        pendingDao.insert(PendingDeleteEntity(photoId, System.currentTimeMillis()))
    }
    suspend fun removePending(photoId: Long) {
        pendingDao.delete(photoId)
    }
    suspend fun pendingIds(): List<Long> = pendingDao.getIds()
    /** 系统回收站删除成功后移除本地记录。 */
    suspend fun deleteTrashedRecords(ids: List<Long>) {
        ids.chunked(500).forEach { chunk ->
            photoDao.deleteByIds(chunk)
            recentSeenDao.deleteByIds(chunk)
            pendingDao.deleteByIds(chunk)
        }
    }
    companion object {
        private const val PAGE_SIZE = 500
        private const val EXIF_CONCURRENCY = 5
        private const val EXIF_BATCH = 50
        private const val HEADER_BYTES = 64 * 1024
    }
}
