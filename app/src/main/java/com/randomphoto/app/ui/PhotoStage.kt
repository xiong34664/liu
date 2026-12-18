package com.randomphoto.app.ui
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import kotlin.math.*
private data class PinchInfo(val startDistance: Float, val startZoom: Float, val startPan: Offset, val startMid: Offset)
internal data class EnterHandoff(val dir: Int, val startY: Float, val startAlpha: Float, val durationMs: Int)
internal class EnterHandoffHolder { var value: EnterHandoff? = null }
internal data class TapRecord(val position: Offset, val timeMs: Long)
private class GestureTracker {
    private var job: Job? = null
    var held = false
    fun begin(scope: CoroutineScope, delayMs: Long, onHold: () -> Unit) {
        cancel(); held = false; job = scope.launch { delay(delayMs); held = true; onHold() }
    }
    fun cancel() { job?.cancel(); job = null }
    fun release(): Boolean { cancel(); val was = held; held = false; return was }
}
@Stable internal class PhotoStageState(photo: PhotoEntity) {
    var chromeVisible by mutableStateOf(true)
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var panOver by mutableStateOf(Offset.Zero)
    var dragOffset by mutableStateOf(Offset.Zero)
    var rotation by mutableFloatStateOf(0f)
    var deleteIntentProgress by mutableFloatStateOf(0f)
    var enterY by mutableFloatStateOf(0f); var enterAlpha by mutableFloatStateOf(1f)
    var enterScale by mutableFloatStateOf(1f); var alphaScale by mutableFloatStateOf(1f)
    var enterMs: Int = -1
    var dualDir by mutableIntStateOf(0)
    var enterJob: Job? = null; var zoomJob: Job? = null; var settleJob: Job? = null
    var livePlaying by mutableStateOf(false)
    var showInfoSheet by mutableStateOf(false)
    var isFlying by mutableStateOf(false)
    var viewport by mutableStateOf(IntSize.Zero)
    var imageSize by mutableStateOf(if (photo.width > 0 && photo.height > 0) IntSize(photo.width, photo.height) else IntSize.Zero)
    var lastTap by mutableStateOf<TapRecord?>(null)
    var singleTapJob by mutableStateOf<Job?>(null)
    fun resetVisuals() { panOver = Offset.Zero; dragOffset = Offset.Zero; rotation = 0f; deleteIntentProgress = 0f; enterY = 0f; enterAlpha = 1f; enterScale = 1f; alphaScale = 1f; dualDir = 0 }
}
@Composable internal fun rememberPhotoStageState(
    photo: PhotoEntity, nav: PhotoNav, reduced: Boolean, screenHeightPx: Int, handoff: EnterHandoffHolder,
): PhotoStageState = remember(photo.id) {
    val h = handoff.value?.takeIf { !reduced && ((it.dir == 1 && nav == PhotoNav.NEXT) || (it.dir == -1 && nav == PhotoNav.PREV)) }
    handoff.value = null
    PhotoStageState(photo).apply {
        when (nav) {
            PhotoNav.NEXT, PhotoNav.PREV -> if (h != null) {
                enterY = h.startY; enterAlpha = h.startAlpha; enterMs = h.durationMs
            } else {
                enterY = if (reduced) 0f else (if (nav == PhotoNav.NEXT) 1f else -1f) * 0.14f * screenHeightPx; enterAlpha = if (reduced) 0f else 0.72f
            }
            PhotoNav.GROUP -> { enterY = if (reduced) 0f else 0.06f * screenHeightPx; enterAlpha = 0f }
            PhotoNav.RESTORE -> { enterAlpha = if (reduced) 0f else 0.5f; enterScale = if (reduced) 1f else 0.97f }
            PhotoNav.NONE -> Unit
        }
    }
}
internal data class FitBox(val width: Float, val height: Float)
internal fun fitSize(viewW: Float, viewH: Float, intrinsic: IntSize): FitBox {
    if (intrinsic.width <= 0 || intrinsic.height <= 0 || viewW <= 0f || viewH <= 0f) return FitBox(viewW, viewH)
    val scale = min(viewW / intrinsic.width, viewH / intrinsic.height)
    return FitBox(intrinsic.width * scale, intrinsic.height * scale)
}
/** 平移边界按适配后的图片矩形计算；图片缩放后仍小于视口的方向保持居中。 */
internal fun maxPan(imageSize: IntSize, viewW: Float, viewH: Float, zoom: Float): Offset {
    val fit = fitSize(viewW, viewH, imageSize)
    return Offset(max(0f, (fit.width * zoom - viewW) / 2f), max(0f, (fit.height * zoom - viewH) / 2f))
}
/**
 * 共用照片舞台：双卡上下跟手/入场动效、双击 2×、双指捏合 1×–4×、放大平移与回弹。
 * 横向滑飞出仅当提供 onMarkPending；LIVE 长按仅当 enableLive；单击显隐控件仅当 singleTapTogglesChrome。
 */
