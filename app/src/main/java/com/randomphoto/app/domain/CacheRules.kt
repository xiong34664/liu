package com.randomphoto.app.domain

import java.io.File

/** 缓存清理规则：LIVE 提取缓存有界 LRU 与旧版本遗留缓存清理（纯文件逻辑，可在 JVM 单测）。 */
object CacheRules {
    const val MAX_LIVE_FILES = 2
    const val MAX_LIVE_BYTES = 20L * 1024L * 1024L
    const val LIVE_PREFIX = "live_"
    const val LIVE_SUFFIX = ".mp4"
    const val TMP_SUFFIX = ".tmp"
    const val IMAGE_CACHE_DIR = "image_cache"

    fun isLiveTmp(name: String): Boolean = name.startsWith(LIVE_PREFIX) && name.endsWith(TMP_SUFFIX)

    fun isLiveVideo(name: String): Boolean = name.startsWith(LIVE_PREFIX) && name.endsWith(LIVE_SUFFIX)

    /** 从 live_<photoId>.mp4 / live_<photoId>.tmp 解析 photoId；不合规范返回 null。 */
    fun livePhotoId(name: String): Long? {
        if (!name.startsWith(LIVE_PREFIX)) return null
        val rest = name.removePrefix(LIVE_PREFIX)
        val id = when {
            rest.endsWith(LIVE_SUFFIX) -> rest.removeSuffix(LIVE_SUFFIX)
            rest.endsWith(TMP_SUFFIX) -> rest.removeSuffix(TMP_SUFFIX)
            else -> return null
        }
        return id.toLongOrNull()
    }

    /**
     * 清理遗留 tmp 并按 LRU 淘汰超限 live_*.mp4。
     * 上限：文件数 ≤ [MAX_LIVE_FILES] 且总大小 ≤ [MAX_LIVE_BYTES]（先到者限制）。
     * 正在播放/提取中的文件不删除但仍计入上限；按 lastModified 从旧到新淘汰。
     */
    fun trimLiveCache(cacheDir: File, playingIds: Set<Long> = emptySet(), extractingIds: Set<Long> = emptySet()): Int {
        if (!cacheDir.isDirectory) return 0
        val files = cacheDir.listFiles() ?: return 0
        var deleted = 0
        for (file in files) {
            if (!file.isFile || !isLiveTmp(file.name)) continue
            val id = livePhotoId(file.name)
            if (id != null && id in extractingIds) continue
            if (safeDelete(file)) deleted++
        }
        data class Entry(val file: File, val size: Long, val modified: Long, val protected: Boolean)
        val videos = files.filter { it.isFile && isLiveVideo(it.name) }.map { file ->
            val id = livePhotoId(file.name)
            Entry(file, safeLength(file), safeLastModified(file), id != null && (id in playingIds || id in extractingIds))
        }.sortedWith(compareBy<Entry> { it.modified }.thenBy { it.file.name })
        var count = videos.size
        var bytes = videos.sumOf { it.size }
        for (entry in videos) {
            if (count <= MAX_LIVE_FILES && bytes <= MAX_LIVE_BYTES) break
            if (entry.protected) continue
            if (safeDelete(entry.file)) {
                count--
                bytes -= entry.size
                deleted++
            }
        }
        return deleted
    }

    /**
     * 旧版本升级后的遗留清理：仅删除 cacheDir/image_cache 目录与 cacheDir 下的 live_* 文件（非活跃 id）。
     * 不触碰其它缓存目录/文件；幂等。
     */
    fun cleanupLegacyCache(cacheDir: File, activeIds: Set<Long> = emptySet()): Int {
        if (!cacheDir.isDirectory) return 0
        var deleted = 0
        val imageCache = File(cacheDir, IMAGE_CACHE_DIR)
        if (imageCache.exists() && safeDeleteTree(imageCache)) deleted++
        val files = cacheDir.listFiles() ?: return deleted
        for (file in files) {
            if (!file.isFile || !file.name.startsWith(LIVE_PREFIX)) continue
            val id = livePhotoId(file.name)
            if (id != null && id in activeIds) continue
            if (safeDelete(file)) deleted++
        }
        return deleted
    }

    private fun safeDelete(file: File): Boolean = try {
        file.delete()
    } catch (_: Throwable) {
        false
    }

    private fun safeDeleteTree(file: File): Boolean = try {
        if (file.isDirectory) {
            file.listFiles()?.forEach { child -> safeDeleteTree(child) }
        }
        file.delete()
    } catch (_: Throwable) {
        false
    }

    private fun safeLength(file: File): Long = try {
        file.length()
    } catch (_: Throwable) {
        0L
    }

    private fun safeLastModified(file: File): Long = try {
        file.lastModified()
    } catch (_: Throwable) {
        0L
    }
}
