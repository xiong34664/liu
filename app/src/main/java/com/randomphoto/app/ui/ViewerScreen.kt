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
@Composable private fun ChromeFade(visible: Boolean, modifier: Modifier, top: Boolean, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion(); val off = with(LocalDensity.current) { 8.dp.roundToPx() }; val sign = if (top) -1 else 1
    val dIn = if (reduced) Motion.FAST else Motion.CHROME_IN; val dOut = if (reduced) Motion.FAST else Motion.CHROME_OUT
    val inT = tween<Float>(dIn, easing = Motion.EaseOut); val outT = tween<Float>(dOut, easing = Motion.EaseInOut); val inS = tween<IntOffset>(dIn, easing = Motion.EaseOut); val outS = tween<IntOffset>(dOut, easing = Motion.EaseInOut)
    AnimatedVisibility(visible, modifier, enter = fadeIn(inT) + slideInVertically(inS) { if (reduced) 0 else sign * off }, exit = fadeOut(outT) + slideOutVertically(outS) { if (reduced) 0 else sign * off }) { content() }
}
/** 标记下一次进入首页时的模式切换，让跨页重建的 tab 白底从原选中项滑入（非切换场景不播放）。 */
class TabEntryState { var animateNext = false }
@Composable fun ViewerScreen( vm: AppViewModel, partialAccess: Boolean, onExpandPermission: () -> Unit, onOpenGroups: () -> Unit,
    onOpenPending: () -> Unit, onOpenFolders: () -> Unit, onOpenSettings: () -> Unit, onRecheck: () -> Unit,
    showGuide: Boolean, onGuideDismissed: () -> Unit, inGroup: Boolean = false, onBackGroups: (() -> Unit)? = null, groupBackLabel: String = "返回拾忆", tabEntry: TabEntryState, ) {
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
                screenWidthPx, screenHeightPx, inGroup, activeGroup?.title, activeGroup?.let { "${it.position} / ${it.total}" }, onBackGroups, groupBackLabel, tabEntry, )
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
    screenWidthPx: Int, screenHeightPx: Int, groupMode: Boolean, groupTitle: String?, groupProgress: String?, onBackGroups: (() -> Unit)?, groupBackLabel: String = "返回拾忆", tabEntry: TabEntryState, ) {
    val reduced = rememberReducedMotion()
    val view = LocalView.current
    val nav by vm.nav.collectAsState()
    val neighbors by vm.neighbors.collectAsState()
    val enterHandoff = remember { EnterHandoffHolder() }
    val ui = rememberPhotoStageState(photo, nav, reduced, screenHeightPx, enterHandoff)
    LaunchedEffect(ui.showInfoSheet) { if (ui.showInfoSheet) ui.deleteIntentProgress = 0f }
    val photoDescription = remember(photo.id, photo.dateTakenMs, photo.dateAddedMs, photo.dateModifiedMs, photo.city, photo.lat, photo.lng) {
        buildString {
            append("照片")
            val time = TimeRules.formatDate(photo.effectiveTimeMs)
            if (time.isNotEmpty()) append("，").append(time)
            photo.addressLabel?.let { append("，").append(it) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        PhotoStage(
            photo = photo, nav = nav,
            prevPhoto = neighbors.prev?.takeIf { it.id != photo.id }, nextPhoto = neighbors.next?.takeIf { it.id != photo.id },
            ui = ui, reduced = reduced, screenWidthPx = screenWidthPx, screenHeightPx = screenHeightPx, photoDescription = photoDescription,
            handoff = enterHandoff, onPrev = { vm.goPrev() }, onNext = { vm.goNext() }, onMarkPending = { vm.markPending(photo.id) },
            enableLive = true, singleTapTogglesChrome = true, modifier = Modifier.fillMaxSize(),
        )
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
                ModeTopBar(false, pendingCount, {}, onOpenGroups, onOpenSettings, onOpenPending, tabEntry, onBrandClick = { vm.skipToNextGroup() })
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
    onOpenSettings: () -> Unit, onOpenPending: () -> Unit, tabEntry: TabEntryState, modifier: Modifier = Modifier, onBrandClick: (() -> Unit)? = null, ) {
    val streamInteraction = remember { MutableInteractionSource() }
    Box(modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp)) {
        Box(Modifier.size(48.dp).align(Alignment.CenterStart)
            .then(if (onBrandClick != null) Modifier.semantics { contentDescription = if (groupsSelected) "随机进入一组拾忆" else "换一组" }.pressScale(streamInteraction).clickable(interactionSource = streamInteraction, indication = null, role = Role.Button, onClick = onBrandClick) else Modifier),
            contentAlignment = Alignment.Center) {
            Text("流", style = TextStyle(fontSize = 22.sp, lineHeight = 24.sp, fontWeight = FontWeight(700), color = Color.White))
        }
        ModeSwitch(groupsSelected, onSelectRoving, onSelectGroups, tabEntry, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RoundIconButton(R.drawable.ic_settings, "设置", onOpenSettings, size = 48.dp, iconSize = 21.dp)
            QueuePill(count = pendingCount, onClick = onOpenPending)
        }
    }
}
@Composable private fun ModeSwitch(groupsSelected: Boolean, onSelectRoving: () -> Unit, onSelectGroups: () -> Unit, tabEntry: TabEntryState, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    var rovingWidthPx by remember { mutableIntStateOf(0) }
    var groupsWidthPx by remember { mutableIntStateOf(0) }
    val offsetPx = remember { Animatable(0f) }
    val widthPx = remember { Animatable(0f) }
    val animateOnMount = remember { tabEntry.animateNext }
    var measured by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (animateOnMount) tabEntry.animateNext = false }
    LaunchedEffect(groupsSelected, rovingWidthPx, groupsWidthPx) {
        if (rovingWidthPx == 0 || groupsWidthPx == 0) return@LaunchedEffect
        val targetOffset = if (groupsSelected) rovingWidthPx.toFloat() else 0f
        val targetWidth = (if (groupsSelected) groupsWidthPx else rovingWidthPx).toFloat()
        if (!measured) {
            if (animateOnMount && !reduced) {
                // 跨页切换时新顶栏从原选中项的位置起步，再滑向新选中项
                offsetPx.snapTo(if (groupsSelected) 0f else rovingWidthPx.toFloat())
                widthPx.snapTo((if (groupsSelected) rovingWidthPx else groupsWidthPx).toFloat())
            } else {
                offsetPx.snapTo(targetOffset); widthPx.snapTo(targetWidth)
            }
            measured = true
        }
        if (reduced) { offsetPx.snapTo(targetOffset); widthPx.snapTo(targetWidth); return@LaunchedEffect }
        val spec = tween<Float>(220, easing = Motion.EaseOut)
        coroutineScope {
            launch { offsetPx.animateTo(targetOffset, spec) }
            launch { widthPx.animateTo(targetWidth, spec) }
        }
    }
    Box(modifier.height(48.dp).clip(CircleShape).background(AppColors.Surface)) {
        Box(Modifier.align(Alignment.CenterStart)
            .offset { IntOffset(offsetPx.value.roundToInt(), 0) }
            .width(with(density) { widthPx.value.toDp() })
            .height(48.dp).clip(CircleShape).background(Color.White))
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.onSizeChanged { rovingWidthPx = it.width }) { ModeTab("漫游", !groupsSelected, onSelectRoving) }
            Box(Modifier.onSizeChanged { groupsWidthPx = it.width }) { ModeTab("拾忆", groupsSelected, onSelectGroups) }
        }
    }
}
@Composable private fun ModeTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val reduced = rememberReducedMotion()
    val fg by animateColorAsState(if (selected) Color(0xFF090909) else AppColors.TextSecondary, tween(if (reduced) Motion.FAST else 220, easing = Motion.EaseOut), label = "tabFg")
    Box( Modifier.height(48.dp).widthIn(min = 56.dp).pressScale(interaction).clip(CircleShape)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center, ) {
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(600), color = fg), maxLines = 1)
    }
}
@Composable private fun QueuePill(count: Int, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    // ponytail: 外层不裁切，角标贴右上外缘且不压图标；背景用 CircleShape 绘制，保持 48dp 触达。
    Box( Modifier.size(48.dp).pressScale(interaction).background(AppColors.Surface, CircleShape)
            .semantics { contentDescription = "待删除区，$count 张" }.clickable(interactionSource = interaction, indication = null, onClick = onClick), contentAlignment = Alignment.Center, ) {
        Icon(painterResource(R.drawable.ic_archive), null, Modifier.size(19.dp), tint = Color.White)
        if (count > 0) {
            Box( Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp)
                    .heightIn(min = 20.dp).widthIn(min = 20.dp).clip(CircleShape).background(AppColors.DeleteSignal).border(2.dp, Color.Black, CircleShape).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center, ) {
                Text(count.toString(), style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(700), color = Color(0xFF170302), fontFeatureSettings = "tnum"))
            }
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
