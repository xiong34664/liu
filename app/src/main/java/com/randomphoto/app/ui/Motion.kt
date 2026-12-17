package com.randomphoto.app.ui
import android.content.ContentResolver
import android.database.ContentObserver
import android.os.*
import android.provider.Settings
import android.view.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

object Motion {
    val EaseOut = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)
    val EaseInOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    val EaseFly = CubicBezierEasing(0.22f, 0.56f, 0.35f, 1f)
    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    const val PRESS_IN = 90; const val PRESS_OUT = 140; const val FAST = 120; const val TAB = 140
    const val FLY = 220; const val ZOOM = 220; const val SNAP = 260; const val REBOUND = 200; const val FLING = 250; const val ENTER = 260; const val RESTORE = 200
    const val TOAST_IN = 180; const val TOAST_OUT = 140; const val CHROME_IN = 160; const val CHROME_OUT = 140; const val NEXT_GROUP_IN = 180
    const val LIVE_IN = 120; const val LIVE_OUT = 100; const val IMG_IN = 160; const val SUMMARY_IN = 220; const val SHEET_IN = 260; const val SHEET_OUT = 180
    const val PAGE_IN = 180; const val PAGE_OUT = 120; const val GUIDE_IN = 200; const val GUIDE_OUT = 160
}
private fun readReducedMotion(cr: ContentResolver): Boolean = runCatching { Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
/** 系统"移除动画"/动画时长缩放 0 时，自绘动画只保留淡入淡出或直接就位；跟随设置实时变化。 */
@Composable fun rememberReducedMotion(): Boolean {
    val cr = LocalContext.current.contentResolver
    val enabled = remember(cr) { mutableStateOf(readReducedMotion(cr)) }
    DisposableEffect(cr) {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) { enabled.value = readReducedMotion(cr) } }
        cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs)
        onDispose { cr.unregisterContentObserver(obs) }
    }
    return enabled.value
}
/** 触觉入口：不带 FLAG_IGNORE_GLOBAL_SETTING，跟随系统触感开关。 */
fun View.tick(constant: Int) { runCatching { performHapticFeedback(constant) } }
fun View.confirmTick() = tick(HapticFeedbackConstants.CONFIRM)
fun View.lightTick() = tick(HapticFeedbackConstants.CLOCK_TICK)
fun View.lightTickLater(): () -> Unit = { post { lightTick() } }
/** 按压态：按下 90ms 缩到 pressedScale，抬起 140ms 回 1；不改布局尺寸。 */
fun Modifier.pressScale(source: InteractionSource, pressedScale: Float = 0.94f): Modifier = composed {
    val pressed by source.collectIsPressedAsState(); val scale = animateFloatAsState(if (pressed) pressedScale else 1f, tween(if (pressed) Motion.PRESS_IN else Motion.PRESS_OUT, easing = Motion.EaseOut), label = "press")
    graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}
@Composable fun pressColor(source: InteractionSource, normal: Color, pressed: Color = Color(0xFF19191B)): Color {
    val isPressed by source.collectIsPressedAsState()
    return animateColorAsState(if (isPressed) pressed else normal, tween(if (isPressed) Motion.PRESS_IN else Motion.PRESS_OUT, easing = Motion.EaseOut), label = "pressColor").value
}
