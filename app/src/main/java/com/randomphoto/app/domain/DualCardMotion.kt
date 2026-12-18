package com.randomphoto.app.domain
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 7b 上下滑双卡跟手纯映射：当前张 1:1 位移，相邻卡以同一位移保持一屏间距跟随进入。
 * direction: 1 = 下一张（上滑方向，当前张下方）; -1 = 上一张（下滑方向，上方）; 0 = 不跟随。
 */
object DualCardMotion {
    const val ENTER_MS = 260
    const val REDUCED_MS = 120
    data class Follow( val active: Boolean, val direction: Int, val progress: Float,
        val adjacentTranslationY: Float, val adjacentAlpha: Float, val releaseMs: Int, )
    private val IDLE = Follow(false, 0, 0f, 0f, 0f, 0)
    fun directionFor(deltaY: Float): Int = if (deltaY < 0f) 1 else if (deltaY > 0f) -1 else 0
    /** 减少动态效果、放大态（zoom>1.01）、组首下滑/组尾上滑等无相邻张边界均不启用双卡。 */
    fun canFollow(direction: Int, hasNext: Boolean, hasPrev: Boolean, reduced: Boolean, zoomed: Boolean): Boolean =
        !reduced && !zoomed && when (direction) { 1 -> hasNext; -1 -> hasPrev; else -> false }
    /** 当前张拖动透明度，沿用既有 1.1 系数与 0.48 下限；纵向位移为 0 时不淡化。 */
    fun currentDragAlpha(translationY: Float, height: Float): Float =
        if (translationY == 0f || height <= 0f) 1f else (1f - abs(translationY) / height * 1.1f).coerceAtLeast(0.48f)
    fun adjacentTranslationY(translationY: Float, height: Float, direction: Int): Float =
        if (direction == 0 || height <= 0f) 0f else (translationY + direction * height).coerceIn(minOf(0f, direction * height), maxOf(0f, direction * height))
    fun progress(translationY: Float, height: Float, direction: Int): Float =
        if (direction == 0 || height <= 0f) 0f else (1f - abs(adjacentTranslationY(translationY, height, direction)) / height).coerceIn(0f, 1f)
    fun adjacentAlpha(translationY: Float, height: Float, direction: Int): Float = progress(translationY, height, direction)
    /** 松手只补完剩余位移：时长按剩余比例折算且不超过 260ms；减少动态效果退化为 120ms 纯淡入。 */
    fun releaseDurationMs(progress: Float, reduced: Boolean): Int =
        if (reduced) REDUCED_MS else (ENTER_MS * (1f - progress.coerceIn(0f, 1f))).roundToInt().coerceIn(0, ENTER_MS)
    fun follow(translationY: Float, height: Float, direction: Int, hasNext: Boolean, hasPrev: Boolean, reduced: Boolean, zoomed: Boolean): Follow {
        if (height <= 0f || !canFollow(direction, hasNext, hasPrev, reduced, zoomed)) return IDLE
        val p = progress(translationY, height, direction)
        return Follow(true, direction, p, adjacentTranslationY(translationY, height, direction), p, releaseDurationMs(p, reduced))
    }
}
