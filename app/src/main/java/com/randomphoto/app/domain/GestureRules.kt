package com.randomphoto.app.domain

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange

/**
 * 每次手势循环先挂起等待按下事件；若照片正在飞出，则排空到所有手指抬起并忽略本次手势。
 * 不能先同步早退：Compose 的 awaitEachGesture 在块返回后若当前事件已全部抬起会立即再次进入，
 * 造成主线程空转（ANR）。
 */
internal suspend fun AwaitPointerEventScope.awaitUsableDown(isFlying: Boolean): PointerInputChange? {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (gestureDownAction(isFlying) == GestureDownAction.HANDLE) return down
    do {
        val event = awaitPointerEvent()
    } while (event.changes.any { it.pressed })
    return null
}

internal enum class GestureDownAction { HANDLE, DRAIN }

/** 已在 awaitFirstDown 之后调用：飞出中只排空不处理新手势。 */
internal fun gestureDownAction(isFlying: Boolean): GestureDownAction =
    if (isFlying) GestureDownAction.DRAIN else GestureDownAction.HANDLE
