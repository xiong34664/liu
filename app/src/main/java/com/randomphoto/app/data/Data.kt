package com.randomphoto.app.data
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.system.Os
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.exifinterface.media.ExifInterface
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import coil.imageLoader
import coil.request.ImageRequest
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*
// ---- Room 实体与 DAO ----
@Entity(tableName = "photo") data class PhotoEntity(
    @PrimaryKey val id: Long, val bucketId: String, val folder: String, val displayName: String, val relativePath: String, val mime: String?, val size: Long, val width: Int, val height: Int,
    val dateTakenMs: Long?, val dateAddedMs: Long, val dateModifiedMs: Long, val exifIndexed: Boolean = false, val lat: Double? = null, val lng: Double? = null, val city: String? = null,
    val focalLengthMm: Double? = null, val aperture: Double? = null, val exposureTimeSec: Double? = null, val iso: Int? = null, val isUltraHdr: Boolean = false, val isMotionPhoto: Boolean = false,
    val dHash: Long? = null, val dHashIndexed: Boolean = false, )
val PhotoEntity.contentUri: Uri get() = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
val PhotoEntity.effectiveTimeMs: Long get() = TimeRules.resolveTimestamp(dateTakenMs, dateAddedMs, dateModifiedMs)
val PhotoEntity.addressLabel: String? get() = PhotoFormat.addressLabel(city, lat, lng)
val PhotoEntity.fullPath: String get() = PhotoFormat.fullPath(relativePath, displayName)
@Entity(tableName = "deck") data class DeckEntity(@PrimaryKey val pos: Int, val photoId: Long)
@Entity(tableName = "pending_delete") data class PendingDeleteEntity(@PrimaryKey val photoId: Long, val markedAt: Long)
@Entity(tableName = "cleanup_stat") data class CleanupStatEntity(@PrimaryKey val monthKey: String, val count: Int, val bytes: Long)
data class PhotoSyncKey(
    @ColumnInfo(name = "id") val id: Long, @ColumnInfo(name = "dateModifiedMs") val dateModifiedMs: Long,
    @ColumnInfo(name = "exifIndexed") val exifIndexed: Boolean, )
