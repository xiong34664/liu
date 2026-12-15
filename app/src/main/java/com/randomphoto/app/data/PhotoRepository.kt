package com.randomphoto.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.randomphoto.app.domain.PhotoFormat
import com.randomphoto.app.domain.RecentSeenRules
import com.randomphoto.app.domain.SeenEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class SyncResult(
    val scanned: Int,
    val removed: Int,
    val needsExif: List<Long>,
)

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

    suspend fun getAllPhotos(): List<PhotoEntity> = photoDao.getAll()

    /**
     * 第一段：MediaStore 分页元数据快扫。
     * 过滤 IS_PENDING=0、IS_TRASHED=0；新照片或 DATE_MODIFIED 变化的照片进入 EXIF 待索引队列；
     * 完整授权时清理系统中已不存在的照片记录（含待删除区与最近已看）。
     */
    suspend fun syncMetadata(partialAccess: Boolean): SyncResult? = withContext(Dispatchers.IO) {
        try {
            val existing = photoDao.loadSyncKeys().associateBy { it.id }
            val seenIds = HashSet<Long>()
            val needsExif = ArrayList<Long>()
            var scanned = 0
            var offset = 0
            while (true) {
                val page = queryPage(offset, PAGE_SIZE) ?: return@withContext null
                if (page.isEmpty()) break
                val toUpsert = ArrayList<PhotoEntity>()
                for (entity in page) {
                    seenIds.add(entity.id)
                    val old = existing[entity.id]
                    when {
                        old == null -> {
                            toUpsert.add(entity)
                            needsExif.add(entity.id)
                        }
                        old.dateModifiedMs != entity.dateModifiedMs -> {
                            toUpsert.add(entity)
                            needsExif.add(entity.id)
                        }
                        !old.exifIndexed -> needsExif.add(entity.id)
                    }
                }
                if (toUpsert.isNotEmpty()) {
                    toUpsert.chunked(200).forEach { photoDao.upsertAll(it) }
                }
                scanned += page.size
                if (page.size < PAGE_SIZE) break
                offset += PAGE_SIZE
            }

            var removed = 0
            // 系统里已不存在（或部分授权下不在已选范围内）的照片清理记录，含待删除区与最近已看
            val missing = existing.keys.filter { it !in seenIds }
            if (missing.isNotEmpty()) {
                missing.chunked(500).forEach { chunk ->
                    photoDao.deleteByIds(chunk)
                    photoDao.deleteRecentSeen(chunk)
                    photoDao.deletePending(chunk)
                }
                removed = missing.size
            }
            SyncResult(scanned = scanned, removed = removed, needsExif = needsExif)
        } catch (e: SecurityException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun queryPage(offset: Int, limit: Int): List<PhotoEntity>? {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_MODIFIED,
        )
        val selection =
            "${MediaStore.Images.Media.IS_PENDING} = 0 AND ${MediaStore.Images.Media.IS_TRASHED} = 0"
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putString(
                ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media._ID} DESC",
            )
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
        }
        val cursor = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            args,
            null,
        ) ?: return null
        cursor.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketIdIdx = c.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            val bucketNameIdx = c.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val nameIdx = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val relPathIdx = c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            val mimeIdx = c.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
            val sizeIdx = c.getColumnIndex(MediaStore.Images.Media.SIZE)
            val widthIdx = c.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val heightIdx = c.getColumnIndex(MediaStore.Images.Media.HEIGHT)
            val takenIdx = c.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val addedIdx = c.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
            val modifiedIdx = c.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)

            val result = ArrayList<PhotoEntity>(c.count)
            while (c.moveToNext()) {
                val id = c.getLong(idIdx)
                val displayName = c.getStringOrNull(nameIdx) ?: "IMG_$id"
                val relativePath = c.getStringOrNull(relPathIdx) ?: ""
                val folder = c.getStringOrNull(bucketNameIdx)?.takeIf { it.isNotBlank() }
                    ?: PhotoFormat.folderDisplayName(relativePath, displayName).ifBlank { "其他" }
                val bucketId = c.getStringOrNull(bucketIdIdx) ?: "folder:$folder"
                val mime = c.getStringOrNull(mimeIdx)
                val takenRaw = if (takenIdx >= 0) c.getLong(takenIdx) else 0L
                val addedSec = if (addedIdx >= 0) c.getLong(addedIdx) else 0L
                val modifiedSec = if (modifiedIdx >= 0) c.getLong(modifiedIdx) else 0L
                result.add(
                    PhotoEntity(
                        id = id,
                        bucketId = bucketId,
                        folder = folder,
                        displayName = displayName,
                        relativePath = relativePath,
                        mime = mime,
                        size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L,
                        width = if (widthIdx >= 0) c.getInt(widthIdx) else 0,
                        height = if (heightIdx >= 0) c.getInt(heightIdx) else 0,
                        dateTakenMs = takenRaw.takeIf { it > 0L },
                        dateAddedMs = addedSec * 1000L,
                        dateModifiedMs = modifiedSec * 1000L,
                    )
                )
            }
            return result
        }
    }

    private fun android.database.Cursor.getStringOrNull(index: Int): String? {
        if (index < 0 || isNull(index)) return null
        return getString(index)
    }

    /**
     * 第二段：后台 EXIF 并发索引（5 并发）。
     * 读取拍摄时间、GPS、焦距/光圈/快门/ISO，以及 Ultra HDR / Motion Photo 标记。
     */
    suspend fun indexExif(ids: List<Long>, hasLocationPermission: Boolean) {
        if (ids.isEmpty()) return
        coroutineScope {
            val next = AtomicInteger(0)
            repeat(EXIF_CONCURRENCY) {
                launch(Dispatchers.IO) {
                    while (true) {
                        coroutineContext.ensureActive()
                        val index = next.getAndIncrement()
                        if (index >= ids.size) break
                        indexOne(ids[index], hasLocationPermission)
                    }
                }
            }
        }
    }

    private suspend fun indexOne(id: Long, hasLocationPermission: Boolean) {
        val photo = photoDao.getById(id) ?: return
        try {
            val exif = openExif(photo, hasLocationPermission)
            val exifTime = PhotoFormat.parseExifDateTime(
                exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            )
            var lat: Double? = photo.lat
            var lng: Double? = photo.lng
            if (hasLocationPermission && exif != null) {
                try {
                    val latLong = exif.latLong
                    if (latLong != null && latLong.size >= 2) {
                        lat = latLong[0]
                        lng = latLong[1]
                    }
                } catch (_: Exception) {
                    // 无定位权限或文件无 GPS：保持原值
                }
            }
            val focalRaw = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0) ?: 0.0
            val apertureRaw = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0) ?: 0.0
            val exposureRaw = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) ?: 0.0
            val isoRaw = (exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0) ?: 0)
                .let { primary ->
                    if (primary > 0) primary else {
                        try {
                            exif?.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0) ?: 0
                        } catch (_: Exception) {
                            0
                        }
                    }
                }
            val city = if (lat != null && lng != null) {
                CityDatabase.cityAt(appContext, lat, lng)
            } else {
                photo.city
            }
            val (ultraHdr, motion) = detectFlags(photo)
            photoDao.updateExif(
                id = id,
                dateTakenMs = exifTime ?: photo.dateTakenMs,
                exifIndexed = true,
                lat = lat,
                lng = lng,
                city = city,
                focalLengthMm = focalRaw.takeIf { it > 0.0 },
                aperture = apertureRaw.takeIf { it > 0.0 },
                exposureTimeSec = exposureRaw.takeIf { it > 0.0 },
                iso = isoRaw.takeIf { it > 0 },
                isUltraHdr = ultraHdr,
                isMotionPhoto = motion,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 单个文件解析失败不阻塞队列，标记为已索引避免反复重试
            try {
                photoDao.updateExif(
                    id = id,
                    dateTakenMs = photo.dateTakenMs,
                    exifIndexed = true,
                    lat = photo.lat,
                    lng = photo.lng,
                    city = photo.city,
                    focalLengthMm = photo.focalLengthMm,
                    aperture = photo.aperture,
                    exposureTimeSec = photo.exposureTimeSec,
                    iso = photo.iso,
                    isUltraHdr = photo.isUltraHdr,
                    isMotionPhoto = photo.isMotionPhoto,
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun openExif(photo: PhotoEntity, hasLocationPermission: Boolean): ExifInterface? {
        val uri = if (hasLocationPermission) {
            try {
                MediaStore.setRequireOriginal(photo.contentUri)
            } catch (_: Exception) {
                photo.contentUri
            }
        } else {
            photo.contentUri
        }
        return try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd -> ExifInterface(pfd.fileDescriptor) }
        } catch (_: Exception) {
            try {
                resolver.openInputStream(uri)?.use { ExifInterface(it) }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** 检测 JPEG 头部 XMP：Ultra HDR JPEG / Motion Photo。 */
    private fun detectFlags(photo: PhotoEntity): Pair<Boolean, Boolean> {
        val mime = photo.mime?.lowercase(Locale.US).orEmpty()
        val isJpeg = mime == "image/jpeg" || mime == "image/jpg" ||
            photo.displayName.endsWith(".jpg", true) || photo.displayName.endsWith(".jpeg", true)
        val isHeic = mime == "image/heic" || mime == "image/heif" ||
            photo.displayName.endsWith(".heic", true) || photo.displayName.endsWith(".heif", true)
        if (!isJpeg && !isHeic) return photo.isUltraHdr to photo.isMotionPhoto
        val buffer = ByteArray(EXIF_HEADER_BYTES)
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
            return photo.isUltraHdr to photo.isMotionPhoto
        }
        if (read <= 0) return photo.isUltraHdr to photo.isMotionPhoto
        val text = String(buffer, 0, read, Charsets.ISO_8859_1).lowercase(Locale.US)
        val ultraHdr = if (isJpeg) {
            text.contains("hdrgm") || text.contains("urn:iso:std:iso:ts:21496")
        } else {
            // Apple gainmap HEIC 按 SDR 展示，不标记为 Ultra HDR
            false
        }
        val motion = text.contains("microvideo") || text.contains("motionphoto") || text.contains("gcamera:motion")
        return ultraHdr to motion
    }

    // ---- 随机流队列 ----

    private fun bucketsForQuery(buckets: List<String>): List<String> =
        buckets.ifEmpty { listOf("__none__") }

    suspend fun countInScope(allScope: Boolean, buckets: List<String>): Int =
        photoDao.countInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))

    suspend fun randomCandidates(allScope: Boolean, buckets: List<String>, limit: Int): List<PhotoEntity> =
        photoDao.randomCandidates(if (allScope) 1 else 0, bucketsForQuery(buckets), limit)

    suspend fun clearRecentSeenInScope(allScope: Boolean, buckets: List<String>) =
        photoDao.clearRecentSeenInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))

    suspend fun markSeen(photoId: Long, capacity: Int) {
        if (capacity <= 0) return
        val seq = recentSeenDao.maxSeq() + 1L
        recentSeenDao.insert(RecentSeenEntity(photoId, seq))
        val entries = recentSeenDao.getAll().map { SeenEntry(it.photoId, it.seq) }
        val toTrim = RecentSeenRules.idsToTrim(entries, capacity)
        if (toTrim.isNotEmpty()) recentSeenDao.deleteByIds(toTrim)
    }

    suspend fun recentSeenIds(): Set<Long> = recentSeenDao.getAll().map { it.photoId }.toSet()

    suspend fun clearRecentSeenForIds(ids: List<Long>) {
        ids.chunked(500).forEach { chunk -> recentSeenDao.deleteByIds(chunk) }
    }

    suspend fun clearAllRecentSeen() = recentSeenDao.deleteAll()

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
        private const val EXIF_HEADER_BYTES = 256 * 1024
    }
}
