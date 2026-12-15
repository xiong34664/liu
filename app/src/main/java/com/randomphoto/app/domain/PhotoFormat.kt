package com.randomphoto.app.domain

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 文件名、路径、文件信息、拍摄参数等纯展示规则。
 */
object PhotoFormat {
    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
        val kb = bytes / 1024.0
        if (kb >= 1.0) return String.format(Locale.US, "%.0f KB", kb)
        return "$bytes B"
    }

    fun formatDimensions(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        return "$width × $height"
    }

    fun formatKind(
        mime: String?,
        displayName: String,
        isUltraHdr: Boolean,
        isMotionPhoto: Boolean,
    ): String {
        val base = baseKind(mime, displayName)
        if (isMotionPhoto) {
            return if (base == "JPEG" || base == "HEIF" || base == "HEIC") "Motion Photo · $base" else "Motion Photo"
        }
        if (isUltraHdr) {
            return if (base == "JPEG") "Ultra HDR JPEG" else "Ultra HDR $base"
        }
        return base
    }

    private fun baseKind(mime: String?, displayName: String): String {
        val m = mime?.lowercase(Locale.US).orEmpty()
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            m == "image/jpeg" || m == "image/jpg" || ext == "jpg" || ext == "jpeg" -> "JPEG"
            m == "image/png" || ext == "png" -> "PNG"
            m == "image/webp" || ext == "webp" -> "WEBP"
            m == "image/gif" || ext == "gif" -> "GIF"
            m == "image/heif" || ext == "heif" -> "HEIF"
            m == "image/heic" || ext == "heic" -> "HEIC"
            ext.isNotBlank() -> ext.uppercase(Locale.US)
            else -> "未知格式"
        }
    }

    fun formatFileInfo(
        width: Int,
        height: Int,
        sizeBytes: Long,
        mime: String?,
        displayName: String,
        isUltraHdr: Boolean,
        isMotionPhoto: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        formatDimensions(width, height).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.add(formatSize(sizeBytes))
        parts.add(formatKind(mime, displayName, isUltraHdr, isMotionPhoto))
        return parts.joinToString(" · ")
    }

    /** 缺失项省略；全部缺失返回 null（界面显示「未记录拍摄参数」）。 */
    fun formatCameraParams(
        focalLengthMm: Double?,
        aperture: Double?,
        exposureTimeSec: Double?,
        iso: Int?,
    ): String? {
        val parts = mutableListOf<String>()
        if (focalLengthMm != null && focalLengthMm > 0.0) {
            val rounded = (focalLengthMm * 10).roundToInt() / 10.0
            val text = if (abs(rounded - rounded.roundToInt()) < 0.05) {
                "${rounded.roundToInt()} mm"
            } else {
                String.format(Locale.US, "%.1f mm", rounded)
            }
            parts.add(text)
        }
        if (aperture != null && aperture > 0.0) {
            parts.add("f/" + trimDecimal(aperture))
        }
        if (exposureTimeSec != null && exposureTimeSec > 0.0) {
            parts.add(
                if (exposureTimeSec >= 1.0) {
                    trimDecimal(exposureTimeSec) + " s"
                } else {
                    "1/${(1.0 / exposureTimeSec).roundToInt()} s"
                }
            )
        }
        if (iso != null && iso > 0) {
            parts.add("ISO $iso")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun trimDecimal(value: Double): String {
        val one = String.format(Locale.US, "%.1f", value)
        return if (one.endsWith(".0")) one.dropLast(2) + ".0" else one
    }

    /** 解析 EXIF 的 "yyyy:MM:dd HH:mm:ss"（按本地时区）。 */
    fun parseExifDateTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return try {
            val format = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            format.timeZone = TimeZone.getDefault()
            format.isLenient = false
            format.parse(raw.trim())?.time
        } catch (_: Exception) {
            null
        }
    }

    /** 规范化相对目录，如 "DCIM/Camera/" -> "/DCIM/Camera/"。 */
    fun normalizeRelativePath(relativePath: String?): String {
        val trimmed = relativePath?.trim().orEmpty().trim('/')
        return if (trimmed.isEmpty()) "/" else "/$trimmed/"
    }

    fun fullPath(relativePath: String?, displayName: String, storageRoot: String = "/storage/emulated/0"): String {
        val dir = normalizeRelativePath(relativePath)
        return storageRoot.trimEnd('/') + dir + displayName
    }

    fun folderDisplayName(relativePath: String?, displayName: String): String {
        val dir = normalizeRelativePath(relativePath)
        return if (dir == "/") "" else dir.trim('/').substringAfterLast('/')
    }

    /** 主画面地址行：有城市用城市；有 GPS 但尚无城市库时归「未知地点」；无 GPS 返回 null（只显示时间）。 */
    fun addressLabel(city: String?, lat: Double?, lng: Double?): String? {
        city?.takeIf { it.isNotBlank() }?.let { return it }
        if (lat != null && lng != null) return "未知地点"
        return null
    }

    fun formatMimeOrName(mime: String?, displayName: String): String = mime ?: displayName
}