data class CityRecalcRow(val id: Long, val lat: Double, val lng: Double, val city: String?)
@Dao interface PhotoDao {
    @Query("SELECT * FROM photo") fun observeAll(): Flow<List<PhotoEntity>>
    @Query("SELECT * FROM photo WHERE id = :id") fun observeById(id: Long): Flow<PhotoEntity?>
    @Query("SELECT * FROM photo WHERE id IN (:ids)") suspend fun getByIds(ids: List<Long>): List<PhotoEntity>
    @Query("SELECT id, dateModifiedMs, exifIndexed FROM photo") suspend fun loadSyncKeys(): List<PhotoSyncKey>
    @Query("SELECT id, lat, lng, city FROM photo WHERE lat IS NOT NULL AND lng IS NOT NULL") suspend fun cityRecalcRows(): List<CityRecalcRow>
    @Query("UPDATE photo SET city = :city WHERE id = :id AND lat = :lat AND lng = :lng AND (city IS NULL OR city != :city)") suspend fun updateCity(id: Long, lat: Double, lng: Double, city: String)
    @Query("SELECT id FROM photo WHERE city IS NULL AND lat IS NOT NULL") suspend fun idsWithGpsMissingCity(): List<Long>
    @Query("SELECT id FROM photo WHERE lat IS NULL") suspend fun idsMissingGps(): List<Long>
    @Query("SELECT id FROM photo WHERE dHashIndexed = 0 ORDER BY dateModifiedMs DESC LIMIT :limit") suspend fun unindexedHashIds(limit: Int): List<Long>
    @Query("UPDATE photo SET dHash = :hash, dHashIndexed = 1 WHERE id = :id AND dateModifiedMs = :dateModifiedMs") suspend fun updateHash(id: Long, hash: Long?, dateModifiedMs: Long)
    @Query("SELECT COUNT(*) FROM photo WHERE dHashIndexed = 0") fun observeUnindexedHashCount(): Flow<Int>
    @Query("UPDATE photo SET dateTakenMs = :dateTakenMs, exifIndexed = 1, lat = :lat, lng = :lng, city = :city, focalLengthMm = :focalLengthMm, aperture = :aperture, exposureTimeSec = :exposureTimeSec, iso = :iso, isUltraHdr = :isUltraHdr, isMotionPhoto = :isMotionPhoto WHERE id = :id")
    suspend fun updateExif(id: Long, dateTakenMs: Long?, lat: Double?, lng: Double?, city: String?, focalLengthMm: Double?, aperture: Double?, exposureTimeSec: Double?, iso: Int?, isUltraHdr: Boolean, isMotionPhoto: Boolean)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(photos: List<PhotoEntity>)
    @Query("DELETE FROM photo WHERE id IN (:ids)") suspend fun deleteByIds(ids: List<Long>)
    @Query("DELETE FROM pending_delete WHERE photoId IN (:ids)") suspend fun deletePending(ids: List<Long>)
    @Query("SELECT COUNT(*) FROM photo") fun observeCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE exifIndexed = 0") fun observeUnindexedCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))") fun observeCountInScope(allScope: Int, buckets: List<String>): Flow<Int>
    @Query("SELECT COUNT(*) FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))") suspend fun countInScope(allScope: Int, buckets: List<String>): Int
    @Query("SELECT id FROM photo WHERE (:allScope = 1 OR bucketId IN (:buckets))") suspend fun scopeIds(allScope: Int, buckets: List<String>): List<Long>
}
@Dao interface DeckDao {
    @Query("DELETE FROM deck") suspend fun clear()
    @Insert suspend fun insertAll(items: List<DeckEntity>)
    @Query("SELECT photoId FROM deck ORDER BY pos") suspend fun getAllIds(): List<Long>
}
@Dao interface PendingDeleteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(entity: PendingDeleteEntity)
    @Query("DELETE FROM pending_delete WHERE photoId = :photoId") suspend fun delete(photoId: Long)
    @Query("DELETE FROM pending_delete WHERE photoId IN (:ids)") suspend fun deleteByIds(ids: List<Long>)
    @Query("SELECT photoId FROM pending_delete") suspend fun getIds(): List<Long>
    @Query("SELECT photoId FROM pending_delete") fun observeIds(): Flow<List<Long>>
    @Query("SELECT COUNT(*) FROM pending_delete") fun observeCount(): Flow<Int>
    @Query("SELECT photo.* FROM photo INNER JOIN pending_delete ON photo.id = pending_delete.photoId ORDER BY pending_delete.markedAt DESC")
    fun observePendingPhotos(): Flow<List<PhotoEntity>>
}
@Dao interface CleanupStatDao {
    @Query("INSERT INTO cleanup_stat (monthKey, count, bytes) VALUES (:monthKey, :count, :bytes) ON CONFLICT(monthKey) DO UPDATE SET count = count + :count, bytes = bytes + :bytes")
    suspend fun add(monthKey: String, count: Int, bytes: Long)
    @Query("SELECT * FROM cleanup_stat ORDER BY monthKey") fun observeAll(): Flow<List<CleanupStatEntity>>
}
@Database(entities = [PhotoEntity::class, PendingDeleteEntity::class, DeckEntity::class, CleanupStatEntity::class], version = 4, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun pendingDeleteDao(): PendingDeleteDao
    abstract fun deckDao(): DeckDao
    abstract fun cleanupStatDao(): CleanupStatDao
    companion object {
        @Volatile private var instance: AppDatabase? = null
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `deck` (`pos` INTEGER NOT NULL, `photoId` INTEGER NOT NULL, PRIMARY KEY(`pos`))")
                db.execSQL("DROP TABLE IF EXISTS `recent_seen`")
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `photo` ADD COLUMN `dHash` INTEGER")
                db.execSQL("ALTER TABLE `photo` ADD COLUMN `dHashIndexed` INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CleanupStatsRules.CREATE_TABLE_SQL)
            }
        }
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "random_photo.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { instance = it }
        }
    }
}
// ---- 随机牌堆 + 待删除区仓储 / MediaStore 两段式索引 ----
class PhotoRepository(context: Context) {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val db = AppDatabase.get(appContext)
    private val photoDao = db.photoDao()
    private val deckDao = db.deckDao()
    private val pendingDao = db.pendingDeleteDao()
    private val cleanupDao = db.cleanupStatDao()
    private val cityPrefs = appContext.getSharedPreferences(CITY_RECALC_PREFS, Context.MODE_PRIVATE)
    val photos: Flow<List<PhotoEntity>> = photoDao.observeAll()
    val cleanupStats: Flow<List<CleanupStatEntity>> = cleanupDao.observeAll()
    val pendingPhotos: Flow<List<PhotoEntity>> = pendingDao.observePendingPhotos()
    val pendingCount: Flow<Int> = pendingDao.observeCount()
    val pendingIdsFlow: Flow<List<Long>> = pendingDao.observeIds()
    val unindexedHashCount: Flow<Int> = photoDao.observeUnindexedHashCount()
    fun observePhoto(id: Long): Flow<PhotoEntity?> = photoDao.observeById(id)
    fun observePhotoCount(): Flow<Int> = photoDao.observeCount()
    fun observeUnindexedCount(): Flow<Int> = photoDao.observeUnindexedCount()
    fun observeScopeCount(allScope: Boolean, buckets: List<String>): Flow<Int> = photoDao.observeCountInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun getPhotos(ids: List<Long>): List<PhotoEntity> = if (ids.isEmpty()) emptyList() else ids.distinct().chunked(500).flatMap { photoDao.getByIds(it) }
    suspend fun idsWithGpsMissingCity(): List<Long> = photoDao.idsWithGpsMissingCity()
    suspend fun idsMissingGps(): List<Long> = photoDao.idsMissingGps()
    /**
     * 数据集版本升级后后台重算有 GPS 的存量照片 city：仅更新 city 字段，不重写其它字段；
     * 低优先级单线程分批写回，可在浏览时并行执行；SQL 带 lat/lng 条件避免覆盖并发 EXIF 结果。
     * 全部完成后才记录版本号；中断/失败下次启动重跑（幂等，city 未变不写）。
     */
    suspend fun recalcCitiesIfNeeded() {
        if (!CityRules.needsRecalc(cityPrefs.getInt(KEY_CITY_DATASET_VERSION, 0))) return
        withContext(cityDispatcher) {
            val rows = photoDao.cityRecalcRows()
            rows.chunked(CITY_RECALC_BATCH).forEach { chunk ->
                val updates = CityRules.planCityUpdates(chunk.map { CityRules.PhotoCity(it.id, it.lat, it.lng, it.city) }) { lat, lng -> CityDatabase.cityAt(appContext, lat, lng) }
                if (updates.isNotEmpty()) db.withTransaction {
                    updates.forEach { u -> photoDao.updateCity(u.id, u.lat, u.lng, u.city) }
                }
                delay(CITY_RECALC_BATCH_DELAY_MS)
            }
            cityPrefs.edit().putInt(KEY_CITY_DATASET_VERSION, CityRules.DATASET_VERSION).apply()
        }
    }
    /**
     * 第一段：MediaStore 分页元数据快扫，过滤 IS_PENDING=0、IS_TRASHED=0；清理系统中已不存在的记录（含待删除区）。
     * 使用 (DATE_MODIFIED, _ID) 键集分页，避免大相册 OFFSET 扫描。返回需要 EXIF 索引的 id。
     */
    suspend fun syncMetadata(): List<Long>? = withContext(Dispatchers.IO) {
        try {
            val existing = photoDao.loadSyncKeys().associateBy { it.id }
            val seenIds = HashSet<Long>(); val needsExif = ArrayList<Long>()
            var cursorModifiedMs: Long? = null; var cursorId = 0L
            while (true) {
                val page = queryPage(cursorModifiedMs, cursorId, PAGE_SIZE) ?: return@withContext null
                if (page.isEmpty()) break
                val toUpsert = ArrayList<PhotoEntity>()
                for (entity in page) {
                    seenIds.add(entity.id); val old = existing[entity.id]
                    if (old == null || old.dateModifiedMs != entity.dateModifiedMs) { toUpsert.add(entity); needsExif.add(entity.id) }
                    else if (!old.exifIndexed) needsExif.add(entity.id)
                }
                toUpsert.chunked(200).forEach { photoDao.upsertAll(it) }
                val last = page.last(); cursorModifiedMs = last.dateModifiedMs; cursorId = last.id
                if (page.size < PAGE_SIZE) break
            }
            existing.keys.filter { it !in seenIds }.chunked(500).forEach { chunk -> photoDao.deleteByIds(chunk); photoDao.deletePending(chunk) }
            needsExif
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    private fun queryPage(afterModifiedMs: Long?, afterId: Long, limit: Int): List<PhotoEntity>? {
        val projection = arrayOf( MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DATE_MODIFIED, )
        val selection = buildString {
            append("${MediaStore.Images.Media.IS_PENDING} = 0 AND ${MediaStore.Images.Media.IS_TRASHED} = 0")
            if (afterModifiedMs != null) {
                val sec = afterModifiedMs / 1000L
                append(" AND (${MediaStore.Images.Media.DATE_MODIFIED} < $sec OR (${MediaStore.Images.Media.DATE_MODIFIED} = $sec AND ${MediaStore.Images.Media._ID} < $afterId))")
            }
        }
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val c = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, args, null) ?: return null
        c.use { cur -> val idIdx = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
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
                result.add(PhotoEntity( id = id, bucketId = cur.getStringOrNull(bucketIdIdx) ?: "folder:$folder", folder = folder, displayName = displayName,
                    relativePath = relativePath, mime = cur.getStringOrNull(mimeIdx), size = cur.longOrZero(sizeIdx),
                    width = cur.intOrZero(widthIdx), height = cur.intOrZero(heightIdx), dateTakenMs = cur.longOrZero(takenIdx).takeIf { it > 0L },
                    dateAddedMs = cur.longOrZero(addedIdx) * 1000L, dateModifiedMs = cur.longOrZero(modifiedIdx) * 1000L, ))
            }
            return result
        }
    }
    private fun Cursor.getStringOrNull(index: Int): String? = if (index < 0 || isNull(index)) null else getString(index)
    private fun Cursor.longOrZero(index: Int): Long = if (index < 0) 0L else getLong(index)
    private fun Cursor.intOrZero(index: Int): Int = if (index < 0) 0 else getInt(index)
    /** 第二段：后台 EXIF 并发索引（每批 100 张、8 并发，批量写回，避免逐行触发整表刷新）。 */
    suspend fun indexExif(ids: List<Long>, hasLocationPermission: Boolean) {
        if (ids.isEmpty()) return
        withContext(Dispatchers.IO) {
            val byId = getPhotos(ids).associateBy { it.id }
            val validIds = ids.filter { it in byId }
            coroutineScope {
                validIds.chunked(EXIF_BATCH).forEach { chunk -> val batch = ArrayList<PhotoEntity>(chunk.size)
                    chunk.chunked(EXIF_CONCURRENCY).forEach { wave -> batch.addAll(wave.map { async { indexOne(byId.getValue(it), hasLocationPermission) } }.awaitAll())
                    }
                    if (batch.isNotEmpty()) db.withTransaction { batch.forEach { p ->
                        photoDao.updateExif(p.id, p.dateTakenMs, p.lat, p.lng, p.city, p.focalLengthMm, p.aperture, p.exposureTimeSec, p.iso, p.isUltraHdr, p.isMotionPhoto)
                    } }
                }
            }
        }
    }
    private fun indexOne(photo: PhotoEntity, hasLocationPermission: Boolean): PhotoEntity {
        return try {
            val uri = if (hasLocationPermission) { try { MediaStore.setRequireOriginal(photo.contentUri) } catch (_: Exception) { photo.contentUri } } else photo.contentUri
            val (exif, flags) = openExifAndFlags(photo, uri)
            val exifTime = PhotoFormat.parseExifDateTime(exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            var lat = photo.lat; var lng = photo.lng
            if (hasLocationPermission && exif != null) { try { exif.latLong?.let { if (it.size >= 2) { lat = it[0]; lng = it[1] } } } catch (_: Exception) {} }
            val focal = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0) ?: 0.0
            val aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0) ?: 0.0
            val exposure = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) ?: 0.0
            val iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)?.takeIf { it > 0 } ?: exif?.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)?.takeIf { it > 0 }
            val city = if (lat != null && lng != null) CityDatabase.cityAt(appContext, lat, lng) else photo.city
            photo.copy(dateTakenMs = exifTime ?: photo.dateTakenMs, exifIndexed = true, lat = lat, lng = lng, city = city, focalLengthMm = focal.takeIf { it > 0.0 }, aperture = aperture.takeIf { it > 0.0 }, exposureTimeSec = exposure.takeIf { it > 0.0 }, iso = iso, isUltraHdr = flags.first, isMotionPhoto = flags.second)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { photo.copy(exifIndexed = true) }
    }
    /**
     * 第三段：后台低优先级分批计算 64 位 dHash（每批 40 张写回一事务，批间让出 60ms，可取消）。
     * 专用单线程 + THREAD_PRIORITY_BACKGROUND，不进浏览/手势路径；解码直接缩放到 9×8 灰度，避免全分辨率解码。
     */
    suspend fun indexDHash() {
        withContext(hashDispatcher) {
            val started = SystemClock.elapsedRealtime(); var processed = 0
            while (currentCoroutineContext().isActive) {
                val ids = photoDao.unindexedHashIds(HASH_BATCH)
                if (ids.isEmpty()) break
                val photos = getPhotos(ids)
                if (photos.isEmpty()) { delay(HASH_BATCH_DELAY_MS); continue }
                val updates = photos.map { Triple(it.id, computeDHash(it.contentUri), it.dateModifiedMs) }
                db.withTransaction { updates.forEach { (id, hash, modified) -> photoDao.updateHash(id, hash, modified) } }
                processed += updates.size
                delay(HASH_BATCH_DELAY_MS)
            }
            if (processed > 0) Log.i("DHashPerf", "indexed=$processed elapsedMs=${SystemClock.elapsedRealtime() - started}")
        }
    }
    private fun computeDHash(uri: Uri): Long? = try {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(DHashRules.WIDTH, DHashRules.HEIGHT)
            decoder.setOnPartialImageListener { false }
        }
        try {
            val w = bitmap.width; val h = bitmap.height
            val gray = IntArray(DHashRules.WIDTH * DHashRules.HEIGHT)
            for (y in 0 until DHashRules.HEIGHT) {
                val sy = if (h <= 1) 0 else y * (h - 1) / (DHashRules.HEIGHT - 1)
                for (x in 0 until DHashRules.WIDTH) {
                    val sx = if (w <= 1) 0 else x * (w - 1) / (DHashRules.WIDTH - 1)
                    val p = bitmap.getPixel(sx, sy)
                    gray[y * DHashRules.WIDTH + x] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                }
            }
            DHashRules.hash(gray)
        } finally { bitmap.recycle() }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    /** 打开 EXIF 并检测 Ultra HDR / Motion Photo：复用同一 FD 读文件头，无 XMP 时避免第二次打开。 */
    private fun openExifAndFlags(photo: PhotoEntity, uri: Uri): Pair<ExifInterface?, Pair<Boolean, Boolean>> {
        val mime = photo.mime?.lowercase(Locale.US).orEmpty(); val name = photo.displayName
        val isJpeg = mime == "image/jpeg" || mime == "image/jpg" || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)
        val isHeic = mime == "image/heic" || mime == "image/heif" || name.endsWith(".heic", true) || name.endsWith(".heif", true)
        val fallback = photo.isUltraHdr to photo.isMotionPhoto
        fun flagsFromText(exif: ExifInterface?): Pair<Boolean, Boolean> {
            if (!isJpeg && !isHeic) return fallback
            val raw = exif?.getAttribute(ExifInterface.TAG_XMP) ?: return fallback
            val lower = raw.lowercase(Locale.US)
            return (isJpeg && (lower.contains("hdrgm") || lower.contains("urn:iso:std:iso:ts:21496"))) to (lower.contains("microvideo") || lower.contains("motionphoto") || lower.contains("gcamera:motion"))
        }
        fun flagsFromBytes(exif: ExifInterface?, buf: ByteArray, len: Int): Pair<Boolean, Boolean> {
            if (!isJpeg && !isHeic) return fallback
            if (exif?.getAttribute(ExifInterface.TAG_XMP) != null) return flagsFromText(exif)
            if (len <= 0) return fallback
            return (isJpeg && (containsAscii(buf, len, P_HDRGM) || containsAscii(buf, len, P_ISO21496))) to
                (containsAscii(buf, len, P_MICROVIDEO) || containsAscii(buf, len, P_MOTIONPHOTO) || containsAscii(buf, len, P_GCAMERA))
        }
        val buf = headerBuffer.get()!!
        try {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                return exif to if (isJpeg || isHeic) flagsFromBytes(exif, buf, readFd(pfd.fileDescriptor, buf)) else fallback
            }
        } catch (_: Exception) {}
        val exif = try { resolver.openInputStream(uri)?.use { ExifInterface(it) } } catch (_: Exception) { null }
        return exif to if (isJpeg || isHeic) flagsFromBytes(exif, buf, readStream(uri, buf)) else fallback
    }
    private fun readFd(fd: FileDescriptor, buf: ByteArray): Int {
        var read = 0
        try { while (read < buf.size) { val n = Os.pread(fd, buf, read, buf.size - read, read.toLong()); if (n <= 0) break; read += n } } catch (_: Throwable) { return 0 }
        return read
    }
    private fun readStream(uri: Uri, buf: ByteArray): Int {
        var read = 0
        try { resolver.openInputStream(uri)?.use { input -> while (read < buf.size) { val n = input.read(buf, read, buf.size - read); if (n <= 0) break; read += n } } } catch (_: Exception) { return 0 }
        return read
    }
    private fun containsAscii(data: ByteArray, len: Int, pattern: ByteArray): Boolean {
        val last = len - pattern.size; var i = 0
        outer@ while (i <= last) {
            var j = 0
            while (j < pattern.size) {
                val raw = data[i + j].toInt() and 0xFF
                val c = if (raw in 65..90) raw + 32 else raw
                if (c != pattern[j].toInt()) { i++; continue@outer }
                j++
            }
            return true
        }
        return false
    }
    private fun bucketsForQuery(buckets: List<String>): List<String> = buckets.ifEmpty { listOf("__none__") }
    suspend fun countInScope(allScope: Boolean, buckets: List<String>): Int = photoDao.countInScope(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun scopeIds(allScope: Boolean, buckets: List<String>): List<Long> = photoDao.scopeIds(if (allScope) 1 else 0, bucketsForQuery(buckets))
    suspend fun replaceDeck(ids: List<Long>) = db.withTransaction {
        deckDao.clear(); if (ids.isNotEmpty()) deckDao.insertAll(ids.mapIndexed { i, id -> DeckEntity(i, id) })
    }
    suspend fun loadDeckIds(): List<Long> = deckDao.getAllIds()
    suspend fun addPending(photoId: Long) { pendingDao.insert(PendingDeleteEntity(photoId, System.currentTimeMillis())) }
    suspend fun removePending(photoId: Long) { pendingDao.delete(photoId) }
    suspend fun removePending(ids: List<Long>) { ids.chunked(500).forEach { chunk -> pendingDao.deleteByIds(chunk) } }
    suspend fun pendingIds(): List<Long> = pendingDao.getIds()
    /** 系统回收站删除成功回调：先按本地自然月累计张数与估算字节（仅统计仍存在的照片），再移除本地记录；同一事务保证一次回调只记一次。 */
    suspend fun confirmTrashed(ids: List<Long>) = db.withTransaction {
        val photos = getPhotos(ids)
        val stat = CleanupStatsRules.record(ids, photos.associate { it.id to it.size }, System.currentTimeMillis())
        if (stat != null) cleanupDao.add(stat.monthKey, stat.count, stat.bytes)
        ids.chunked(500).forEach { chunk -> photoDao.deleteByIds(chunk); pendingDao.deleteByIds(chunk) }
    }
    companion object {
        private const val PAGE_SIZE = 500; private const val EXIF_CONCURRENCY = 12; private const val EXIF_BATCH = 100; private const val HEADER_BYTES = 64 * 1024
        private const val HASH_BATCH = 40; private const val HASH_BATCH_DELAY_MS = 60L
        private const val CITY_RECALC_PREFS = "city_dataset"; private const val KEY_CITY_DATASET_VERSION = "dataset_version"
        private const val CITY_RECALC_BATCH = 200; private const val CITY_RECALC_BATCH_DELAY_MS = 20L
        private val hashDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); runnable.run() }, "dHashIndex").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        private val cityDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); runnable.run() }, "cityRecalc").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        private val headerBuffer = object : ThreadLocal<ByteArray>() { override fun initialValue() = ByteArray(HEADER_BYTES) }
        private val P_HDRGM = "hdrgm".toByteArray(); private val P_ISO21496 = "urn:iso:std:iso:ts:21496".toByteArray()
        private val P_MICROVIDEO = "microvideo".toByteArray(); private val P_MOTIONPHOTO = "motionphoto".toByteArray(); private val P_GCAMERA = "gcamera:motion".toByteArray()
    }
}
// ---- 离线城市库（GeoNames 重建城市级数据集，CC BY 4.0；见 tools/build_cities.py）：首次需要时在 IO 线程加载并常驻内存，不联网 ----
object CityDatabase {
    private const val ASSET_NAME = "cities15000.tsv"
    @Volatile private var index: CityIndex? = null
    /** 无 GPS 坐标返回 null；60km 内无城市返回「未知地点」。 */
    fun cityAt(context: Context, lat: Double, lng: Double): String? {
        if (lat.isNaN() || lng.isNaN()) return null
        val current = index ?: synchronized(this) { index ?: load(context.applicationContext).also { index = it } }
        return CityRules.cityOrUnknown(current, lat, lng)
    }
    private fun load(context: Context): CityIndex {
        val points = ArrayList<CityPoint>(4096)
        context.assets.open(ASSET_NAME).bufferedReader().useLines { lines -> lines.forEach { line ->
            val parts = line.split('\t')
            if (parts.size < 6) return@forEach
            val lat = parts[0].toDoubleOrNull() ?: return@forEach
            val lng = parts[1].toDoubleOrNull() ?: return@forEach
            val name = parts[2].trim()
            val pop = parts[5].toLongOrNull() ?: 0L
            if (name.isNotEmpty()) points.add(CityPoint(lat, lng, name, pop))
        } }
        return CityIndex(points)
    }
}
// ---- 图片加载辅助：Coil 按屏幕尺寸采样解码、预取，以及 Android 14+ 的 HDR 解码路径 ----
object PhotoImageSupport {
    fun memoryCacheKey(photo: PhotoEntity, widthPx: Int, heightPx: Int) = "photo-${photo.id}-${photo.dateModifiedMs}-${widthPx}x$heightPx"
    fun request(context: Context, photo: PhotoEntity, widthPx: Int, heightPx: Int): ImageRequest {
        val builder = ImageRequest.Builder(context).data(photo.contentUri).crossfade(false)
        if (widthPx > 0 && heightPx > 0) { builder.size(widthPx, heightPx); builder.memoryCacheKey(memoryCacheKey(photo, widthPx, heightPx)) }
        return builder.build()
    }
    fun isCached(context: Context, photo: PhotoEntity, widthPx: Int, heightPx: Int): Boolean =
        context.imageLoader.memoryCache?.get(coil.memory.MemoryCache.Key(memoryCacheKey(photo, widthPx, heightPx))) != null
    fun prefetch(context: Context, photos: List<PhotoEntity>, widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val loader = context.imageLoader
        for (photo in photos) loader.enqueue(request(context, photo, widthPx, heightPx))
    }
}
object PhotoHdrDecoder {
    private const val CACHE_LIMIT = 2
    private const val MAX_DECODE_PIXELS = 4_000_000.0
    private val cache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {}
    // 双卡跟手：全进程 HDR 在途解码串行化，避免两张 HDR 同时解码造成内存峰值。
    private val decodeMutex = Mutex()
    private fun cacheKey(photo: PhotoEntity) = "${photo.id}:${photo.dateModifiedMs}"
    private fun isHeic(photo: PhotoEntity): Boolean {
        val mime = photo.mime?.lowercase(Locale.US).orEmpty()
        return mime == "image/heic" || mime == "image/heif" || photo.displayName.endsWith(".heic", true) || photo.displayName.endsWith(".heif", true)
    }
    fun isHdrCandidate(photo: PhotoEntity): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && (photo.isUltraHdr || isHeic(photo))
    private fun cached(photo: PhotoEntity): Bitmap? = synchronized(cache) { cache[cacheKey(photo)] }
    private fun putCache(photo: PhotoEntity, bitmap: Bitmap) {
        synchronized(cache) {
            cache[cacheKey(photo)] = bitmap
            while (cache.size > CACHE_LIMIT) {
                val iterator = cache.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next(); iterator.remove()
            }
        }
    }
    /**
     * Android 14+ ImageDecoder + Gainmap：Ultra HDR JPEG 保留 Gainmap，10-bit HEIC 尽力按 HDR 解码，
     * 失败返回 null，由调用方自动降级为 SDR 基础图（Coil）。
     */
    suspend fun decode(context: Context, photo: PhotoEntity, targetWidthPx: Int, targetHeightPx: Int): Bitmap? = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@withContext null
            cached(photo)?.let { return@withContext it }
            decodeMutex.withLock {
                cached(photo)?.let { return@withLock it }
                val bitmap = decodeOnce(context, photo, targetWidthPx, targetHeightPx, desiredHdr = true)
                    ?: decodeOnce(context, photo, targetWidthPx, targetHeightPx, desiredHdr = false)
                if (bitmap != null) putCache(photo, bitmap)
                bitmap
            }
        }
    private fun decodeOnce(context: Context, photo: PhotoEntity, targetWidthPx: Int, targetHeightPx: Int, desiredHdr: Boolean): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, photo.contentUri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ -> decoder.allocator = if (desiredHdr) ImageDecoder.ALLOCATOR_HARDWARE else ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width; val srcH = info.size.height
                if (srcW > 0 && srcH > 0 && targetWidthPx > 0 && targetHeightPx > 0) {
                    var scale = maxOf(targetWidthPx.toFloat() / srcW, targetHeightPx.toFloat() / srcH).coerceAtMost(1f)
                    val pixels = srcW.toLong() * srcH.toLong() * scale * scale
                    if (pixels > MAX_DECODE_PIXELS) scale *= sqrt(MAX_DECODE_PIXELS / pixels).toFloat()
                    val w = (srcW * scale).roundToInt().coerceAtLeast(1); val h = (srcH * scale).roundToInt().coerceAtLeast(1)
                    if (w != srcW || h != srcH) decoder.setTargetSize(w, h)
                }
                // 保留宽色域 / HDR：不设置 targetColorSpace 转 SDR，由系统解码器保留 Gainmap
                decoder.setOnPartialImageListener { false }
            }
            if (bitmap.width > 0 && bitmap.height > 0) bitmap else { bitmap.recycle(); null }
        } catch (_: Throwable) { null }
    }
}
// ---- LIVE 缓存维护：启动/退后台/提取结束时在后台线程清理超限与遗留文件 ----
object LiveCache {
    private const val PREFS = "cache_maintenance"
    private const val KEY_LEGACY_VERSION = "legacy_cleanup_version"
    private const val LEGACY_VERSION = 1
    private val lock = Any()
    private val playingIds = HashSet<Long>()
    private val extractingIds = HashSet<Long>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "liveCache").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    fun markPlaying(photoId: Long) = synchronized(lock) { playingIds.add(photoId) }
    internal fun markExtracting(photoId: Long) = synchronized(lock) { extractingIds.add(photoId) }
    private fun trimNow(cacheDir: File) = synchronized(lock) {
        CacheRules.trimLiveCache(cacheDir, playingIds.toSet(), extractingIds.toSet())
    }
    private fun submit(task: () -> Unit) {
        try { executor.execute { try { task() } catch (_: Throwable) {} } } catch (_: Throwable) {}
    }
    /** 启动时：首次升级清理旧版 live_* 与 image_cache，随后按上限裁剪。 */
    fun onAppStart(context: Context) {
        val app = context.applicationContext
        submit {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt(KEY_LEGACY_VERSION, 0) < LEGACY_VERSION) {
                synchronized(lock) { CacheRules.cleanupLegacyCache(app.cacheDir, playingIds + extractingIds) }
                prefs.edit().putInt(KEY_LEGACY_VERSION, LEGACY_VERSION).apply()
            }
            trimNow(app.cacheDir)
        }
    }
    /** 退后台空闲时清理超限与遗留 tmp。 */
    fun onAppBackground(context: Context) {
        val app = context.applicationContext
        submit { trimNow(app.cacheDir) }
    }
    /** 播放结束/组合销毁：解除保护并在后台重新按上限清理。 */
    fun onPlaybackStopped(context: Context, photoId: Long) {
        synchronized(lock) { playingIds.remove(photoId) }
        onAppBackground(context)
    }
    /** 提取结束（成功/失败/取消）：解除提取保护并在后台裁剪。 */
    fun onExtractionFinished(context: Context, photoId: Long) {
        synchronized(lock) { extractingIds.remove(photoId) }
        onAppBackground(context)
    }
}
// ---- LIVE（Motion Photo）：从 JPEG 末尾提取内嵌 MP4 到缓存目录，用于长按原地播放 ----
object MotionPhotoExtractor {
    suspend fun extractVideo(context: Context, photo: PhotoEntity): File? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val out = File(app.cacheDir, "live_${photo.id}.mp4")
        val tmp = File(app.cacheDir, "live_${photo.id}.tmp")
        LiveCache.markExtracting(photo.id)
        var publishing = false
        try {
            try {
                if (out.exists() && out.length() > 1024L) return@withContext out
                val start = findLastFtypStart(app, photo) ?: return@withContext null
                var copied = 0L
                app.contentResolver.openInputStream(photo.contentUri)?.use { input ->
                    var skipped = 0L; val buf = ByteArray(64 * 1024)
                    while (skipped < start) {
                        val r = input.read(buf, 0, minOf(buf.size.toLong(), start - skipped).toInt())
                        if (r <= 0) return@withContext null
                        skipped += r
                    }
                    tmp.outputStream().use { output -> while (true) { val r = input.read(buf); if (r <= 0) break; output.write(buf, 0, r); copied += r } }
                } ?: return@withContext null
                if (copied < 1024L) return@withContext null
                publishing = true
                if (out.exists()) out.delete()
                if (tmp.renameTo(out)) publishing = false
                else { tmp.copyTo(out, overwrite = true); tmp.delete(); publishing = false }
                out
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        } finally {
            if (publishing) out.delete()
            tmp.delete()
            LiveCache.onExtractionFinished(app, photo.id)
        }
    }
    /** 单缓冲 + 12 字节重叠查找最后一个带合法长度的 "ftyp"，避免逐块复制分配。 */
    private fun findLastFtypStart(context: Context, photo: PhotoEntity): Long? {
        val chunk = 64 * 1024; val buf = ByteArray(chunk + 12)
        var carry = 0; var readPos = 0L; var lastStart: Long? = null
        try {
            context.contentResolver.openInputStream(photo.contentUri)?.use { input -> while (true) {
                    val r = input.read(buf, carry, chunk)
                    if (r <= 0) break
                    val len = carry + r; val base = readPos - carry; var i = 0
                    while (i <= len - 4) {
                        if (buf[i] == F && buf[i + 1] == T && buf[i + 2] == Y && buf[i + 3] == P) {
                            if (i >= 4) {
                                val size = readIntBE(buf, i - 4)
                                if (size in 8L..(2L * 1024 * 1024 * 1024)) lastStart = base + i - 4
                            }
                            i += 4
                        } else i++ }
                    readPos += r; carry = minOf(12, len); System.arraycopy(buf, len - carry, buf, 0, carry)
                }
            }
        } catch (_: Throwable) { return null }
        return lastStart
    }
    private val F = 'f'.code.toByte(); private val T = 't'.code.toByte(); private val Y = 'y'.code.toByte(); private val P = 'p'.code.toByte()
    private fun readIntBE(data: ByteArray, offset: Int): Long = ((data[offset].toLong() and 0xFF) shl 24) or ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or (data[offset + 3].toLong() and 0xFF)
}
// ---- DataStore 设置与会话 ----
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
data class AppSettings( val selectedFolders: Set<String> = emptySet(), val scopeConfigured: Boolean = false,
    val welcomeDone: Boolean = false, val guideSeen: Boolean = false, val groupSize: Int = DeckRules.DEFAULT_GROUP_SIZE, )