@Composable internal fun PhotoStage(
    photo: PhotoEntity, nav: PhotoNav, prevPhoto: PhotoEntity?, nextPhoto: PhotoEntity?, ui: PhotoStageState,
    reduced: Boolean, screenWidthPx: Int, screenHeightPx: Int, photoDescription: String, handoff: EnterHandoffHolder,
    onPrev: () -> Unit, onNext: () -> Unit, onMarkPending: (() -> Unit)? = null,
    enableLive: Boolean = false, singleTapTogglesChrome: Boolean = true, modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // pointerInput 协程按 photo.id 常驻，需读最新值才能在系统切换「减少动态效果」后即时生效。
    val reducedNow = rememberUpdatedState(reduced)
    val prevNow = rememberUpdatedState(prevPhoto); val nextNow = rememberUpdatedState(nextPhoto)
    val onPrevNow = rememberUpdatedState(onPrev); val onNextNow = rememberUpdatedState(onNext)
    val onMarkNow = rememberUpdatedState(onMarkPending)
    val view = LocalView.current
    var liveVisible by remember(photo.id) { mutableStateOf(false) }; var liveReady by remember(photo.id) { mutableStateOf(false) }
    val tracker = remember(photo.id) { GestureTracker() }
    LaunchedEffect(photo.id) {
        if (nav == PhotoNav.NONE) return@LaunchedEffect
        val dur = when (nav) {
            PhotoNav.NEXT, PhotoNav.PREV -> when { ui.enterMs >= 0 -> ui.enterMs; reduced -> Motion.FAST; else -> Motion.ENTER }
            PhotoNav.GROUP -> if (reduced) Motion.FAST else Motion.NEXT_GROUP_IN
            else -> if (reduced) Motion.FAST else Motion.RESTORE
        }
        if (dur <= 0) { ui.enterY = 0f; ui.enterAlpha = 1f; ui.enterScale = 1f; return@LaunchedEffect }
        val sy = ui.enterY; val sa = ui.enterAlpha; val ss = ui.enterScale
        ui.enterJob = launch { animate(0f, 1f, animationSpec = tween(dur, easing = Motion.EaseOut)) { t, _ -> ui.enterY = sy * (1f - t); ui.enterAlpha = sa + (1f - sa) * t; ui.enterScale = ss + (1f - ss) * t }; ui.enterY = 0f; ui.enterAlpha = 1f; ui.enterScale = 1f }
    }
    fun endLive() {
        if (!ui.livePlaying) return
        ui.livePlaying = false; if (!liveReady) { liveVisible = false; return }
        scope.launch { delay((if (reduced) 80 else Motion.LIVE_OUT).toLong()); liveVisible = false; liveReady = false }
    }
    fun toggleZoom(tap: Offset, width: Float, height: Float) {
        ui.zoomJob?.cancel(); ui.settleJob?.cancel(); ui.settleJob = null; ui.panOver = Offset.Zero; val startZoom = ui.zoom; val startPan = ui.pan
        val toZoom: Float; val toPan: Offset
        if (startZoom <= 1.01f) {
            if (singleTapTogglesChrome) ui.chromeVisible = false
            val bound = maxPan(ui.imageSize, width, height, 2f); toZoom = 2f
            toPan = Offset((width / 2f - tap.x).coerceIn(-bound.x, bound.x), (height / 2f - tap.y).coerceIn(-bound.y, bound.y))
        } else { toZoom = 1f; toPan = Offset.Zero }
        if (reduced) { ui.zoom = toZoom; ui.pan = toPan; return }
        ui.zoomJob = scope.launch {
            animate(0f, 1f, animationSpec = tween(Motion.ZOOM, easing = Motion.EaseOut)) { t, _ -> ui.zoom = startZoom + (toZoom - startZoom) * t; ui.pan = startPan + (toPan - startPan) * t }
            ui.zoom = toZoom; ui.pan = toPan
        }
    }
    fun handleTap(pos: Offset, width: Float, height: Float) {
        val now = System.currentTimeMillis()
        val last = ui.lastTap
        val slop = with(density) { 28.dp.toPx() }
        if (last != null && now - last.timeMs <= 300L && (last.position - pos).getDistance() <= slop) {
            ui.lastTap = null; ui.singleTapJob?.cancel(); ui.singleTapJob = null; toggleZoom(pos, width, height)
        } else {
            val record = TapRecord(pos, now)
            ui.lastTap = record; ui.singleTapJob?.cancel()
            ui.singleTapJob = scope.launch {
                delay(300L)
                if (ui.lastTap === record) { ui.lastTap = null; if (singleTapTogglesChrome) ui.chromeVisible = !ui.chromeVisible }
            }
        }
    }
    /** 放大后松手：有越界则 200ms EaseOut 回位到边界内；否则按末速度轻 fling 并硬钳制落点。减少动态效果下即时钳制。 */
    fun finishZoomPan(vx: Float, vy: Float, width: Float, height: Float) {
        val bound = maxPan(ui.imageSize, width, height, ui.zoom)
        ui.settleJob?.cancel(); ui.settleJob = null
        val over = ui.panOver
        if (reducedNow.value) { ui.panOver = Offset.Zero; ui.pan = Offset(ZoomPanRules.clampPan(ui.pan.x, bound.x), ZoomPanRules.clampPan(ui.pan.y, bound.y)); return }
        if (over != Offset.Zero) {
            ui.settleJob = scope.launch {
                animate(0f, 1f, animationSpec = tween(Motion.REBOUND, easing = Motion.EaseOut)) { t, _ -> ui.panOver = over * (1f - t) }
                ui.panOver = Offset.Zero
            }
            return
        }
        val target = Offset(ZoomPanRules.flingTarget(ui.pan.x, vx, bound.x, Motion.FLING), ZoomPanRules.flingTarget(ui.pan.y, vy, bound.y, Motion.FLING))
        if ((target - ui.pan).getDistance() < 0.5f) { ui.pan = target; return }
        val start = ui.pan
        ui.settleJob = scope.launch {
            animate(0f, 1f, animationSpec = tween(Motion.FLING, easing = Motion.EaseOut)) { t, _ -> ui.pan = start + (target - start) * t }
            ui.pan = target
        }
    }
    val edgePx = with(density) { 24.dp.toPx() }
    val axisLockPx = with(density) { 8.dp.toPx() }
    val rubberLimit = with(density) { 24.dp.toPx() }
    val rubberDamp = with(density) { 64.dp.toPx() }
    Box(modifier.fillMaxSize().background(AppColors.Background).onSizeChanged { ui.viewport = it }) {
        Box( modifier = Modifier.fillMaxSize()
                .semantics {
                    contentDescription = photoDescription
                    customActions = buildList {
                        val idle = { !ui.isFlying && !ui.livePlaying && !ui.showInfoSheet && ui.zoom <= 1.01f }
                        val mark = onMarkPending
                        if (mark != null) add(CustomAccessibilityAction("标记待删除") { if (idle()) { mark(); true } else false })
                        if (prevPhoto != null) add(CustomAccessibilityAction("上一张") { if (idle()) { onPrev(); true } else false })
                        if (nextPhoto != null) add(CustomAccessibilityAction("下一张") { if (idle()) { onNext(); true } else false })
                        if (enableLive && photo.isMotionPhoto) add(CustomAccessibilityAction("播放 LIVE") {
                            if (ui.isFlying || ui.showInfoSheet || ui.zoom > 1.01f) false
                            else if (ui.livePlaying) { endLive(); true }
                            else { ui.livePlaying = true; liveVisible = true; liveReady = false; true }
                        })
                    }
                }
                .pointerInput(photo.id) {
                    awaitEachGesture {
                        // 必须先挂起等待按下事件，不能在手势块开头同步早退：
                        // awaitEachGesture 在块返回后若当前事件已全部抬起会立即再次进入，导致主线程空转 ANR。
                        val first = awaitUsableDown(ui.isFlying) ?: return@awaitEachGesture
                        val width = size.width.toFloat(); val height = size.height.toFloat()
                        if (width <= 0f || height <= 0f) return@awaitEachGesture
                        if (first.position.x < edgePx || first.position.x > width - edgePx) {
                            // 左右边缘 24dp 留给系统返回手势，不进入浏览手势也不消费事件
                            do { val ev = awaitPointerEvent() } while (ev.changes.any { it.pressed })
                            return@awaitEachGesture
                        }
                        val startPos = first.position; val downTime = first.uptimeMillis
                        val zoomedAtDown = ui.zoom > 1.01f; var panAtDown = ui.pan
                        val velocityTracker = if (zoomedAtDown) VelocityTracker().apply { addPosition(downTime, startPos) } else null
                        val points = mutableMapOf<PointerId, Offset>(first.id to first.position)
                        val activeId = first.id
                        var axis = 0; var moved = false
                        var dragBase = Offset.Zero; var baseRot = 0f
                        var pinchInfo: PinchInfo? = null; var pinchActive = false; var ignoreUntilUp = false
                        tracker.release()
                        if (!zoomedAtDown && enableLive && photo.isMotionPhoto) tracker.begin(scope, 460L) { if (ui.zoom <= 1.01f) { ui.livePlaying = true; liveVisible = true; liveReady = false } }
                        try { while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) { if (change.pressed) points[change.id] = change.position else points.remove(change.id) }
                            val pressedCount = points.size
                            if (pinchActive) {
                                if (pressedCount >= 2) {
                                    val pts = points.values.toList(); val a = pts[pts.size - 2]; val b = pts[pts.size - 1]
                                    pinchInfo?.let { p -> val dist = max(1f, (a - b).getDistance()); val mid = (a + b) / 2f
                                        val newZoom = (p.startZoom * dist / p.startDistance).coerceIn(1f, 4f)
                                        val center = Offset(width / 2f, height / 2f)
                                        val originX = (p.startMid.x - center.x - p.startPan.x) / p.startZoom
                                        val originY = (p.startMid.y - center.y - p.startPan.y) / p.startZoom
                                        val bound = maxPan(ui.imageSize, width, height, newZoom)
                                        ui.zoom = newZoom
                                        ui.pan = Offset( (mid.x - center.x - newZoom * originX).coerceIn(-bound.x, bound.x), (mid.y - center.y - newZoom * originY).coerceIn(-bound.y, bound.y), )
                                    }
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                } else {
                                    pinchActive = false; pinchInfo = null
                                    if (ui.zoom <= 1.02f) {
                                        if (singleTapTogglesChrome) ui.chromeVisible = true; val sz = ui.zoom; val sp = ui.pan
                                        if (reduced) { ui.zoom = 1f; ui.pan = Offset.Zero } else ui.zoomJob = scope.launch { animate(0f, 1f, animationSpec = tween(Motion.REBOUND, easing = Motion.EaseOut)) { t, _ -> ui.zoom = sz + (1f - sz) * t; ui.pan = sp * (1f - t) }; ui.zoom = 1f; ui.pan = Offset.Zero }
                                    }
                                    if (pressedCount == 0) break
                                    ignoreUntilUp = true
                                }
                                if (pressedCount == 0) break
                                continue
                            }
                            if (ignoreUntilUp) { if (pressedCount == 0) break; continue }
                            if (pressedCount >= 2) {
                                tracker.cancel(); tracker.held = false; endLive(); ui.singleTapJob?.cancel(); ui.lastTap = null
                                ui.settleJob?.cancel(); ui.enterJob?.cancel(); ui.zoomJob?.cancel(); ui.resetVisuals()
                                val pts = points.values.toList(); val a = pts[pts.size - 2]; val b = pts[pts.size - 1]
                                pinchInfo = PinchInfo(max(1f, (a - b).getDistance()), ui.zoom, ui.pan, (a + b) / 2f); pinchActive = true
                                if (singleTapTogglesChrome) ui.chromeVisible = false
                                event.changes.forEach { if (it.pressed) it.consume() }; continue
                            }
                            val activeChange = event.changes.firstOrNull { it.id == activeId }
                            if (zoomedAtDown && activeChange != null) velocityTracker?.addPosition(activeChange.uptimeMillis, activeChange.position)
                            if (activeChange == null || !activeChange.pressed) {
                                ui.deleteIntentProgress = 0f
                                val finalPos = activeChange?.position ?: startPos; val upTime = activeChange?.uptimeMillis ?: downTime
                                val wasHeld = tracker.release()
                                if (wasHeld || ui.livePlaying) endLive()
                                if (!wasHeld) {
                                    val delta = finalPos - startPos
                                    if (zoomedAtDown) {
                                        if (!moved && delta.getDistance() < axisLockPx) handleTap(finalPos, width, height)
                                        else { val v = velocityTracker?.calculateVelocity(); finishZoomPan(v?.x ?: 0f, v?.y ?: 0f, width, height) }
                                    } else if (axis == 0 && delta.getDistance() < axisLockPx) {
                                        handleTap(finalPos, width, height)
                                    } else {
                                        val finalAxis = if (axis == 0) (if (abs(delta.x) > abs(delta.y)) 1 else 2) else axis; val elapsed = (upTime - downTime).coerceAtLeast(1L)
                                        val vx = abs(delta.x) / elapsed; val vy = abs(delta.y) / elapsed; val rubber = finalAxis == 2 && delta.y > 0f && prevNow.value == null
                                        if (finalAxis == 1 && onMarkNow.value != null && (abs(ui.dragOffset.x) > width * 0.22f || vx > 0.55f)) {
                                            val dir = if (ui.dragOffset.x < 0f) -1f else 1f
                                            val startOffset = ui.dragOffset; val startRot = ui.rotation; val startAlpha = ui.alphaScale * ui.enterAlpha
                                            ui.isFlying = true; view.confirmTick(); ui.settleJob?.cancel(); ui.settleJob = scope.launch {
                                                try {
                                                    if (reduced) { ui.rotation = 0f; animate(0f, 1f, animationSpec = tween(100, easing = Motion.EaseInOut)) { t, _ -> ui.alphaScale = startAlpha * (1f - t) } } else {
                                                        val targetX = dir * width * 1.15f; val targetRot = dir * 8f
                                                        animate(0f, 1f, animationSpec = tween(Motion.FLY, easing = LinearEasing)) { t, _ ->
                                                            val e = Motion.EaseFly.transform(t); ui.dragOffset = Offset(startOffset.x + (targetX - startOffset.x) * e, startOffset.y * (1f - e))
                                                            ui.rotation = startRot + (targetRot - startRot) * e; ui.alphaScale = startAlpha + (0.15f - startAlpha) * Motion.EaseIn.transform(t)
                                                        }
                                                    }
                                                    onMarkNow.value?.invoke()
                                                } finally {
                                                    // ViewModel 未接受或动画被取消时恢复交互，避免画面停在飞出位置锁死
                                                    ui.isFlying = false; ui.resetVisuals()
                                                }
                                            }
                                        } else if (finalAxis == 2 && !rubber && (abs(ui.dragOffset.y) > height * 0.15f || vy > 0.55f)) {
                                            val dir = DualCardMotion.directionFor(delta.y)
                                            val nextPhotoNow = nextNow.value?.takeIf { it.id != photo.id }
                                            val prevPhotoNow = prevNow.value?.takeIf { it.id != photo.id }
                                            val follow = DualCardMotion.follow(ui.dragOffset.y, height, dir, nextPhotoNow != null, prevPhotoNow != null, reducedNow.value, ui.zoom > 1.01f)
                                            if (follow.active) {
                                                // 相邻卡从当前位移/透明度接管，新张只补完剩余位移；旧张保持当前视觉直到切换，避免回跳。
                                                handoff.value = EnterHandoff(follow.direction, follow.adjacentTranslationY, follow.adjacentAlpha, follow.releaseMs)
                                                if (delta.y < 0f) onNextNow.value() else onPrevNow.value()
                                            } else {
                                                ui.resetVisuals(); if (delta.y < 0f) onNextNow.value() else onPrevNow.value()
                                            }
                                        } else if (reduced) ui.resetVisuals() else {
                                            val startOffset = ui.dragOffset; val startRot = ui.rotation; val startAlpha = ui.alphaScale
                                            ui.settleJob?.cancel()
                                            ui.settleJob = scope.launch {
                                                animate(0f, 1f, animationSpec = tween(if (rubber) Motion.REBOUND else Motion.SNAP, easing = Motion.EaseOut)) { t, _ -> ui.dragOffset = startOffset * (1f - t); ui.rotation = startRot * (1f - t); ui.alphaScale = startAlpha + (1f - startAlpha) * t }
                                                ui.dragOffset = Offset.Zero; ui.rotation = 0f; ui.alphaScale = 1f; ui.dualDir = 0
                                            }
                                        }
                                    }
                                }
                                break
                            }
                            val delta = activeChange.position - startPos
                            if (!moved && delta.getDistance() > axisLockPx) { moved = true; tracker.cancel(); if (zoomedAtDown) { ui.zoomJob?.cancel(); ui.settleJob?.cancel(); ui.settleJob = null; ui.panOver = Offset.Zero; panAtDown = ui.pan } }
                            if (tracker.held) { activeChange.consume(); continue }
                            if (zoomedAtDown) {
                                if (!moved) continue
                                val bound = maxPan(ui.imageSize, width, height, ui.zoom)
                                val rawX = panAtDown.x + delta.x; val rawY = panAtDown.y + delta.y
                                val px = ZoomPanRules.clampPan(rawX, bound.x); val py = ZoomPanRules.clampPan(rawY, bound.y)
                                ui.pan = Offset(px, py)
                                ui.panOver = Offset(ZoomPanRules.rubberBand(rawX - px, rubberLimit, rubberDamp), ZoomPanRules.rubberBand(rawY - py, rubberLimit, rubberDamp))
                                activeChange.consume(); continue
                            }
                            if (!moved) continue
                            if (axis == 0) {
                                axis = if (abs(delta.x) > abs(delta.y)) 1 else 2; ui.settleJob?.cancel(); ui.enterJob?.cancel(); ui.zoomJob?.cancel(); ui.settleJob = null; ui.enterJob = null
                                if (ui.enterY != 0f || ui.enterAlpha != 1f) {
                                    val newY = ui.dragOffset.y + ui.enterY; val f = (1f - abs(newY) / height * 1.1f).coerceAtLeast(0.48f)
                                    ui.alphaScale = (ui.alphaScale * ui.enterAlpha / f).coerceAtMost(1f); ui.dragOffset = Offset(ui.dragOffset.x, newY)
                                }
                                ui.enterY = 0f; ui.enterAlpha = 1f; ui.enterScale = 1f; dragBase = ui.dragOffset; baseRot = ui.rotation
                                if (axis == 1) ui.dualDir = 0
                            }
                            if (axis == 1) {
                                if (onMarkPending != null) {
                                    val x = dragBase.x + delta.x; ui.dragOffset = Offset(x, dragBase.y)
                                    ui.rotation = if (reduced) 0f else (baseRot + delta.x / width * 6f).coerceIn(-8f, 8f)
                                    ui.deleteIntentProgress = (0.55f + 0.45f * abs(x) / (width * 0.22f)).coerceIn(0.55f, 1f)
                                }
                            } else if (delta.y > 0f && prevNow.value == null) {
                                ui.dragOffset = Offset(dragBase.x, dragBase.y + rubberLimit * (1f - exp(-abs(delta.y) / rubberDamp))); ui.rotation = 0f
                                ui.deleteIntentProgress = 0f
                            } else {
                                ui.dragOffset = Offset(dragBase.x, dragBase.y + delta.y); ui.rotation = 0f
                                ui.deleteIntentProgress = 0f
                            }
                            if (axis == 2) {
                                val dir = DualCardMotion.directionFor(delta.y)
                                val hasNext = nextNow.value?.takeIf { it.id != photo.id } != null
                                val hasPrev = prevNow.value?.takeIf { it.id != photo.id } != null
                                val nextDir = if (DualCardMotion.canFollow(dir, hasNext, hasPrev, reducedNow.value, false)) dir else 0
                                if (ui.dualDir != nextDir) ui.dualDir = nextDir
                            }
                            activeChange.consume()
                        } } finally { tracker.release(); ui.deleteIntentProgress = 0f }
                    }
                }, ) {
            val adjacentPhoto = when (ui.dualDir) { 1 -> nextPhoto; -1 -> prevPhoto; else -> null }?.takeIf { it.id != photo.id }
            if (adjacentPhoto != null) {
                // 相邻卡与当前张同一位移保持一屏间距跟随进入；仅改 graphicsLayer，HDR 相邻卡只用基础图避免双 HDR 峰值。
                Box(modifier = Modifier.fillMaxSize().graphicsLayer {
                    val viewportHeight = size.height.coerceAtLeast(1f)
                    val follow = DualCardMotion.follow(ui.dragOffset.y, viewportHeight, ui.dualDir, true, true, reduced, ui.zoom > 1.01f)
                    translationY = follow.adjacentTranslationY
                    alpha = if (follow.active) follow.adjacentAlpha else 0f
                }) {
                    PhotoImageView( photo = adjacentPhoto, widthPx = screenWidthPx, heightPx = screenHeightPx, modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit, allowHdr = false, )
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient( 0f to Color(0xA6000000), 0.24f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color(0xD1000000), )))
                }
            }
            Box(modifier = Modifier.fillMaxSize().graphicsLayer {
                val viewportHeight = size.height.coerceAtLeast(1f)
                val dragAlpha = if (ui.zoom <= 1.01f) DualCardMotion.currentDragAlpha(ui.dragOffset.y, viewportHeight) else 1f
                scaleX = ui.zoom * ui.enterScale; scaleY = ui.zoom * ui.enterScale
                translationX = ui.pan.x + ui.panOver.x + ui.dragOffset.x; translationY = ui.pan.y + ui.panOver.y + ui.dragOffset.y + ui.enterY; rotationZ = ui.rotation
                alpha = (dragAlpha * ui.alphaScale * ui.enterAlpha).coerceIn(0f, 1f)
            }) {
                PhotoImageView( photo = photo, widthPx = screenWidthPx, heightPx = screenHeightPx, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit, onImageSize = { if (it.width > 0 && it.height > 0) ui.imageSize = it }, )
                // LIVE 原地播放：与静态图同一矩形、同一变换层
                if (enableLive && liveVisible && photo.isMotionPhoto) {
                    val vp = ui.viewport
                    if (vp.width > 0 && vp.height > 0) {
                        val fit = fitSize(vp.width.toFloat(), vp.height.toFloat(), ui.imageSize)
                        val left = ((vp.width - fit.width) / 2f).roundToInt(); val top = ((vp.height - fit.height) / 2f).roundToInt()
                        LivePhotoPlayback( photo = photo, modifier = Modifier.offset { IntOffset(left, top) }.size(with(density) { fit.width.toDp() }, with(density) { fit.height.toDp() }),
                            playing = ui.livePlaying, onReady = { liveReady = true },
                            onUnavailable = { ui.livePlaying = false; liveVisible = false; liveReady = false }, )
                    }
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient( 0f to Color(0xA6000000), 0.24f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color(0xD1000000), )))
            }
        }
    }
}
