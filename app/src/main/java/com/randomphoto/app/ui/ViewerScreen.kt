package com.randomphoto.app.ui
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.randomphoto.app.R
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import kotlin.math.*
private data class TapRecord(val position: Offset, val timeMs: Long)
private data class PinchInfo(val startDistance: Float, val startZoom: Float, val startPan: Offset, val startMid: Offset)
private data class EnterHandoff(val dir: Int, val startY: Float, val startAlpha: Float, val durationMs: Int)
private class EnterHandoffHolder { var value: EnterHandoff? = null }
private val EaseOut = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)
private val EaseFly = CubicBezierEasing(0.22f, 0.56f, 0.35f, 1f)
private class GestureTracker {
    private var job: Job? = null
    var held = false
    fun begin(scope: CoroutineScope, delayMs: Long, onHold: () -> Unit) {
        cancel(); held = false; job = scope.launch { delay(delayMs); held = true; onHold() }
    }
    fun cancel() { job?.cancel(); job = null }
    fun release(): Boolean { cancel(); val was = held; held = false; return was }
}
@Stable private class ViewerUiState(photo: PhotoEntity) {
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
private data class FitBox(val width: Float, val height: Float)
private fun fitSize(viewW: Float, viewH: Float, intrinsic: IntSize): FitBox {
    if (intrinsic.width <= 0 || intrinsic.height <= 0 || viewW <= 0f || viewH <= 0f) return FitBox(viewW, viewH)
    val scale = min(viewW / intrinsic.width, viewH / intrinsic.height)
    return FitBox(intrinsic.width * scale, intrinsic.height * scale)
}
/** 平移边界按适配后的图片矩形计算；图片缩放后仍小于视口的方向保持居中。 */
private fun maxPan(ui: ViewerUiState, viewW: Float, viewH: Float, zoom: Float): Offset {
    val fit = fitSize(viewW, viewH, ui.imageSize)
    return Offset(max(0f, (fit.width * zoom - viewW) / 2f), max(0f, (fit.height * zoom - viewH) / 2f))
}
@Composable private fun ChromeFade(visible: Boolean, modifier: Modifier, top: Boolean, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion(); val off = with(LocalDensity.current) { 8.dp.roundToPx() }; val sign = if (top) -1 else 1
    val dIn = if (reduced) Motion.FAST else Motion.CHROME_IN; val dOut = if (reduced) Motion.FAST else Motion.CHROME_OUT
    val inT = tween<Float>(dIn, easing = Motion.EaseOut); val outT = tween<Float>(dOut, easing = Motion.EaseInOut); val inS = tween<IntOffset>(dIn, easing = Motion.EaseOut); val outS = tween<IntOffset>(dOut, easing = Motion.EaseInOut)
    AnimatedVisibility(visible, modifier, enter = fadeIn(inT) + slideInVertically(inS) { if (reduced) 0 else sign * off }, exit = fadeOut(outT) + slideOutVertically(outS) { if (reduced) 0 else sign * off }) { content() }
}
@Composable fun ViewerScreen( vm: AppViewModel, partialAccess: Boolean, onExpandPermission: () -> Unit, onOpenGroups: () -> Unit,
    onOpenPending: () -> Unit, onOpenFolders: () -> Unit, onOpenSettings: () -> Unit, onRecheck: () -> Unit,
    showGuide: Boolean, onGuideDismissed: () -> Unit, inGroup: Boolean = false, onBackGroups: (() -> Unit)? = null, groupBackLabel: String = "返回拾忆", ) {
    BackHandler(enabled = inGroup) { onBackGroups?.invoke() }
    val context = LocalContext.current
    val view = LocalView.current
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }
    val hasPhotos by vm.hasPhotos.collectAsState()
    val hasScopedPhotos by vm.hasScopedPhotos.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    val current by vm.currentPhoto.collectAsState()
    val streamReady by vm.streamReady.collectAsState()
    val upcoming by vm.upcoming.collectAsState()
    val neighbors by vm.neighbors.collectAsState()
    val toast by vm.toast.collectAsState()
    val activeGroup by vm.activeGroup.collectAsState()
    val summary by vm.summary.collectAsState()
    var wasSummary by remember { mutableStateOf(false) }
    LaunchedEffect(summary != null) {
        if (summary != null) { if (!wasSummary) view.lightTick(); wasSummary = true }
        else if (wasSummary) { withFrameNanos { }; Log.i("FlowPerf", "first_frame_next_group"); wasSummary = false }
    }
    LaunchedEffect(current?.id, upcoming, neighbors, screenWidthPx, screenHeightPx) {
        val shown = current ?: return@LaunchedEffect
        val targets = (listOfNotNull(neighbors.prev, neighbors.next) + upcoming).filter { it.id != shown.id }.distinctBy { it.id }.take(3)
        val sdrTargets = targets.filter { !PhotoHdrDecoder.isHdrCandidate(it) }
        if (sdrTargets.isNotEmpty()) PhotoImageSupport.prefetch(context.applicationContext, sdrTargets, screenWidthPx, screenHeightPx)
        val hdrLimit = if (PhotoHdrDecoder.isHdrCandidate(shown)) 1 else 2
        for (hdrPhoto in targets.filter { PhotoHdrDecoder.isHdrCandidate(it) }.take(hdrLimit)) {
            PhotoHdrDecoder.decode(context.applicationContext, hdrPhoto, screenWidthPx, screenHeightPx)
        }
        // 双卡跟手中的相邻 HDR 只显示基础图；提前预热基础图，避免手势路径触发解码；HDR 本体仍由当前张的既有路径加载。
        val baseTargets = listOfNotNull(neighbors.prev, neighbors.next).filter {
            it.id != shown.id && PhotoHdrDecoder.isHdrCandidate(it) && !PhotoImageSupport.isCached(context.applicationContext, it, screenWidthPx, screenHeightPx)
        }
        if (baseTargets.isNotEmpty()) PhotoImageSupport.prefetch(context.applicationContext, baseTargets, screenWidthPx, screenHeightPx)
    }
    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        when {
            !streamReady -> Unit
            summary != null -> SummaryScreen(summary!!, toast, { vm.nextGroupFromSummary() }, { vm.undoLastMark(view.lightTickLater()) })
            current != null -> ViewerContent( vm, current!!, pendingCount, toast, partialAccess, onExpandPermission, onOpenGroups, onOpenPending, onOpenSettings,
                screenWidthPx, screenHeightPx, inGroup, activeGroup?.title, activeGroup?.let { "${it.seen} / ${it.total}" }, onBackGroups, groupBackLabel, )
            inGroup -> EmptyState(R.drawable.ic_image, "这一组看完了") { if (onBackGroups != null) PrimaryButton(groupBackLabel, onClick = onBackGroups) }
            !hasPhotos -> EmptyState(R.drawable.ic_image, "相册里还没有照片", "拍下照片后再回来。") { SecondaryButton("重新检查", onClick = onRecheck) }
            !hasScopedPhotos -> EmptyState(R.drawable.ic_folder, "没有可浏览的照片", "请选择至少一个文件夹。") { PrimaryButton("选择文件夹", onClick = onOpenFolders) }
            else -> EmptyState(R.drawable.ic_image, "这一轮看完了", "从待删除区恢复照片，或调整文件夹。") {
                PrimaryButton("查看待删除", onClick = onOpenPending); MutedTextButton("调整浏览范围", onClick = onOpenFolders)
            }
        }
        // 漫游首屏：相册索引/首图未就绪时只显示一行「整理中」，就绪后淡出接入浏览。
        AnimatedVisibility( visible = !streamReady,
            enter = fadeIn(tween(if (reduced) Motion.FAST else Motion.IMG_IN, easing = Motion.EaseOut)),
            exit = fadeOut(tween(if (reduced) Motion.FAST else Motion.IMG_IN, easing = Motion.EaseInOut)), ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = AppTextStyles.Secondary) }
        }
        if (current == null && summary == null) {
            ToastHost(toast, { vm.undoLastMark(view.lightTickLater()) }, Modifier.align(Alignment.BottomCenter), 22.dp)
        }
        AnimatedVisibility(visible = showGuide && !inGroup && summary == null, enter = EnterTransition.None, exit = fadeOut(tween(if (reduced) Motion.FAST else Motion.GUIDE_OUT, easing = Motion.EaseIn))) { GuideOverlay(pinned = false, onDismiss = onGuideDismissed) }
    }
}
@Composable private fun ViewerContent( vm: AppViewModel, photo: PhotoEntity, pendingCount: Int, toast: ToastState?, partialAccess: Boolean,
    onExpandPermission: () -> Unit, onOpenGroups: () -> Unit, onOpenPending: () -> Unit, onOpenSettings: () -> Unit,
    screenWidthPx: Int, screenHeightPx: Int, groupMode: Boolean, groupTitle: String?, groupProgress: String?, onBackGroups: (() -> Unit)?, groupBackLabel: String = "返回拾忆", ) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    // pointerInput 协程按 photo.id 常驻，需读最新值才能在系统切换「减少动态效果」后即时生效。
    val reducedNow = rememberUpdatedState(reduced)
    val view = LocalView.current
    val nav by vm.nav.collectAsState()
    val bounds by vm.navBounds.collectAsState()
    val neighbors by vm.neighbors.collectAsState()
    val neighborsNow = rememberUpdatedState(neighbors)
    val enterHandoff = remember { EnterHandoffHolder() }
    val ui = remember(photo.id) {
        val handoff = enterHandoff.value?.takeIf { !reduced && ((it.dir == 1 && nav == PhotoNav.NEXT) || (it.dir == -1 && nav == PhotoNav.PREV)) }
        enterHandoff.value = null
        ViewerUiState(photo).apply {
            when (nav) {
                PhotoNav.NEXT, PhotoNav.PREV -> if (handoff != null) {
                    enterY = handoff.startY; enterAlpha = handoff.startAlpha; enterMs = handoff.durationMs
                } else {
                    enterY = if (reduced) 0f else (if (nav == PhotoNav.NEXT) 1f else -1f) * 0.14f * screenHeightPx; enterAlpha = if (reduced) 0f else 0.72f
                }
                PhotoNav.GROUP -> { enterY = if (reduced) 0f else 0.06f * screenHeightPx; enterAlpha = 0f }
                PhotoNav.RESTORE -> { enterAlpha = if (reduced) 0f else 0.5f; enterScale = if (reduced) 1f else 0.97f }
                PhotoNav.NONE -> Unit
            }
        }
    }
    var liveVisible by remember(photo.id) { mutableStateOf(false) }; var liveReady by remember(photo.id) { mutableStateOf(false) }
    LaunchedEffect(ui.showInfoSheet) { if (ui.showInfoSheet) ui.deleteIntentProgress = 0f }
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
    val photoDescription = remember(photo.id, photo.dateTakenMs, photo.dateAddedMs, photo.dateModifiedMs, photo.city, photo.lat, photo.lng) {
        buildString {
            append("照片")
            val time = TimeRules.formatDate(photo.effectiveTimeMs)
            if (time.isNotEmpty()) append("，").append(time)
            photo.addressLabel?.let { append("，").append(it) }
        }
    }
    fun toggleZoom(tap: Offset, width: Float, height: Float) {
        ui.zoomJob?.cancel(); ui.settleJob?.cancel(); ui.settleJob = null; ui.panOver = Offset.Zero; val startZoom = ui.zoom; val startPan = ui.pan
        val toZoom: Float; val toPan: Offset
        if (startZoom <= 1.01f) {
            ui.chromeVisible = false; val bound = maxPan(ui, width, height, 2f); toZoom = 2f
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
                if (ui.lastTap === record) { ui.lastTap = null; ui.chromeVisible = !ui.chromeVisible }
            }
        }
    }
    /** 放大后松手：有越界则 200ms EaseOut 回位到边界内；否则按末速度轻 fling 并硬钳制落点。减少动态效果下即时钳制。 */
    fun finishZoomPan(vx: Float, vy: Float, width: Float, height: Float) {
        val bound = maxPan(ui, width, height, ui.zoom)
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
    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background).onSizeChanged { ui.viewport = it }) {
        Box( modifier = Modifier.fillMaxSize()
                .semantics {
                    contentDescription = photoDescription
                    customActions = buildList {
                        val idle = { !ui.isFlying && !ui.livePlaying && !ui.showInfoSheet && ui.zoom <= 1.01f }
                        add(CustomAccessibilityAction("标记待删除") { if (idle()) { vm.markPending(photo.id); true } else false })
                        if (bounds.first) add(CustomAccessibilityAction("上一张") { if (idle()) { vm.goPrev(); true } else false })
                        if (bounds.second) add(CustomAccessibilityAction("下一张") { if (idle()) { vm.goNext(); true } else false })
                        if (photo.isMotionPhoto) add(CustomAccessibilityAction("播放 LIVE") {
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
                        if (!zoomedAtDown && photo.isMotionPhoto) tracker.begin(scope, 460L) { if (ui.zoom <= 1.01f) { ui.livePlaying = true; liveVisible = true; liveReady = false } }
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
                                        val bound = maxPan(ui, width, height, newZoom)
                                        ui.zoom = newZoom
                                        ui.pan = Offset( (mid.x - center.x - newZoom * originX).coerceIn(-bound.x, bound.x), (mid.y - center.y - newZoom * originY).coerceIn(-bound.y, bound.y), )
                                    }
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                } else {
                                    pinchActive = false; pinchInfo = null
                                    if (ui.zoom <= 1.02f) {
                                        ui.chromeVisible = true; val sz = ui.zoom; val sp = ui.pan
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
                                pinchInfo = PinchInfo(max(1f, (a - b).getDistance()), ui.zoom, ui.pan, (a + b) / 2f); pinchActive = true; ui.chromeVisible = false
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
                                        val vx = abs(delta.x) / elapsed; val vy = abs(delta.y) / elapsed; val rubber = finalAxis == 2 && delta.y > 0f && !bounds.first
                                        if (finalAxis == 1 && (abs(ui.dragOffset.x) > width * 0.22f || vx > 0.55f)) {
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
                                                    vm.markPending(photo.id)
                                                } finally {
                                                    // ViewModel 未接受或动画被取消时恢复交互，避免画面停在飞出位置锁死
                                                    ui.isFlying = false; ui.resetVisuals()
                                                }
                                            }
                                        } else if (finalAxis == 2 && !rubber && (abs(ui.dragOffset.y) > height * 0.15f || vy > 0.55f)) {
                                            val dir = DualCardMotion.directionFor(delta.y)
                                            val nextPhoto = neighborsNow.value.next?.takeIf { it.id != photo.id }
                                            val prevPhoto = neighborsNow.value.prev?.takeIf { it.id != photo.id }
                                            val follow = DualCardMotion.follow(ui.dragOffset.y, height, dir, nextPhoto != null, prevPhoto != null, reducedNow.value, ui.zoom > 1.01f)
                                            if (follow.active) {
                                                // 相邻卡从当前位移/透明度接管，新张只补完剩余位移；旧张保持当前视觉直到切换，避免回跳。
                                                enterHandoff.value = EnterHandoff(follow.direction, follow.adjacentTranslationY, follow.adjacentAlpha, follow.releaseMs)
                                                if (delta.y < 0f) vm.goNext() else vm.goPrev()
                                            } else {
                                                ui.resetVisuals(); if (delta.y < 0f) vm.goNext() else vm.goPrev()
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
                                val bound = maxPan(ui, width, height, ui.zoom)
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
                                val x = dragBase.x + delta.x; ui.dragOffset = Offset(x, dragBase.y)
                                ui.rotation = if (reduced) 0f else (baseRot + delta.x / width * 6f).coerceIn(-8f, 8f)
                                ui.deleteIntentProgress = (0.55f + 0.45f * abs(x) / (width * 0.22f)).coerceIn(0.55f, 1f)
                            } else if (delta.y > 0f && !bounds.first) {
                                ui.dragOffset = Offset(dragBase.x, dragBase.y + rubberLimit * (1f - exp(-abs(delta.y) / rubberDamp))); ui.rotation = 0f
                                ui.deleteIntentProgress = 0f
                            } else {
                                ui.dragOffset = Offset(dragBase.x, dragBase.y + delta.y); ui.rotation = 0f
                                ui.deleteIntentProgress = 0f
                            }
                            if (axis == 2) {
                                val dir = DualCardMotion.directionFor(delta.y)
                                val hasNext = neighborsNow.value.next?.takeIf { it.id != photo.id } != null
                                val hasPrev = neighborsNow.value.prev?.takeIf { it.id != photo.id } != null
                                val nextDir = if (DualCardMotion.canFollow(dir, hasNext, hasPrev, reducedNow.value, false)) dir else 0
                                if (ui.dualDir != nextDir) ui.dualDir = nextDir
                            }
                            activeChange.consume()
                        } } finally { tracker.release(); ui.deleteIntentProgress = 0f }
                    }
                }, ) {
            val adjacentPhoto = when (ui.dualDir) { 1 -> neighbors.next; -1 -> neighbors.prev; else -> null }?.takeIf { it.id != photo.id }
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
                if (liveVisible && photo.isMotionPhoto) {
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
        DeleteIntentBadge(ui.deleteIntentProgress, ui.showInfoSheet, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 104.dp))
        ChromeFade(ui.chromeVisible && !ui.showInfoSheet, Modifier.align(Alignment.TopCenter), true) {
            if (groupMode) {
                Row( Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically, ) {
                    RoundIconButton(R.drawable.ic_back, groupBackLabel, { onBackGroups?.invoke() }, size = 48.dp, iconSize = 20.dp)
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text( groupTitle.orEmpty(), style = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight(650), color = Color.White),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, )
                            if (groupProgress != null) {
                                Text(groupProgress, style = TextStyle(fontSize = 12.sp, lineHeight = 15.sp, color = Color(0xFFC5C5C8), fontFeatureSettings = "tnum"), maxLines = 1)
                            }
                        }
                    }
                    QueuePill(count = pendingCount, onClick = onOpenPending)
                }
            } else {
                ModeTopBar(false, pendingCount, {}, onOpenGroups, onOpenSettings, onOpenPending, onBrandClick = { vm.skipToNextGroup() })
            }
        }
        // LIVE 标识（右上小号）
        AnimatedVisibility( visible = photo.isMotionPhoto && ui.chromeVisible && !ui.showInfoSheet,
            enter = fadeIn(tween(if (reduced) Motion.FAST else Motion.CHROME_IN, easing = Motion.EaseOut)),
            exit = fadeOut(tween(if (reduced) Motion.FAST else Motion.CHROME_OUT, easing = Motion.EaseInOut)),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 60.dp, end = 20.dp), ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White)); Spacer(Modifier.width(6.dp))
                Text("LIVE", style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(700), color = Color.White))
            }
        }
        if (partialAccess && !ui.showInfoSheet) {
            Row( Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 58.dp).heightIn(min = 48.dp)
                    .clip(CircleShape).background(Color(0xE6111111)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onExpandPermission).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, ) {
                Text("仅可浏览已选照片", style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = AppColors.TextSecondary))
                Spacer(Modifier.width(10.dp))
                Text("扩大授权", style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(650), color = Color.White))
            }
        }
        // 左下图片信息：默认时间 + 地址两行，无标签；无地点只显示时间
        ChromeFade(ui.chromeVisible && !ui.showInfoSheet, Modifier.align(Alignment.BottomStart), false) {
            Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 84.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val timeText = TimeRules.formatDate(photo.effectiveTimeMs)
                if (timeText.isNotEmpty()) Text(timeText, style = AppTextStyles.PhotoDate.copy(fontFeatureSettings = "tnum"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                photo.addressLabel?.let { Text(it, style = AppTextStyles.SmallSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        ChromeFade(ui.chromeVisible && !ui.showInfoSheet, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = 20.dp), false) {
            RoundIconButton(R.drawable.ic_info, "照片信息", { ui.showInfoSheet = true }, size = 48.dp, iconSize = 21.dp)
        }
        ToastHost(toast, { vm.undoLastMark(view.lightTickLater()) }, Modifier.align(Alignment.BottomCenter), 22.dp)
        PhotoInfoSheet(photo = photo, visible = ui.showInfoSheet, onDismiss = { ui.showInfoSheet = false }, onMessage = { vm.showMessage(it) })
    }
}
@Composable private fun DeleteIntentBadge(progress: Float, sheetOpen: Boolean, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val active = progress > 0f && !sheetOpen
    val fade = animateFloatAsState(if (active) progress else 0f, tween(if (active) 0 else 100, easing = Motion.EaseInOut), label = "badgeA")
    val scale = animateFloatAsState(if (active) 1f else 0.86f, tween(if (reduced) 0 else 100, easing = Motion.EaseOut), label = "badgeS")
    // ponytail: graphicsLayer must precede background/clip so alpha hides the whole badge, not just the icon.
    Box( modifier = modifier.size(46.dp).graphicsLayer { alpha = if (active) progress else fade.value; scaleX = if (reduced) 1f else scale.value; scaleY = if (reduced) 1f else scale.value }.clip(CircleShape).background(AppColors.Surface), contentAlignment = Alignment.Center, ) { Icon(painterResource(R.drawable.ic_x), null, Modifier.size(20.dp), tint = AppColors.DeleteSignal) }
}
/** 漫游页与拾忆列表页共用的顶栏：流 brand + 居中模式切换 + 右侧设置齿轮与待删除区入口（各 48dp）。 */
@Composable internal fun ModeTopBar( groupsSelected: Boolean, pendingCount: Int, onSelectRoving: () -> Unit, onSelectGroups: () -> Unit,
    onOpenSettings: () -> Unit, onOpenPending: () -> Unit, modifier: Modifier = Modifier, onBrandClick: (() -> Unit)? = null, ) {
    val streamInteraction = remember { MutableInteractionSource() }
    Box(modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp)) {
        Box(Modifier.size(48.dp).align(Alignment.CenterStart)
            .then(if (onBrandClick != null) Modifier.semantics { contentDescription = if (groupsSelected) "随机进入一组拾忆" else "换一组" }.pressScale(streamInteraction).clickable(interactionSource = streamInteraction, indication = null, role = Role.Button, onClick = onBrandClick) else Modifier),
            contentAlignment = Alignment.Center) {
            Text("流", style = TextStyle(fontSize = 22.sp, lineHeight = 24.sp, fontWeight = FontWeight(700), color = Color.White))
        }
        ModeSwitch(groupsSelected, onSelectRoving, onSelectGroups, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RoundIconButton(R.drawable.ic_settings, "设置", onOpenSettings, size = 48.dp, iconSize = 21.dp)
            QueuePill(count = pendingCount, onClick = onOpenPending, compact = true)
        }
    }
}
@Composable private fun ModeSwitch(groupsSelected: Boolean, onSelectRoving: () -> Unit, onSelectGroups: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.height(48.dp).clip(CircleShape).background(AppColors.Surface), verticalAlignment = Alignment.CenterVertically) {
        ModeTab("漫游", !groupsSelected, onSelectRoving); ModeTab("拾忆", groupsSelected, onSelectGroups)
    }
}
@Composable private fun ModeTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(if (selected) Color.White else Color.Transparent, tween(Motion.TAB, easing = Motion.EaseOut), label = "tabBg")
    val fg by animateColorAsState(if (selected) Color(0xFF090909) else AppColors.TextSecondary, tween(Motion.TAB, easing = Motion.EaseOut), label = "tabFg")
    Box( Modifier.height(48.dp).widthIn(min = 56.dp).pressScale(interaction).clip(CircleShape).background(bg)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center, ) {
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), color = fg), maxLines = 1)
    }
}
@Composable private fun QueuePill(count: Int, onClick: () -> Unit, compact: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    Box( Modifier.size(width = if (compact) 48.dp else 56.dp, height = 48.dp).pressScale(interaction).clip(CircleShape).background(AppColors.Surface)
            .semantics { contentDescription = "待删除区，$count 张" }.clickable(interactionSource = interaction, indication = null, onClick = onClick), contentAlignment = Alignment.Center, ) {
        Icon( painterResource(R.drawable.ic_archive), null, Modifier.size(19.dp).offset(x = if (compact) (-6).dp else (-4).dp, y = if (compact) 5.dp else 3.dp), tint = Color.White, )
        Box( Modifier.align(Alignment.TopEnd).padding(top = if (compact) 1.dp else 2.dp, end = if (compact) 1.dp else 2.dp)
                .heightIn(min = 20.dp).widthIn(min = 20.dp).clip(CircleShape).background(AppColors.DeleteSignal).border(2.dp, Color.Black, CircleShape).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center, ) {
            Text(count.toString(), style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(700), color = Color(0xFF170302), fontFeatureSettings = "tnum"))
        }
    }
}
@Composable private fun SummaryScreen(summary: GroupSummary, toast: ToastState?, onNextGroup: () -> Unit, onUndo: () -> Unit) {
    val reduced = rememberReducedMotion(); val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(if (reduced) Motion.FAST else Motion.SUMMARY_IN, easing = Motion.EaseOut)) }
    val off = with(LocalDensity.current) { 6.dp.toPx() }
    val layer = Modifier.graphicsLayer { alpha = progress.value; translationY = if (reduced) 0f else (1f - progress.value) * off }
    Box(Modifier.fillMaxSize().background(AppColors.Background)) {
        Column(Modifier.fillMaxSize().then(layer), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.40f))
            Column(Modifier.clearAndSetSemantics { contentDescription = "本组已清理 ${summary.pending} 张照片" }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${summary.pending}", style = TextStyle(fontSize = 60.sp, lineHeight = 64.sp, fontWeight = FontWeight(600), color = Color.White, fontFeatureSettings = "tnum"))
                Spacer(Modifier.height(9.dp))
                Text("张照片已清理", style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = Color(0xFFB8B8BD)))
            }
            Spacer(Modifier.weight(0.60f))
        }
        ToastHost(toast, onUndo, Modifier.align(Alignment.BottomCenter), 92.dp)
        PrimaryButton( "下一组", onClick = onNextGroup, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 0.dp).padding(bottom = 24.dp).then(layer), )
    }
}