data class SessionState( val groupStartPos: Int = 0, val groupSize: Int = 0, val currentIndex: Int = 0, val viewedPositions: Set<Int> = emptySet(), val lastViewedPhotoId: Long? = null,
    val roundPending: Boolean = false, val hasSession: Boolean = false, )
class SettingsStore(private val context: Context) {
    private val selectedFolders = stringSetPreferencesKey("selected_folders"); private val scopeConfigured = booleanPreferencesKey("scope_configured")
    private val welcomeDone = booleanPreferencesKey("welcome_done"); private val guideSeen = booleanPreferencesKey("guide_seen")
    private val groupSize = intPreferencesKey("group_size"); private val sessionStart = intPreferencesKey("session_group_start")
    private val sessionGroupSize = intPreferencesKey("session_group_size"); private val sessionIndex = intPreferencesKey("session_current_index")
    private val sessionViewed = stringPreferencesKey("session_viewed_positions"); private val sessionLastViewed = longPreferencesKey("session_last_viewed_id")
    private val sessionRoundPending = booleanPreferencesKey("session_round_pending")
    private val prefs: Flow<Preferences> = context.dataStore.data.catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
    val settings: Flow<AppSettings> = prefs.map { p -> AppSettings( selectedFolders = p[selectedFolders] ?: emptySet(), scopeConfigured = p[scopeConfigured] ?: false,
            welcomeDone = p[welcomeDone] ?: false, guideSeen = p[guideSeen] ?: false, groupSize = DeckRules.normalizeGroupSize(p[groupSize] ?: DeckRules.DEFAULT_GROUP_SIZE), )
    }.distinctUntilChanged()
    suspend fun readSettings(): AppSettings = settings.first()
    suspend fun readSession(): SessionState {
        val p = prefs.first(); val start = p[sessionStart] ?: return SessionState()
        return SessionState( groupStartPos = start, groupSize = p[sessionGroupSize] ?: 0, currentIndex = p[sessionIndex] ?: 0,
            viewedPositions = DeckRules.parsePositions(p[sessionViewed]), lastViewedPhotoId = p[sessionLastViewed]?.takeIf { it > 0L }, roundPending = p[sessionRoundPending] ?: false, hasSession = true, )
    }
    private fun MutablePreferences.clearSessionKeys() {
        remove(sessionStart); remove(sessionGroupSize); remove(sessionIndex)
        remove(sessionViewed); remove(sessionLastViewed); remove(sessionRoundPending)
    }
    suspend fun saveSession(state: SessionState) {
        context.dataStore.edit { p -> p[sessionStart] = state.groupStartPos; p[sessionGroupSize] = state.groupSize; p[sessionIndex] = state.currentIndex
            p[sessionViewed] = DeckRules.formatPositions(state.viewedPositions)
            if (state.lastViewedPhotoId == null) p.remove(sessionLastViewed) else p[sessionLastViewed] = state.lastViewedPhotoId
            p[sessionRoundPending] = state.roundPending
        }
    }
    suspend fun clearSession() = context.dataStore.edit { it.clearSessionKeys() }
    suspend fun setSelectedFolders(folders: Set<String>) { context.dataStore.edit { p -> p[selectedFolders] = folders; p[scopeConfigured] = true; p.clearSessionKeys() } }
    suspend fun setGroupSize(size: Int) { context.dataStore.edit { it[groupSize] = DeckRules.normalizeGroupSize(size) } }
    suspend fun setWelcomeDone() = context.dataStore.edit { it[welcomeDone] = true }
    suspend fun setGuideSeen() = context.dataStore.edit { it[guideSeen] = true }
}
