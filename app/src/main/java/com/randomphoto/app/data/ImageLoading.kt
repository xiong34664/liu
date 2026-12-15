package com.randomphoto.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 图片加载辅助：Coil 按屏幕尺寸采样解码（默认硬件位图 + 内存缓存）、预取，
 * 以及 Android 14+ Ultra HDR / 10-bit HEIC 的解码路径。
 */
object PhotoImageSupport {
    fun memoryCacheKey(photo: PhotoEntity, widthPx: Int, heightPx: Int): String =
        "photo-${photo.id}-${photo.dateModifiedMs}-${widthPx}x$heightPx"

    fun prefetch(context: Context, photos: List<PhotoEntity>, widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val loader = context.imageLoader
        for (photo in photos) {
            val request = ImageRequest.Builder(context)
                .data(photo.contentUri)
                .size(widthPx, heightPx)
                .memoryCacheKey(memoryCacheKey(photo, widthPx, heightPx))
                .build()
            loader.enqueue(request)
        }
    }
}

object PhotoHdrDecoder {
    // 最多缓存 2 张 HDR 解码结果（当前 + 预取），与预取上限一致
    private const val CACHE_LIMIT = 2
    // 单张 HDR 解码结果像素上限（约 4MP，控制 HDR 位图内存、避免 OOM）
    private const val MAX_DECODE_PIXELS = 4_000_000.0
    private val cache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {}

    private fun cacheKey(photo: PhotoEntity): String = "${photo.id}:${photo.dateModifiedMs}"

    fun cached(photo: PhotoEntity): Bitmap? = synchronized(cache) { cache[cacheKey(photo)] }

