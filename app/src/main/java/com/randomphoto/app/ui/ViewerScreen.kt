package com.randomphoto.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomphoto.app.R
import com.randomphoto.app.data.AppSettings
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.PhotoHdrDecoder
import com.randomphoto.app.data.PhotoImageSupport
import com.randomphoto.app.data.addressLabel
import com.randomphoto.app.data.effectiveTimeMs
import com.randomphoto.app.data.fullPath
import com.randomphoto.app.domain.PhotoFormat
import com.randomphoto.app.domain.TimeRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private data class GestureIntent(
    @DrawableRes val iconRes: Int,
    val danger: Boolean,
    val progress: Float,
)

private data class TapRecord(val position: Offset, val timeMs: Long)

private data class PinchInfo(
    val startDistance: Float,
    val startZoom: Float,
    val startPan: Offset,
    val startMid: Offset,
)

private class GestureTracker {
    private var holdJob: Job? = null
    var held: Boolean = false

    fun beginHold(scope: CoroutineScope, delayMs: Long, onHold: () -> Unit) {
        cancelHold()
        held = false
        holdJob = scope.launch {
            delay(delayMs)
            held = true
            onHold()
        }
    }

    fun cancelHold() {
        holdJob?.cancel()
        holdJob = null
    }

    fun release(): Boolean {
        cancelHold()
        val wasHeld = held
        held = false
        return wasHeld
    }
}

@Composable
fun ViewerScreen(
    vm: AppViewModel,
    partialAccess: Boolean,
    onExpandPermission: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenPending: () -> Unit,
    onOpenFolders: () -> Unit,
    onRecheck: () -> Unit,
    showGuide: Boolean,
    onGuideDismissed: () -> Unit,
    inGroup: Boolean = false,
    onBackGroups: (() -> Unit)? = null,
) {
    BackHandler(enabled = inGroup) { onBackGroups?.invoke() }
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }

    val photos by vm.photos.collectAsState()
    val pendingPhotos by vm.pendingPhotos.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    val settings by vm.settings.collectAsState()
    val current by vm.currentPhoto.collectAsState()
    val streamReady by vm.streamReady.collectAsState()
    val roundEmpty by vm.roundEmpty.collectAsState()
    val upcoming by vm.upcoming.collectAsState()
    val toast by vm.toast.collectAsState()
    val groupsState by vm.groupsState.collectAsState()
    val activeGroup by vm.activeGroup.collectAsState()

    val pendingIds = remember(pendingPhotos) { pendingPhotos.map { it.id }.toSet() }
    val scopedPhotos = remember(photos, settings.scopeConfigured, settings.selectedFolders) {
        if (!settings.scopeConfigured) photos else photos.filter { settings.selectedFolders.contains(it.bucketId) }
    }
    val availableScoped = remember(scopedPhotos, pendingIds) {
        scopedPhotos.filter { it.id !in pendingIds }
    }

    LaunchedEffect(current?.id, upcoming, screenWidthPx, screenHeightPx) {
        val shown = current ?: return@LaunchedEffect
        val targets = upcoming.asSequence()
            .filter { it.id != shown.id }
            .take(3)
            .toList()
        val sdrTargets = targets.filter { !PhotoHdrDecoder.isHdrCandidate(it) }
        val hdrLimit = if (PhotoHdrDecoder.isHdrCandidate(shown)) 1 else 2
        val hdrTargets = targets.filter { PhotoHdrDecoder.isHdrCandidate(it) }.take(hdrLimit)
        if (sdrTargets.isNotEmpty()) {
            PhotoImageSupport.prefetch(context.applicationContext, sdrTargets, screenWidthPx, screenHeightPx)
        }
        for (hdrPhoto in hdrTargets) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                PhotoHdrDecoder.prefetchDecode(context.applicationContext, hdrPhoto, screenWidthPx, screenHeightPx)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        when {
            !streamReady -> Unit
            current != null -> ViewerContent(
                photo = current!!,
                settings = settings,
                pendingCount = pendingCount,
                toast = toast,
                partialAccess = partialAccess,
                onExpandPermission = onExpandPermission,
                onOpenGroups = onOpenGroups,
                onOpenPending = onOpenPending,
                onShuffle = { vm.shuffle() },
                onNext = { vm.goNext() },
                onPrev = { vm.goPrev() },
                onMarkPending = { id -> vm.markPending(id) },
                onUndo = { vm.undoLastMark() },
                onMessage = { msg -> vm.showMessage(msg) },
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                groupMode = inGroup,
                groupTitle = activeGroup?.title,
                groupProgress = activeGroup?.let { "${it.seen} / ${it.total}" },
                onBackGroups = onBackGroups,
                groupsReady = !groupsState.indexing,
            )

            inGroup -> EmptyState(
                iconRes = R.drawable.ic_image,
                title = "这一组看完了",
            ) {
                if (onBackGroups != null) {
                    PrimaryButton(text = "返回回忆组", onClick = onBackGroups)
                }
            }

            photos.isEmpty() -> EmptyState(
                iconRes = R.drawable.ic_image,
                title = "相册里还没有照片",
                description = "拍下照片后再回来。",
            ) {
                SecondaryButton(text = "重新检查", onClick = onRecheck)
            }

            scopedPhotos.isEmpty() -> EmptyState(
                iconRes = R.drawable.ic_folder,
                title = "没有可浏览的照片",
                description = "请选择至少一个文件夹。",
            ) {
                PrimaryButton(text = "选择文件夹", onClick = onOpenFolders)
            }

            roundEmpty || availableScoped.isEmpty() -> EmptyState(
                iconRes = R.drawable.ic_image,
                title = "这一轮看完了",
                description = "从待删除区恢复照片，或调整文件夹。",
            ) {
                PrimaryButton(text = "查看待删除", onClick = onOpenPending)
                MutedTextButton(text = "调整浏览范围", onClick = onOpenFolders)
            }
        }
        if (showGuide && !inGroup) {
            GuideOverlay(pinned = false, onDismiss = onGuideDismissed)
        }
    }
}

