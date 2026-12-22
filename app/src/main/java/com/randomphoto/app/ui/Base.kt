package com.randomphoto.app.ui
import android.content.*
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.*
import coil.request.ImageRequest
import com.randomphoto.app.R
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import java.io.File
@Composable fun RoundIconButton(
    @DrawableRes iconRes: Int, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    background: Color = NColors.Tile, size: Dp = 48.dp, iconSize: Dp = 20.dp, tint: Color = NColors.Ink, ) {
    val interaction = remember { MutableInteractionSource() }
    Box(modifier.size(size).pressScale(interaction).clip(CircleShape).background(background).clickable(interactionSource = interaction, indication = null, onClick = onClick), Alignment.Center) {
        Icon(painterResource(iconRes), contentDescription, Modifier.size(iconSize), tint = tint)
    }
}
@Composable fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    Box( modifier.fillMaxWidth().height(54.dp).alpha(if (enabled) 1f else 0.36f).pressScale(interaction, 0.98f).clip(CircleShape)
            .background(if (danger) NColors.Red else NColors.Ink).clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick), Alignment.Center,
    ) { Text(text, style = NType.Body, color = if (danger) NColors.Ink else NColors.Void) }
}
@Composable fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box( modifier.heightIn(min = 48.dp).widthIn(min = 132.dp).pressScale(interaction).clip(CircleShape).background(NColors.Tile)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 20.dp), Alignment.Center, ) { Text(text, style = NType.Body.copy(color = NColors.Ink2)) }
}
@Composable fun MutedTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box( modifier.heightIn(min = 48.dp).widthIn(min = 112.dp).pressScale(interaction).clip(CircleShape).clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 18.dp),
        Alignment.Center, ) { Text(text, style = NType.Body.copy(color = NColors.Ink2)) }
}
@Composable fun EmptyState(@DrawableRes iconRes: Int, title: String, description: String? = null, actions: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(NColors.Void).systemBarsPadding().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 310.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            DotDisc()
            Spacer(Modifier.height(24.dp))
            Text(title, style = NType.Title, color = NColors.Ink, textAlign = TextAlign.Center)
            if (description != null) { Spacer(Modifier.height(8.dp)); Text(description, style = NType.Note, color = NColors.Ink2, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}
/** 首次手势引导 / 设置中重播；非固定模式 3 秒自动收起。 */
@Composable fun GuideOverlay(pinned: Boolean, onDismiss: () -> Unit) {
    val reduced = rememberReducedMotion(); var shown by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { shown = true }
    BackHandler(onBack = onDismiss)
    LaunchedEffect(pinned) { if (!pinned) { delay(3000); onDismiss() } }
    val guideAlpha = animateFloatAsState(if (shown) 1f else 0f, tween(if (reduced) 120 else Motion.GUIDE_IN, easing = Motion.EaseOut), label = "guide")
    val interaction = remember { MutableInteractionSource() }
    Box( Modifier.fillMaxSize().graphicsLayer { alpha = guideAlpha.value }.background(Color(0xC2000000)).clickable(interactionSource = interaction, indication = null) { onDismiss() }, contentAlignment = Alignment.Center, ) {
        Column(Modifier.padding(horizontal = 26.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(width = 290.dp, height = 310.dp)) {
                Box( Modifier.align(Alignment.Center).size(118.dp, 176.dp).clip(RoundedCornerShape(26.dp))
                        .background(NColors.Tile).border(0.5.dp, NColors.Rule, RoundedCornerShape(26.dp)), contentAlignment = Alignment.Center,
                ) { Icon(painterResource(R.drawable.ic_image), null, Modifier.size(34.dp), tint = NColors.Ink3) }
                GuideAxis(R.drawable.ic_arrow_up, "下一张", NColors.Ink, Modifier.align(Alignment.TopCenter))
                GuideAxis(R.drawable.ic_arrow_down, "上一张", NColors.Ink, Modifier.align(Alignment.BottomCenter))
                GuideAxis(R.drawable.ic_arrow_left, "待删除", NColors.Ink2, Modifier.align(Alignment.CenterStart))
                GuideAxis(R.drawable.ic_arrow_right, "待删除", NColors.Ink2, Modifier.align(Alignment.CenterEnd))
            }
            Spacer(Modifier.height(18.dp))
            Text("上下切换，左右待删除", style = NType.Title, color = NColors.Ink, textAlign = TextAlign.Center)
        }
    }
}
@Composable private fun GuideAxis(@DrawableRes iconRes: Int, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(painterResource(iconRes), null, Modifier.size(22.dp), tint = color)
        Text(label, style = NType.Note, color = color)
    }
}
@Composable fun ToastHost(toast: ToastState?, onAction: () -> Unit, modifier: Modifier = Modifier, bottom: Dp = 22.dp) {
    val reduced = rememberReducedMotion(); var last by remember { mutableStateOf<ToastState?>(null) }; SideEffect { if (toast != null) last = toast }; val shown = toast ?: last
    val visible = remember { MutableTransitionState(false) }; LaunchedEffect(toast != null) { visible.targetState = toast != null }
    val inT = tween<Float>(if (reduced) 100 else Motion.TOAST_IN, easing = Motion.EaseOut); val outT = tween<Float>(if (reduced) 100 else Motion.TOAST_OUT, easing = Motion.EaseIn)
    val inS = tween<IntOffset>(if (reduced) 100 else Motion.TOAST_IN, easing = Motion.EaseOut); val outS = tween<IntOffset>(if (reduced) 100 else Motion.TOAST_OUT, easing = Motion.EaseIn)
    AnimatedVisibility(visibleState = visible, modifier = modifier.navigationBarsPadding().padding(bottom = bottom),
        enter = fadeIn(inT) + slideInVertically(inS) { if (reduced) 0 else it / 7 }, exit = fadeOut(outT) + slideOutVertically(outS) { if (reduced) 0 else it / 9 },
    ) { shown?.let { ToastBar(it, onAction) } }
}
@Composable fun ToastBar(toast: ToastState, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row( modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp)).background(NColors.Tile).border(0.5.dp, NColors.Rule, RoundedCornerShape(26.dp)).padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, ) {
        Text( toast.message, style = NType.Note.copy(color = NColors.Ink), modifier = Modifier.weight(1f).padding(vertical = 14.dp), )
        if (toast.actionLabel != null) {
            val interaction = remember { MutableInteractionSource() }
            Box(Modifier.heightIn(min = 48.dp).pressScale(interaction).clip(CircleShape).clickable(interactionSource = interaction, indication = null, onClick = onAction).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text(toast.actionLabel, style = NType.Note.copy(color = NColors.Ink))
            }
        }
    }
}
private val galleryPackages = listOf( "com.miui.gallery", "com.google.android.apps.photos", "com.android.gallery3d", "com.sec.android.gallery3d",
    "com.samsung.android.gallery3d", "com.coloros.gallery3d", "com.oplus.gallery", "com.vivo.gallery",
    "com.iqoo.gallery", "com.huawei.photos", "com.hihonor.photos", "com.oneplus.gallery", "com.motorola.gallery", )
