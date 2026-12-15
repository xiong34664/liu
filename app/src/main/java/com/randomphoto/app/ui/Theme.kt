package com.randomphoto.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AppColors {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF111111)
    val SurfaceElevated = Color(0xFF141416)
    val SurfaceSheet = Color(0xFF242426)
    val SurfaceDialog = Color(0xFF18181A)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB8B8BD)
    val TextMeta = Color(0xFF94949B)
    val TextPlace = Color(0xFFDEDEE1)
    val DeleteSignal = Color(0xFFFF625B)
    val Danger = Color(0xFFC93640)
    val IconTile = Color(0xFF202023)
    val IconTileDark = Color(0xFF171719)
    val Divider = Color(0xFF1C1C1F)
    val DividerStrong = Color(0xFF252528)
}

object AppTextStyles {
    val PageTitle = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary)
    val PhotoDate = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight(650), color = AppColors.TextPrimary)
    val SectionTitle = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight(650), color = AppColors.TextPrimary)
    val Body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight(400), color = AppColors.TextPrimary)
    val Control = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = AppColors.TextPrimary)
    val RowTitle = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight(580), color = AppColors.TextPrimary)
    val Meta = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(400), color = AppColors.TextMeta)
    val Secondary = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight(400), color = AppColors.TextSecondary)
    val SmallSecondary = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight(400), color = AppColors.TextPlace)
}

private val RandomPhotoColorScheme = darkColorScheme(
    primary = AppColors.TextPrimary,
    background = AppColors.Background,
    surface = AppColors.Surface,
    onPrimary = Color(0xFF080808),
    onBackground = AppColors.TextPrimary,
    onSurface = AppColors.TextPrimary,
)

@Composable
fun RandomPhotoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RandomPhotoColorScheme,
        typography = Typography(),
        content = content,
    )
}
