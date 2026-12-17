package com.randomphoto.app.domain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class CleanupRulesTest {
    private fun photo(id: Long, path: String = "/DCIM/Camera/", folder: String = "Camera", name: String = "IMG_$id.jpg", size: Long = 1L shl 20, time: Long = id, bucket: String = folder) =
        CleanupPhoto(id, bucket, path, folder, name, size, time)
    @Test fun screenshotMatchesPathFolderAndNameCaseInsensitive() {
        assertTrue(CleanupRules.isScreenshot("/Pictures/Screenshots/", "Screenshots", "Screenshot_20240101.png"))
        assertTrue(CleanupRules.isScreenshot("/DCIM/ScreenShot/", "ScreenShot", "a.jpg"))
        assertTrue(CleanupRules.isScreenshot("/DCIM/Camera/", "Camera", "SCREEN_SHOT_1.png"))
        assertTrue(CleanupRules.isScreenshot("/Pictures/截屏/", "截屏", "x.png"))
        assertTrue(CleanupRules.isScreenshot("/DCIM/Camera/", "Camera", "截图_2024.jpg"))
        assertTrue(CleanupRules.isScreenshot("/DCIM/屏幕截图/", "屏幕截图", "a.png"))
        assertFalse(CleanupRules.isScreenshot("/DCIM/Camera/", "Camera", "IMG_0001.jpg"))
        assertFalse(CleanupRules.isScreenshot("/DCIM/Photos/", "Photos", "shot.jpg"))
    }
    @Test fun largeThresholdBoundary() {
        assertFalse(CleanupRules.isLarge(0L))
        assertFalse(CleanupRules.isLarge(CleanupRules.LARGE_THRESHOLD_BYTES - 1L))
        assertTrue(CleanupRules.isLarge(CleanupRules.LARGE_THRESHOLD_BYTES))
        assertTrue(CleanupRules.isLarge(CleanupRules.LARGE_THRESHOLD_BYTES + 1L))
        assertEquals(5L * 1024 * 1024, CleanupRules.LARGE_THRESHOLD_BYTES)
    }
    @Test fun categorizeSortsScreenshotsByTimeDescAndLargeBySizeDesc() {
        val photos = listOf(
            photo(1, "/Pictures/Screenshots/", "Screenshots", "a.png", 100, 500),
            photo(2, "/Pictures/Screenshots/", "Screenshots", "b.png", 100, 900),
            photo(3, size = 6L * 1024 * 1024, time = 10),
            photo(4, size = 9L * 1024 * 1024, time = 20),
            photo(5, size = 9L * 1024 * 1024, time = 30),
            photo(6, size = 5L * 1024 * 1024 - 1),
        )
        val categories = CleanupRules.categorize(photos, emptySet(), allScope = true, buckets = emptySet())
        assertEquals(listOf("截图", "大图"), categories.map { it.title })
        assertEquals(listOf(2L, 1L), categories[0].ids)
        assertEquals(listOf(5L, 4L, 3L), categories[1].ids)
        assertEquals(2, categories[0].count)
        assertEquals(3, categories[1].count)
    }
    @Test fun categorizeFiltersPendingAndOutOfScope() {
        val photos = listOf(
            photo(1, "/Pictures/Screenshots/", "Screenshots", "a.png", 100, 1, bucket = "screenshots"),
            photo(2, "/Pictures/Screenshots/", "Screenshots", "b.png", 100, 2, bucket = "screenshots"),
            photo(3, size = 8L * 1024 * 1024, time = 3, bucket = "camera"),
            photo(4, size = 8L * 1024 * 1024, time = 4, bucket = "downloads"),
        )
        val pending = setOf(2L)
        val scoped = CleanupRules.categorize(photos, pending, allScope = false, buckets = setOf("screenshots", "camera"))
        assertEquals(listOf(1L), scoped.first { it.kind == CleanupKind.SCREENSHOT }.ids)
        assertEquals(listOf(3L), scoped.first { it.kind == CleanupKind.LARGE }.ids)
        val all = CleanupRules.categorize(photos, pending, allScope = true, buckets = emptySet())
        assertEquals(listOf(4L, 3L), all.first { it.kind == CleanupKind.LARGE }.ids)
        val noScope = CleanupRules.categorize(photos, pending, allScope = false, buckets = setOf("downloads"))
        assertEquals(listOf(4L), noScope.first { it.kind == CleanupKind.LARGE }.ids)
        assertTrue(noScope.none { it.kind == CleanupKind.SCREENSHOT })
    }
    @Test fun categorizeReturnsEmptyListWhenNothingMatches() {
        val photos = listOf(photo(1, size = 1024, folder = "Camera", bucket = "camera"))
        assertTrue(CleanupRules.categorize(photos, emptySet(), allScope = true, buckets = emptySet()).isEmpty())
        assertTrue(CleanupRules.categorize(emptyList(), emptySet(), allScope = true, buckets = emptySet()).isEmpty())
        val screenshot = photo(2, "/Pictures/Screenshots/", "Screenshots", "a.png", 100, 2, bucket = "screenshots")
        val onlyShot = CleanupRules.categorize(listOf(screenshot), setOf(2L), allScope = true, buckets = emptySet())
        assertTrue(onlyShot.isEmpty())
    }
}
