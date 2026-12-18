package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class CacheRulesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun video(dir: File, id: Long, size: Long = 1024L, modified: Long = 1_700_000_000_000L + id * 10_000L): File {
        val file = File(dir, "live_$id.mp4")
        RandomAccessFile(file, "rw").use { it.setLength(size) }
        assertTrue(file.setLastModified(modified))
        return file
    }

    private fun tmp(dir: File, id: Long): File = File(dir, "live_$id.tmp").apply { writeText("partial") }

    @Test fun evictsOldestByLastModifiedWhenOverFileLimit() {
        val dir = temp.newFolder("cache")
        val old = video(dir, 1, modified = 1_700_000_010_000L)
        val mid = video(dir, 2, modified = 1_700_000_020_000L)
        val newest = video(dir, 3, modified = 1_700_000_030_000L)
        val deleted = CacheRules.trimLiveCache(dir)
        assertEquals(1, deleted)
        assertTrue(mid.exists())
        assertTrue(newest.exists())
        assertFalse(old.exists())
    }

    @Test fun playingFileIsCountedButNeverDeleted() {
        val dir = temp.newFolder("cache")
        val playingOldest = video(dir, 1, modified = 1_700_000_010_000L)
        val middle = video(dir, 2, modified = 1_700_000_020_000L)
        val newest = video(dir, 3, modified = 1_700_000_030_000L)
        val deleted = CacheRules.trimLiveCache(dir, playingIds = setOf(1L))
        assertEquals(1, deleted)
        assertTrue(playingOldest.exists())
        assertFalse(middle.exists())
        assertTrue(newest.exists())
        // 播放中的超大文件不算超限时删除；播放结束不再受保护后按上限清理
        val huge = video(dir, 4, size = 21L * 1024 * 1024, modified = 1_700_000_040_000L)
        val hugeDir = temp.newFolder("huge")
        val hugePlaying = video(hugeDir, 4, size = 21L * 1024 * 1024)
        assertEquals(0, CacheRules.trimLiveCache(hugeDir, playingIds = setOf(4L)))
        assertTrue(hugePlaying.exists())
        assertEquals(1, CacheRules.trimLiveCache(hugeDir))
        assertFalse(hugePlaying.exists())
        assertTrue(huge.exists())
    }

    @Test fun playingFileProtectedEvenWhenOnlyOverSize() {
        val dir = temp.newFolder("cache")
        val playing = video(dir, 1, size = 11L * 1024 * 1024)
        val other = video(dir, 2, size = 11L * 1024 * 1024, modified = 1_700_000_100_000L)
        val deleted = CacheRules.trimLiveCache(dir, playingIds = setOf(1L))
        assertEquals(1, deleted)
        assertTrue(playing.exists())
        assertFalse(other.exists())
    }

    @Test fun evictsOldestWhenOverByteLimit() {
        val dir = temp.newFolder("cache")
        val old = video(dir, 1, size = 11L * 1024 * 1024, modified = 1_700_000_010_000L)
        val newest = video(dir, 2, size = 11L * 1024 * 1024, modified = 1_700_000_020_000L)
        assertEquals(1, CacheRules.trimLiveCache(dir))
        assertFalse(old.exists())
        assertTrue(newest.exists())
    }

    @Test fun keepsTwoFilesAtExactByteLimit() {
        val dir = temp.newFolder("cache")
        val a = video(dir, 1, size = 10L * 1024 * 1024)
        val b = video(dir, 2, size = 10L * 1024 * 1024, modified = 1_700_000_050_000L)
        assertEquals(0, CacheRules.trimLiveCache(dir))
        assertTrue(a.exists())
        assertTrue(b.exists())
    }

    @Test fun extractingFileAndTmpAreProtected() {
        val dir = temp.newFolder("cache")
        val extracting = video(dir, 1, modified = 1_700_000_010_000L)
        val older = video(dir, 2, modified = 1_700_000_020_000L)
        val newest = video(dir, 3, modified = 1_700_000_030_000L)
        val extractingTmp = tmp(dir, 1)
        val staleTmp = tmp(dir, 9)
        val deleted = CacheRules.trimLiveCache(dir, extractingIds = setOf(1L))
        assertEquals(2, deleted)
        assertTrue(extracting.exists())
        assertTrue(extractingTmp.exists())
        assertFalse(staleTmp.exists())
        assertFalse(older.exists())
        assertTrue(newest.exists())
    }

    @Test fun removesAllStaleTmpAndIgnoresOtherFiles() {
        val dir = temp.newFolder("cache")
        val other = File(dir, "other.tmp").apply { writeText("keep") }
        val note = File(dir, "notes.txt").apply { writeText("keep") }
        val liveDir = File(dir, "live_5.mp4").apply { mkdirs() }
        tmp(dir, 1)
        tmp(dir, 2)
        val deleted = CacheRules.trimLiveCache(dir)
        assertEquals(2, deleted)
        assertTrue(other.exists())
        assertTrue(note.exists())
        assertTrue(liveDir.isDirectory)
        assertFalse(File(dir, "live_1.tmp").exists())
        assertFalse(File(dir, "live_2.tmp").exists())
    }

    @Test fun emptyOrNonDirectoryCacheIsSafe() {
        assertEquals(0, CacheRules.trimLiveCache(temp.newFolder("empty")))
        val notDir = temp.newFile("cache_file")
        assertEquals(0, CacheRules.trimLiveCache(notDir))
        assertEquals(0, CacheRules.cleanupLegacyCache(temp.newFolder("missing")))
    }

    @Test fun legacyCleanupOnlyTouchesLiveFilesAndImageCache() {
        val cache = temp.newFolder("cache")
        val imageCache = File(cache, "image_cache").apply { mkdirs() }
        val nested = File(imageCache, "a/b").apply { mkdirs() }
        File(nested, "disk.jpg").writeText("cached")
        val live1 = video(cache, 1)
        val live2 = tmp(cache, 2)
        val legacyLiveTmp = File(cache, "live_legacy.dat").apply { writeText("old") }
        val otherCache = File(cache, "other_cache").apply { mkdirs() }
        val otherFile = File(otherCache, "keep.bin").apply { writeText("keep") }
        val dbDir = File(cache.parentFile, "databases").apply { mkdirs() }
        val db = File(dbDir, "app.db").apply { writeText("db") }

        val deleted = CacheRules.cleanupLegacyCache(cache)
        assertEquals(4, deleted)
        assertFalse(imageCache.exists())
        assertFalse(live1.exists())
        assertFalse(live2.exists())
        assertFalse(legacyLiveTmp.exists())
        assertTrue(otherCache.isDirectory)
        assertTrue(otherFile.exists())
        assertTrue(db.exists())
        // 幂等：再次清理不再删除任何东西
        assertEquals(0, CacheRules.cleanupLegacyCache(cache))
        assertTrue(otherFile.exists())
        assertTrue(db.exists())
    }

    @Test fun legacyCleanupKeepsActiveLiveFile() {
        val cache = temp.newFolder("cache")
        val active = video(cache, 1)
        val stale = video(cache, 2)
        val deleted = CacheRules.cleanupLegacyCache(cache, activeIds = setOf(1L))
        assertEquals(1, deleted)
        assertTrue(active.exists())
        assertFalse(stale.exists())
    }

    @Test fun nameHelpersParseIds() {
        assertEquals(42L, CacheRules.livePhotoId("live_42.mp4"))
        assertEquals(7L, CacheRules.livePhotoId("live_7.tmp"))
        assertEquals(null, CacheRules.livePhotoId("live_abc.mp4"))
        assertEquals(null, CacheRules.livePhotoId("other_1.mp4"))
        assertTrue(CacheRules.isLiveVideo("live_1.mp4"))
        assertTrue(CacheRules.isLiveTmp("live_1.tmp"))
        assertFalse(CacheRules.isLiveVideo("live_1.tmp"))
        assertFalse(CacheRules.isLiveTmp("live_1.mp4"))
    }
}
