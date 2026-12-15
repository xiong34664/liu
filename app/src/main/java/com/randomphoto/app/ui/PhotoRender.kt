package com.randomphoto.app.ui
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.widget.VideoView
import androidx.compose.foundation.Image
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.randomphoto.app.data.MotionPhotoExtractor
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.PhotoHdrDecoder
import com.randomphoto.app.data.PhotoImageSupport
import com.randomphoto.app.data.contentUri
/** 全屏照片渲染层：HDR 候选走 ImageDecoder+Gainmap，失败自动降级 Coil SDR；默认 Contain 完整显示。 */
@Composable
fun PhotoImageView(
    photo: PhotoEntity,
    widthPx: Int,
    heightPx: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    contentDescription: String? = null,
    onImageSize: ((IntSize) -> Unit)? = null,
) {
    val context = LocalContext.current
    var hdrFailed by remember(photo.id, photo.dateModifiedMs) { mutableStateOf(false) }
    if (PhotoHdrDecoder.isHdrCandidate(photo) && !hdrFailed) {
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
    val request = remember(photo.id, photo.dateModifiedMs, widthPx, heightPx) {
        PhotoImageSupport.request(context, photo, widthPx, heightPx)
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        onState = { state ->
            if (state is AsyncImagePainter.State.Success) {
                val d = state.result.drawable
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                    onImageSize?.invoke(IntSize(d.intrinsicWidth, d.intrinsicHeight))
                }
            }
        },
    )
}
/** 缩略图（待删除区 / 文件夹封面）。 */
@Composable
fun PhotoThumbnail(photo: PhotoEntity, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(photo.id, photo.dateModifiedMs) {
        ImageRequest.Builder(context).data(photo.contentUri).size(400, 400).crossfade(false).build()
    }
    AsyncImage(request, null, modifier, contentScale = ContentScale.Crop)
}
/** LIVE（Motion Photo）长按原地播放：只在长按期间进入组合，松手即停止并释放播放器。 */
@Composable
fun LivePhotoPlayback(photo: PhotoEntity, modifier: Modifier = Modifier, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    var videoFile by remember(photo.id) { mutableStateOf<java.io.File?>(null) }
    var released by remember(photo.id) { mutableStateOf(false) }
    val viewRef = remember(photo.id) { arrayOfNulls<VideoView>(1) }
    LaunchedEffect(photo.id) {
        val file = MotionPhotoExtractor.extractVideo(context.applicationContext, photo)
        if (file == null) onUnavailable() else videoFile = file
    }
    DisposableEffect(photo.id) {
        onDispose {
            released = true
            viewRef[0]?.stopPlayback()
            viewRef[0] = null
        }
    }
    videoFile?.let { file ->
        AndroidView(modifier = modifier, factory = { ctx ->
            VideoView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setVideoPath(file.absolutePath)
                setOnPreparedListener { mp ->
                    if (released) return@setOnPreparedListener
                    mp.isLooping = true
                    try { mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING) } catch (_: Throwable) {}
                    start()
                }
                setOnErrorListener { _, _, _ -> onUnavailable(); true }
                viewRef[0] = this
            }
        })
    }
}