    private fun putCache(photo: PhotoEntity, bitmap: Bitmap) {
        synchronized(cache) {
            cache[cacheKey(photo)] = bitmap
            while (cache.size > CACHE_LIMIT) {
                val iterator = cache.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
        }
    }

    fun isHeic(photo: PhotoEntity): Boolean {
        val mime = photo.mime?.lowercase(Locale.US).orEmpty()
        return mime == "image/heic" || mime == "image/heif" ||
            photo.displayName.endsWith(".heic", true) || photo.displayName.endsWith(".heif", true)
    }

    fun isHdrCandidate(photo: PhotoEntity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return photo.isUltraHdr || isHeic(photo)
    }

    /**
     * Android 14+ ImageDecoder + Gainmap：
     * - Ultra HDR JPEG 保留 Gainmap（DesiredDynamicRange = HDR）
     * - 10-bit HEIC 尽力按 HDR 解码
     * - 失败返回 null，由调用方自动降级为 SDR 基础图（Coil）
     */
    suspend fun decode(
        context: Context,
        photo: PhotoEntity,
        targetWidthPx: Int,
        targetHeightPx: Int,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@withContext null
        cached(photo)?.let { return@withContext it }
        val hdr = decodeOnce(context, photo, targetWidthPx, targetHeightPx, desiredHdr = true)
        if (hdr != null) {
            putCache(photo, hdr)
            return@withContext hdr
        }
        // 尽力降级：软件 SDR 基础图
        val sdr = decodeOnce(context, photo, targetWidthPx, targetHeightPx, desiredHdr = false)
        if (sdr != null) putCache(photo, sdr)
        sdr
    }

    /** 后台预取 HDR 解码结果（1–2 张），命中缓存的后续展示无需再次解码。 */
    suspend fun prefetchDecode(
        context: Context,
        photo: PhotoEntity,
        targetWidthPx: Int,
        targetHeightPx: Int,
    ) {
        if (!isHdrCandidate(photo)) return
        if (cached(photo) != null) return
        decode(context, photo, targetWidthPx, targetHeightPx)
    }

    private fun decodeOnce(
        context: Context,
        photo: PhotoEntity,
        targetWidthPx: Int,
        targetHeightPx: Int,
        desiredHdr: Boolean,
    ): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, photo.contentUri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = if (desiredHdr) {
                    ImageDecoder.ALLOCATOR_HARDWARE
                } else {
                    ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW > 0 && srcH > 0 && targetWidthPx > 0 && targetHeightPx > 0) {
                    var scale = maxOf(
                        targetWidthPx.toFloat() / srcW,
                        targetHeightPx.toFloat() / srcH,
                    ).coerceAtMost(1f)
                    val pixels = srcW.toLong() * srcH.toLong() * scale * scale
                    if (pixels > MAX_DECODE_PIXELS) {
                        scale *= kotlin.math.sqrt(MAX_DECODE_PIXELS / pixels.toDouble()).toFloat()
                    }
                    val w = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val h = (srcH * scale).roundToInt().coerceAtLeast(1)
                    if (w != srcW || h != srcH) {
                        decoder.setTargetSize(w, h)
                    }
                }
                // 保留宽色域 / HDR：不设置 targetColorSpace 转 SDR，由系统解码器保留 Gainmap
                decoder.setOnPartialImageListener { false }
            }
            if (bitmap.width > 0 && bitmap.height > 0) bitmap else {
                bitmap.recycle()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Motion Photo（LIVE）：从 JPEG 末尾提取内嵌 MP4 到缓存目录，用于长按原地播放。
 * 提取或播放失败时静默降级，不崩溃。
 */
object MotionPhotoExtractor {
    suspend fun extractVideo(context: Context, photo: PhotoEntity): File? = withContext(Dispatchers.IO) {
        try {
            val out = File(context.cacheDir, "live_${photo.id}.mp4")
            if (out.exists() && out.length() > 1024L) return@withContext out
            val start = findLastFtypStart(context, photo) ?: return@withContext null
            val tmp = File(context.cacheDir, "live_${photo.id}.tmp")
            var copied = 0L
            context.contentResolver.openInputStream(photo.contentUri)?.use { input ->
                var skipped = 0L
                val buf = ByteArray(64 * 1024)
                while (skipped < start) {
                    val want = minOf(buf.size.toLong(), start - skipped).toInt()
                    val r = input.read(buf, 0, want)
                    if (r <= 0) return@use
                    skipped += r
                }
                tmp.outputStream().use { output ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                        copied += r
                    }
                }
            } ?: return@withContext null
            if (!tmp.exists() || copied < 1024L) {
                tmp.delete()
                return@withContext null
            }
            if (out.exists()) out.delete()
            if (tmp.renameTo(out)) {
                out
            } else {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
                out
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun findLastFtypStart(context: Context, photo: PhotoEntity): Long? {
        val pattern = "ftyp".toByteArray(Charsets.US_ASCII)
        val buffer = ByteArray(64 * 1024)
        var carry = ByteArray(0)
        var basePos = 0L
        var lastStart: Long? = null
        try {
            context.contentResolver.openInputStream(photo.contentUri)?.use { input ->
                while (true) {
                    val r = input.read(buffer)
                    if (r <= 0) break
                    val combined: ByteArray = if (carry.isEmpty()) {
                        buffer.copyOf(r)
                    } else {
                        carry + buffer.copyOf(r)
                    }
                    val combinedBase = basePos - carry.size
                    var index = 0
                    while (true) {
                        val found = indexOf(combined, pattern, index)
                        if (found < 0) break
                        if (found >= 4) {
                            val ftypPos = combinedBase + found
                            val size = readIntBE(combined, found - 4)
                            if (size >= 8L && size <= 2L * 1024 * 1024 * 1024) {
                                lastStart = ftypPos - 4
                            }
                        }
                        index = found + pattern.size
                    }
                    carry = combined.copyOfRange(maxOf(0, combined.size - 12), combined.size)
                    basePos += r
                }
            }
        } catch (_: Throwable) {
            return null
        }
        return lastStart
    }

    private fun indexOf(data: ByteArray, pattern: ByteArray, from: Int): Int {
        if (pattern.isEmpty()) return from
        val max = data.size - pattern.size
        var i = from
        outer@ while (i <= max) {
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) {
                    i++
                    continue@outer
                }
            }
            return i
        }
        return -1
    }

    private fun readIntBE(data: ByteArray, offset: Int): Long {
        return ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)
    }
}