/** 在系统应用中选择明确的处理组件，绕过包含第三方 App 的「打开方式」选择框。 */
fun openWithGallery(context: Context, photo: PhotoEntity): Boolean {
    return try {
        val base = Intent(Intent.ACTION_VIEW).setDataAndType(photo.contentUri, photo.mime ?: "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val matches = context.packageManager.queryIntentActivities(base, 0)
        val match = galleryPackages.firstNotNullOfOrNull { pkg -> matches.firstOrNull { it.activityInfo.packageName == pkg } } ?: return false
        val component = ComponentName(match.activityInfo.packageName, match.activityInfo.name)
        // MIUI Gallery 用 MediaStore id 解析缩略图库时对旧照片会回退到首张；file:// 路径能精确定位。
        val intent = if (component.packageName == "com.miui.gallery") {
            val file = File(photo.fullPath)
            if (file.exists()) Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(file), photo.mime ?: "image/*").setComponent(component)
            else base.setComponent(component)
        } else base.setComponent(component)
        context.startActivity(intent); true
    } catch (e: Exception) { Log.w("PhotoOpen", "openWithGallery failed", e); false }
}
@Composable fun SheetContainer(visible: Boolean, onDismiss: () -> Unit, scrimColor: Color = Color(0x99000000), content: @Composable BoxScope.() -> Unit) {
    val reduced = rememberReducedMotion(); val scrim = remember { Animatable(0f) }; val panel = remember { Animatable(0f) }; var mounted by remember { mutableStateOf(visible) }
    if (!visible && !mounted) return
    LaunchedEffect(visible) {
        if (visible) mounted = true
        val ease = if (visible) Motion.EaseOut else Motion.EaseIn
        val sd = if (reduced) Motion.FAST else if (visible) 200 else Motion.SHEET_OUT; val pd = if (reduced) Motion.FAST else if (visible) Motion.SHEET_IN else Motion.SHEET_OUT
        coroutineScope { launch { scrim.animateTo(if (visible) 1f else 0f, tween(sd, easing = ease)) }; launch { panel.animateTo(if (visible) 1f else 0f, tween(pd, easing = ease)) } }
        if (!visible) mounted = false
    }
    val scrimInteraction = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = scrim.value }.background(scrimColor).clickable(interactionSource = scrimInteraction, indication = null) { onDismiss() })
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = if (reduced) 0f else (1f - panel.value) * size.height; alpha = if (reduced) panel.value else 1f }, content = content)
    }
}
@Composable fun PhotoInfoSheet(photo: PhotoEntity, visible: Boolean, onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val timeText = TimeRules.formatDate(photo.effectiveTimeMs).ifEmpty { "未记录" }
    val address = photo.addressLabel ?: "未记录"
    val fileInfo = PhotoFormat.formatFileInfo(photo.width, photo.height, photo.size, photo.mime, photo.displayName, photo.isUltraHdr, photo.isMotionPhoto)
    val camera = PhotoFormat.formatCameraParams(photo.focalLengthMm, photo.aperture, photo.exposureTimeSec, photo.iso) ?: "未记录拍摄参数"
    val fullPath = photo.fullPath
    SheetContainer(visible, onDismiss) {
        BackHandler(onBack = onDismiss)
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxSheetHeight = maxHeight * 0.78f
        Column( Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxSheetHeight)
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(NColors.Tile)
                .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 28.dp), ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("信息", style = NType.Title, color = NColors.Ink, modifier = Modifier.weight(1f))
                RoundIconButton(R.drawable.ic_x, "关闭", onDismiss, background = NColors.Tile2, iconSize = 18.dp)
            }
            listOf("时间" to timeText, "地址" to address, "文件信息" to fileInfo, "拍摄参数" to camera).forEach { (label, value) ->
                HorizontalDivider(color = NColors.Rule, thickness = 0.5.dp)
                Column(Modifier.padding(vertical = 14.dp)) {
                    Text(label, style = NType.Note, color = NColors.Ink3); Spacer(Modifier.height(4.dp)); Text(value, style = NType.Body, color = NColors.Ink)
                }
            }
            HorizontalDivider(color = NColors.Rule, thickness = 0.5.dp)
            Column(Modifier.padding(vertical = 6.dp)) {
                Text("文件路径", style = NType.Note, color = NColors.Ink3)
                Text( fullPath, style = NType.Note.copy(color = NColors.Ink), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(26.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = "在相册中打开") {
                            if (openWithGallery(context, photo)) onDismiss() else onMessage("无法打开")
                        }.padding(vertical = 13.dp).semantics { contentDescription = fullPath }, )
            }
        }
        }
    }
}
/** 全屏照片渲染层：HDR 候选走 ImageDecoder+Gainmap，失败自动降级 Coil SDR；默认 Contain 完整显示。 */
@Composable fun PhotoImageView( photo: PhotoEntity, widthPx: Int, heightPx: Int, modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit, contentDescription: String? = null, onImageSize: ((IntSize) -> Unit)? = null,
    allowHdr: Boolean = true, ) {
    val context = LocalContext.current
    val reduced = rememberReducedMotion()
    var hdrFailed by remember(photo.id, photo.dateModifiedMs) { mutableStateOf(false) }
    if (allowHdr && PhotoHdrDecoder.isHdrCandidate(photo) && !hdrFailed) {
        val bitmap by produceState<Bitmap?>(null, photo.id, photo.dateModifiedMs, widthPx, heightPx) {
            val decoded = PhotoHdrDecoder.decode(context.applicationContext, photo, widthPx, heightPx)
            if (decoded == null) hdrFailed = true
            value = decoded
        }
        val current = bitmap ?: return
        LaunchedEffect(current) { onImageSize?.invoke(IntSize(current.width, current.height)) }
        Image(current.asImageBitmap(), contentDescription, modifier, contentScale = contentScale)
        return
    }
    val request = remember(photo.id, photo.dateModifiedMs, widthPx, heightPx) { PhotoImageSupport.request(context, photo, widthPx, heightPx) }
    var appeared by remember(photo.id, photo.dateModifiedMs) { mutableStateOf(PhotoImageSupport.isCached(context, photo, widthPx, heightPx)) }
    val imgAlpha = animateFloatAsState(if (appeared) 1f else 0f, tween(if (reduced) 120 else Motion.IMG_IN, easing = Motion.EaseOut), label = "img")
    AsyncImage( model = request, contentDescription = contentDescription, modifier = modifier.graphicsLayer { alpha = imgAlpha.value }, contentScale = contentScale, onState = { state -> if (state is AsyncImagePainter.State.Success) {
                appeared = true; val d = state.result.drawable
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) onImageSize?.invoke(IntSize(d.intrinsicWidth, d.intrinsicHeight))
            } }, )
}
/** 缩略图（待删除区 / 文件夹封面）。 */
@Composable fun PhotoThumbnail(photo: PhotoEntity, modifier: Modifier = Modifier, sizePx: Int = 400) {
    val context = LocalContext.current
    val request = remember(photo.id, photo.dateModifiedMs, sizePx) {
        ImageRequest.Builder(context).data(photo.contentUri).size(sizePx, sizePx).crossfade(false).build()
    }
    AsyncImage(request, null, modifier, contentScale = ContentScale.Crop)
}
/** LIVE（Motion Photo）长按原地播放：只在长按期间进入组合，松手即停止并释放播放器。 */
@Composable fun LivePhotoPlayback(photo: PhotoEntity, modifier: Modifier = Modifier, playing: Boolean, onReady: () -> Unit = {}, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val reduced = rememberReducedMotion()
    var ready by remember(photo.id) { mutableStateOf(false) }
    var videoFile by remember(photo.id) { mutableStateOf<File?>(null) }
    var released by remember(photo.id) { mutableStateOf(false) }
    val viewRef = remember(photo.id) { arrayOfNulls<VideoView>(1) }
    val liveAlpha = animateFloatAsState(if (ready && playing) 1f else 0f, tween(if (reduced) 80 else if (ready && playing) Motion.LIVE_IN else Motion.LIVE_OUT, easing = Motion.EaseInOut), label = "live")
    DisposableEffect(photo.id) {
        val app = context.applicationContext
        LiveCache.markPlaying(photo.id)
        onDispose { released = true; viewRef[0]?.stopPlayback(); viewRef[0] = null; LiveCache.onPlaybackStopped(app, photo.id) }
    }
    LaunchedEffect(photo.id) {
        val file = MotionPhotoExtractor.extractVideo(context.applicationContext, photo)
        if (file == null) onUnavailable() else videoFile = file
    }
    videoFile?.let { file -> AndroidView(modifier = modifier.graphicsLayer { alpha = liveAlpha.value }, factory = { ctx -> VideoView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setVideoPath(file.absolutePath)
                setOnPreparedListener { mp -> if (released) return@setOnPreparedListener
                    mp.isLooping = true
                    try { mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING) } catch (_: Throwable) {}
                    start(); ready = true; onReady()
                }
                setOnErrorListener { _, _, _ -> onUnavailable(); true }
                viewRef[0] = this
            }
        })
    }
}