@Composable
private fun ViewerContent(
    photo: PhotoEntity,
    settings: AppSettings,
    pendingCount: Int,
    toast: ToastState?,
    partialAccess: Boolean,
    onExpandPermission: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenPending: () -> Unit,
    onShuffle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onMarkPending: (Long) -> Unit,
    onUndo: () -> Unit,
    onMessage: (String) -> Unit,
    screenWidthPx: Int,
    screenHeightPx: Int,
    groupMode: Boolean = false,
    groupTitle: String? = null,
    groupProgress: String? = null,
    onBackGroups: (() -> Unit)? = null,
    groupsReady: Boolean = true,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val photoDescription = remember(
        photo.id,
        photo.dateTakenMs,
        photo.dateAddedMs,
        photo.dateModifiedMs,
        photo.city,
        photo.lat,
        photo.lng,
    ) {
        buildString {
            append("照片")
            val time = TimeRules.formatDateTime(photo.effectiveTimeMs)
            if (time.isNotEmpty()) append("，").append(time)
            val address = photo.addressLabel
            if (address != null) append("，").append(address)
        }
    }

    var chromeVisible by remember(photo.id) { mutableStateOf(true) }
    var zoom by remember(photo.id) { mutableFloatStateOf(1f) }
    var pan by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var dragOffset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var rotation by remember(photo.id) { mutableFloatStateOf(0f) }
    var intent by remember(photo.id) { mutableStateOf<GestureIntent?>(null) }
    var livePlaying by remember(photo.id) { mutableStateOf(false) }
    var showInfoSheet by remember(photo.id) { mutableStateOf(false) }
    var isFlying by remember(photo.id) { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTap by remember(photo.id) { mutableStateOf<TapRecord?>(null) }
    var singleTapJob by remember(photo.id) { mutableStateOf<Job?>(null) }
    val tracker = remember(photo.id) { GestureTracker() }

    fun toggleZoom(tap: Offset, width: Float, height: Float) {
        if (zoom <= 1.01f) {
            chromeVisible = false
            val center = Offset(width / 2f, height / 2f)
            val maxX = width / 2f
            val maxY = height / 2f
            val targetPan = Offset(
                ((tap.x - center.x) * -1f).coerceIn(-maxX, maxX),
                ((tap.y - center.y) * -1f).coerceIn(-maxY, maxY),
            )
            scope.launch {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(220, easing = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)),
                ) { t, _ ->
                    zoom = 1f + t
                    pan = targetPan * t
                }
                zoom = 2f
                pan = targetPan
            }
        } else {
            val startZoom = zoom
            val startPan = pan
            scope.launch {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(220, easing = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)),
                ) { t, _ ->
                    zoom = startZoom + (1f - startZoom) * t
                    pan = startPan * (1f - t)
                }
                zoom = 1f
                pan = Offset.Zero
            }
        }
    }

    fun handleTap(pos: Offset, width: Float, height: Float) {
        val now = System.currentTimeMillis()
        val last = lastTap
        val slop = with(density) { 28.dp.toPx() }
        if (last != null && now - last.timeMs <= 300L && (last.position - pos).getDistance() <= slop) {
            lastTap = null
            singleTapJob?.cancel()
            singleTapJob = null
            toggleZoom(pos, width, height)
        } else {
            val record = TapRecord(pos, now)
            lastTap = record
            singleTapJob?.cancel()
            singleTapJob = scope.launch {
                delay(300L)
                if (lastTap === record) {
                    lastTap = null
                    chromeVisible = !chromeVisible
                }
            }
        }
    }

    val edgePx = with(density) { 24.dp.toPx() }
    val axisLockPx = with(density) { 8.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .onSizeChanged { viewportSize = it },
    ) {
        // 照片层（手势 + 变换）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = photoDescription
                    customActions = listOf(
                        CustomAccessibilityAction("标记待删除") {
                            if (!isFlying && !livePlaying && !showInfoSheet && zoom <= 1.01f) {
                                onMarkPending(photo.id)
                                true
                            } else {
                                false
                            }
                        }
                    )
                }
                .pointerInput(photo.id) {
                    awaitEachGesture {
                        if (isFlying) return@awaitEachGesture
                        val first = awaitFirstDown(requireUnconsumed = false)
                        val width = size.width.toFloat()
                        val height = size.height.toFloat()
                        if (width <= 0f || height <= 0f) return@awaitEachGesture
                        if (first.position.x < edgePx || first.position.x > width - edgePx) {
                            // 左右边缘 24dp 留给系统返回手势，不进入浏览手势也不消费事件
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.none { it.pressed }) break
                            }
                            return@awaitEachGesture
                        }
                        val startPos = first.position
                        val downTime = first.uptimeMillis
                        val zoomedAtDown = zoom > 1.01f
                        val panAtDown = pan
                        val points = mutableMapOf<PointerId, Offset>()
                        points[first.id] = first.position
                        val activeId = first.id
                        var axis = 0
                        var moved = false
                        var pinchInfo: PinchInfo? = null
                        var pinchActive = false
                        var ignoreUntilUp = false

                        tracker.release()
                        if (!zoomedAtDown && photo.isMotionPhoto) {
                            tracker.beginHold(scope, 460L) {
                                if (zoom <= 1.01f) livePlaying = true
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                if (change.pressed) points[change.id] = change.position else points.remove(change.id)
                            }
                            val pressedCount = points.size

                            if (pinchActive) {
                                if (pressedCount >= 2) {
                                    val pts = points.values.toList()
                                    val a = pts[pts.size - 2]
                                    val b = pts[pts.size - 1]
                                    val p = pinchInfo
                                    if (p != null) {
                                        val dist = max(1f, (a - b).getDistance())
                                        val mid = (a + b) / 2f
                                        val newZoom = (p.startZoom * dist / p.startDistance).coerceIn(1f, 4f)
                                        val center = Offset(width / 2f, height / 2f)
                                        val originX = (p.startMid.x - center.x - p.startPan.x) / p.startZoom
                                        val originY = (p.startMid.y - center.y - p.startPan.y) / p.startZoom
                                        val maxX = width * (newZoom - 1f) / 2f
                                        val maxY = height * (newZoom - 1f) / 2f
                                        val panX = (mid.x - center.x - newZoom * originX).coerceIn(-maxX, maxX)
                                        val panY = (mid.y - center.y - newZoom * originY).coerceIn(-maxY, maxY)
                                        zoom = newZoom
                                        pan = Offset(panX, panY)
                                    }
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                } else {
                                    pinchActive = false
                                    pinchInfo = null
                                    if (zoom <= 1.02f) {
                                        zoom = 1f
                                        pan = Offset.Zero
                                        chromeVisible = true
                                    }
                                    if (pressedCount == 0) break
                                    ignoreUntilUp = true
                                }
                                if (pressedCount == 0) break
                                continue
                            }

                            if (ignoreUntilUp) {
                                if (pressedCount == 0) break
                                continue
                            }

                            if (pressedCount >= 2) {
                                tracker.cancelHold()
                                tracker.held = false
                                livePlaying = false
                                singleTapJob?.cancel()
                                lastTap = null
                                dragOffset = Offset.Zero
                                rotation = 0f
                                intent = null
                                val pts = points.values.toList()
                                val a = pts[pts.size - 2]
                                val b = pts[pts.size - 1]
                                val dist = max(1f, (a - b).getDistance())
                                val mid = (a + b) / 2f
                                pinchInfo = PinchInfo(dist, zoom, pan, mid)
                                pinchActive = true
                                chromeVisible = false
                                event.changes.forEach { if (it.pressed) it.consume() }
                                continue
                            }

                            val activeChange = event.changes.firstOrNull { it.id == activeId }
                            if (activeChange == null || !activeChange.pressed) {
                                val finalPos = activeChange?.position ?: startPos
                                val upTime = activeChange?.uptimeMillis ?: downTime
                                val wasHeld = tracker.release()
                                if (wasHeld || livePlaying) livePlaying = false
                                if (!wasHeld) {
                                    val delta = finalPos - startPos
                                    if (zoomedAtDown) {
                                        if (!moved && delta.getDistance() < axisLockPx) {
                                            handleTap(finalPos, width, height)
                                        }
                                    } else if (axis == 0 && delta.getDistance() < axisLockPx) {
                                        handleTap(finalPos, width, height)
                                    } else {
                                        val finalAxis = if (axis == 0) {
                                            if (abs(delta.x) > abs(delta.y)) 1 else 2
                                        } else {
                                            axis
                                        }
                                        val elapsed = (upTime - downTime).coerceAtLeast(1L)
                                        val vx = abs(delta.x) / elapsed
                                        val vy = abs(delta.y) / elapsed
                                        if (finalAxis == 1 && (abs(delta.x) > width * 0.22f || vx > 0.55f)) {
                                            val dir = if (delta.x < 0f) -1f else 1f
                                            val startOffset = dragOffset
                                            val startRot = rotation
                                            isFlying = true
                                            intent = null
                                            scope.launch {
                                                val targetX = dir * width * 1.15f
                                                val targetRot = dir * 12f
                                                animate(
                                                    initialValue = 0f,
                                                    targetValue = 1f,
                                                    animationSpec = tween(
                                                        durationMillis = 220,
                                                        easing = CubicBezierEasing(0.22f, 0.56f, 0.35f, 1f),
                                                    ),
                                                ) { t, _ ->
                                                    dragOffset = Offset(startOffset.x + (targetX - startOffset.x) * t, 0f)
                                                    rotation = startRot + (targetRot - startRot) * t
                                                }
                                                onMarkPending(photo.id)
                                            }
                                        } else if (finalAxis == 2 && (abs(delta.y) > height * 0.15f || vy > 0.55f)) {
                                            intent = null
                                            dragOffset = Offset.Zero
                                            rotation = 0f
                                            if (delta.y < 0f) onNext() else onPrev()
                                        } else {
                                            intent = null
                                            val startOffset = dragOffset
                                            val startRot = rotation
                                            scope.launch {
                                                animate(
                                                    initialValue = 0f,
                                                    targetValue = 1f,
                                                    animationSpec = tween(
                                                        durationMillis = 260,
                                                        easing = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f),
                                                    ),
                                                ) { t, _ ->
                                                    dragOffset = startOffset * (1f - t)
                                                    rotation = startRot * (1f - t)
                                                }
                                                dragOffset = Offset.Zero
                                                rotation = 0f
                                            }
                                        }
                                    }
                                }
                                break
                            }

                            val pos = activeChange.position
                            val delta = pos - startPos
                            val distance = delta.getDistance()
                            if (!moved && distance > axisLockPx) {
                                moved = true
                                tracker.cancelHold()
                            }
                            if (tracker.held) {
                                activeChange.consume()
                                continue
                            }
                            if (zoomedAtDown) {
                                if (!moved) continue
                                val maxX = width * (zoom - 1f) / 2f
                                val maxY = height * (zoom - 1f) / 2f
                                pan = Offset(
                                    (panAtDown.x + delta.x).coerceIn(-maxX, maxX),
                                    (panAtDown.y + delta.y).coerceIn(-maxY, maxY),
                                )
                                activeChange.consume()
                                continue
                            }
                            if (!moved) continue
                            if (axis == 0) {
                                axis = if (abs(delta.x) > abs(delta.y)) 1 else 2
                            }
                            if (axis == 1) {
                                dragOffset = Offset(delta.x, 0f)
                                rotation = delta.x / width * 2.2f
                                val progress = (abs(delta.x) / (width * 0.22f)).coerceIn(0.55f, 1f)
                                intent = GestureIntent(
                                    iconRes = if (delta.x < 0f) R.drawable.ic_arrow_left else R.drawable.ic_arrow_right,
                                    danger = true,
                                    progress = progress,
                                )
                            } else {
                                dragOffset = Offset(0f, delta.y)
                                rotation = 0f
                                val progress = (abs(delta.y) / (height * 0.15f)).coerceIn(0.55f, 1f)
                                intent = GestureIntent(
                                    iconRes = if (delta.y < 0f) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down,
                                    danger = false,
                                    progress = progress,
                                )
                            }
                            activeChange.consume()
                        }
                        tracker.release()
                    }
                },
        ) {
            val viewportHeight = viewportSize.height.toFloat().coerceAtLeast(1f)
            val cardAlpha = if (dragOffset.y != 0f && zoom <= 1.01f) {
                (1f - abs(dragOffset.y) / viewportHeight * 1.1f).coerceAtLeast(0.48f)
            } else {
                1f
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x + dragOffset.x
                        translationY = pan.y + dragOffset.y
                        rotationZ = rotation
                        alpha = cardAlpha
                    },
            ) {
                PhotoImageView(
                    photo = photo,
                    widthPx = screenWidthPx,
                    heightPx = screenHeightPx,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color(0xA6000000),
                                0.24f to Color.Transparent,
                                0.62f to Color.Transparent,
                                1f to Color(0xD1000000),
                            )
                        ),
                )
            }
        }

        // LIVE 长按原地播放
        if (livePlaying && photo.isMotionPhoto) {
            LivePhotoPlayback(
                photo = photo,
                active = livePlaying,
                modifier = Modifier.fillMaxSize(),
                onUnavailable = { livePlaying = false },
            )
        }

        // 手势意图圆标
        val currentIntent = intent
        if (currentIntent != null && !showInfoSheet) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 104.dp)
                    .alpha(currentIntent.progress)
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(AppColors.Surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(currentIntent.iconRes),
                    contentDescription = null,
                    tint = if (currentIntent.danger) AppColors.DeleteSignal else Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // 顶部控件
        AnimatedVisibility(
            visible = chromeVisible && !showInfoSheet,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { -it / 3 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 3 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (groupMode) {
                    RoundIconButton(
                        iconRes = R.drawable.ic_back,
                        contentDescription = "返回回忆组",
                        onClick = { onBackGroups?.invoke() },
                        background = AppColors.Surface,
                        size = 48.dp,
                        iconSize = 20.dp,
                    )
                    Box(
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = groupTitle.orEmpty(),
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight(650),
                                    color = Color.White,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (groupProgress != null) {
                                Text(
                                    text = groupProgress,
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        lineHeight = 15.sp,
                                        color = Color(0xFFC5C5C8),
                                        fontFeatureSettings = "tnum",
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                } else {
                    RoundIconButton(
                        iconRes = R.drawable.ic_shuffle,
                        contentDescription = "换一批",
                        onClick = onShuffle,
                        background = AppColors.Surface,
                        size = 48.dp,
                        iconSize = 20.dp,
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        ModeSwitch(groupsReady = groupsReady, onGroups = onOpenGroups)
                    }
                }
                QueuePill(count = pendingCount, onClick = onOpenPending)
            }
        }

        // LIVE 标识（右上小号）
        AnimatedVisibility(
            visible = photo.isMotionPhoto && chromeVisible && !showInfoSheet,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 60.dp, end = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "LIVE",
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(700), color = Color.White),
                )
            }
        }

        // 部分授权提示
        if (partialAccess && !showInfoSheet) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 58.dp)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(Color(0xE6111111))
                    .clickable(onClick = onExpandPermission)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "仅可浏览已选照片",
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = AppColors.TextSecondary),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "扩大授权",
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(650), color = Color.White),
                )
            }
        }

        // 左下图片信息（无标签，只显示开关开启项）
        AnimatedVisibility(
            visible = chromeVisible && !showInfoSheet,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 4 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 4 },
            modifier = Modifier.align(Alignment.BottomStart),
        ) {
            val info = settings.info
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 84.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (info.time) {
                    val timeText = TimeRules.formatDateTime(photo.effectiveTimeMs)
                    if (timeText.isNotEmpty()) {
                        Text(
                            text = timeText,
                            style = AppTextStyles.PhotoDate.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (info.address) {
                    val address = photo.addressLabel
                    if (address != null) {
                        Text(
                            text = address,
                            style = AppTextStyles.SmallSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (info.file) {
                    val fileText = PhotoFormat.formatFileInfo(
                        width = photo.width,
                        height = photo.height,
                        sizeBytes = photo.size,
                        mime = photo.mime,
                        displayName = photo.displayName,
                        isUltraHdr = photo.isUltraHdr,
                        isMotionPhoto = photo.isMotionPhoto,
                    )
                    Text(
                        text = fileText,
                        style = AppTextStyles.SmallSecondary.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Color(0xFFD8D8DC)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (info.camera) {
                    val cameraText = PhotoFormat.formatCameraParams(
                        focalLengthMm = photo.focalLengthMm,
                        aperture = photo.aperture,
                        exposureTimeSec = photo.exposureTimeSec,
                        iso = photo.iso,
                    ) ?: "未记录拍摄参数"
                    Text(
                        text = cameraText,
                        style = AppTextStyles.SmallSecondary.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Color(0xFFD8D8DC)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (info.path) {
                    Text(
                        text = photo.fullPath,
                        style = AppTextStyles.SmallSecondary.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Color(0xFFD8D8DC)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 右下信息图标（48dp）
        AnimatedVisibility(
            visible = chromeVisible && !showInfoSheet,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 4 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 4 },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 20.dp),
        ) {
            RoundIconButton(
                iconRes = R.drawable.ic_info,
                contentDescription = "照片信息",
                onClick = { showInfoSheet = true },
                background = AppColors.Surface,
                size = 48.dp,
                iconSize = 21.dp,
            )
        }

        if (toast != null) {
            ToastBar(
                toast = toast,
                onAction = onUndo,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 22.dp),
            )
        }

        if (showInfoSheet) {
            PhotoInfoSheet(
                photo = photo,
                onDismiss = { showInfoSheet = false },
                onMessage = onMessage,
            )
        }
    }
}

@Composable
private fun ModeSwitch(groupsReady: Boolean, onGroups: () -> Unit) {
    Row(
        modifier = Modifier
            .height(46.dp)
            .clip(CircleShape)
            .background(AppColors.Surface)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .height(40.dp)
                .widthIn(min = 68.dp)
                .clip(CircleShape)
                .background(Color.White)
                .clickable { },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "混合",
                style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), color = Color(0xFF090909)),
            )
        }
        Box(
            modifier = Modifier
                .height(40.dp)
                .widthIn(min = 68.dp)
                .clip(CircleShape)
                .clickable(enabled = groupsReady, onClick = onGroups),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (groupsReady) "回忆组" else "整理中",
                style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), color = AppColors.TextSecondary),
            )
        }
    }
}

@Composable
private fun QueuePill(count: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 48.dp)
            .clip(CircleShape)
            .background(AppColors.Surface)
            .semantics { contentDescription = "待删除区，$count 张" }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_archive),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(19.dp).offset(x = (-4).dp, y = 3.dp),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 2.dp, end = 2.dp)
                .heightIn(min = 20.dp)
                .widthIn(min = 20.dp)
                .clip(CircleShape)
                .background(AppColors.DeleteSignal)
                .border(2.dp, Color.Black, CircleShape)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = count.toString(),
                style = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight(700),
                    color = Color(0xFF170302),
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}
