package com.randomphoto.app.ui

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.randomphoto.app.data.MotionPhotoExtractor
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.PhotoHdrDecoder
import com.randomphoto.app.data.PhotoImageSupport
import com.randomphoto.app.data.contentUri

fun photoImageRequest(
    context: android.content.Context,
    photo: PhotoEntity,
    widthPx: Int,
    heightPx: Int,
): ImageRequest {
    val builder = ImageRequest.Builder(context)
        .data(photo.contentUri)
        .crossfade(false)
    if (widthPx > 0 && heightPx > 0) {
        builder.size(widthPx, heightPx)
        builder.memoryCacheKey(PhotoImageSupport.memoryCacheKey(photo, widthPx, heightPx))
    }
    return builder.build()
}

/**
 * 全屏照片渲染层（可替换）：HDR 候选走 ImageDecoder+Gainmap，失败或不可用自动降级 Coil SDR。
 * 如需换成 SurfaceView 渲染，只需替换本组件内部实现，页面与手势无需改动。
 */
@Composable
fun PhotoImageView(
    photo: PhotoEntity,
    widthPx: Int,
    heightPx: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    if (PhotoHdrDecoder.isHdrCandidate(photo)) {
        val bitmap by produceState<Bitmap?>(
            initialValue = null,
            photo.id,
            photo.dateModifiedMs,
            widthPx,
            heightPx,
        ) {
            value = PhotoHdrDecoder.decode(context.applicationContext, photo, widthPx, heightPx)
        }
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = modifier,
                contentScale = contentScale,
            )
            return
        }
    }
    AsyncImage(
        model = photoImageRequest(context, photo, widthPx, heightPx),
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
    )
}

/** 缩略图（待删除区 / 文件夹封面）。 */
@Composable
fun PhotoThumbnail(
    photo: PhotoEntity,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(photo.contentUri)
            .size(400, 400)
            .crossfade(false)
            .build(),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop,
    )
}

/**
 * LIVE（Motion Photo）长按原地播放：把内嵌 MP4 提到缓存后用 VideoView 播放，松手停止。
 * 无法提取/播放时通过 onUnavailable 静默降级回静态图。
 */
@Composable
fun LivePhotoPlayback(
    photo: PhotoEntity,
    active: Boolean,
    modifier: Modifier = Modifier,
    onUnavailable: () -> Unit,
) {
    val context = LocalContext.current
    var videoFile by remember(photo.id) { mutableStateOf<java.io.File?>(null) }
    var failed by remember(photo.id) { mutableStateOf(false) }
    val videoViews = remember(photo.id) { arrayOfNulls<VideoView>(1) }

    LaunchedEffect(active, photo.id) {
        if (!active) return@LaunchedEffect
        if (failed) {
            onUnavailable()
            return@LaunchedEffect
        }
        val file = MotionPhotoExtractor.extractVideo(context.applicationContext, photo)
        if (file == null) {
            failed = true
            onUnavailable()
        } else {
            videoFile = file
        }
    }

    DisposableEffect(photo.id) {
        onDispose {
            videoViews[0]?.stopPlayback()
            videoViews[0] = null
        }
    }

    val file = videoFile
    if (active && file != null) {
        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    setVideoPath(file.absolutePath)
                    setOnPreparedListener { mp ->
                        mp.isLooping = true
                        try {
                            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                        } catch (_: Throwable) {
                        }
                        start()
                    }
                    setOnErrorListener { _, _, _ ->
                        onUnavailable()
                        true
                    }
                    videoViews[0] = this
                }
            },
        )
    }
}
