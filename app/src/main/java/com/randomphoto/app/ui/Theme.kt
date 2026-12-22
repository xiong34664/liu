package com.randomphoto.app.ui
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text

/** 设计 Token（依据 DESIGN.md）：黑白灰 + 一滴红（每屏最多一处）。 */
object NColors {
    val Void = Color(0xFF000000)
    val Tile = Color(0xFF181818)
    val Tile2 = Color(0xFF232323)
    val Rule = Color(0xFF2C2C2C)
    val Ink = Color(0xFFFFFFFF)
    val Ink2 = Color(0xFFB1B3B3)
    val Ink3 = Color(0xFF6F7070)
    val DotOff = Color(0xFF2A2A2A)
    val Red = Color(0xFFE5162F)
    val Paper = Color(0xFFF4F4F4)
    /** 纸面反白 widget 内的深色注释。 */
    val OnPaperMuted = Color(0xFF3C3C3C)
    /** 纸面点阵未点亮灯珠。 */
    val PaperDotOff = Color(0xFFD5D5D5)
}

/** 中文字号阶梯 10 / 13 / 16 / 22 / 30；正文 Regular，≥24 大标题 Light；禁止 Semibold/Bold。 */
object NType {
    val Display = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Light)
    val Title = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Normal)
    val Body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal)
    val Note = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    val Micro = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    /** 拉丁/数字等宽眉题：大写 + 字距 +0.1em；中文不套用。 */
    val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal, letterSpacing = 1.sp)
    val MonoNote = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 1.3.sp)
}

private val NColorScheme = darkColorScheme(
    primary = NColors.Ink, onPrimary = NColors.Void,
    background = NColors.Void, onBackground = NColors.Ink,
    surface = NColors.Tile, onSurface = NColors.Ink,
    surfaceVariant = NColors.Tile2, onSurfaceVariant = NColors.Ink2,
    outline = NColors.Rule, error = NColors.Red, onError = NColors.Ink,
)

@Composable fun RandomPhotoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NColorScheme, typography = Typography(), content = content)
}

/** 等宽眉题：仅传入大写拉丁/数字。 */
@Composable fun MonoLabel(text: String, modifier: Modifier = Modifier, color: Color = NColors.Ink3, style: TextStyle = NType.Mono) {
    Text(text.uppercase(), style = style.copy(color = color), modifier = modifier, maxLines = 1)
}

/** 括号编号 `( 1 )`：括号内留空格，字距不撑开。 */
@Composable fun BracketLabel(text: String, modifier: Modifier = Modifier, color: Color = NColors.Ink3) {
    Text("( $text )", style = NType.MonoNote.copy(color = color, letterSpacing = 0.5.sp), modifier = modifier, maxLines = 1)
}

@Composable fun RedDot(modifier: Modifier = Modifier, size: Dp = 6.dp) {
    Box(modifier.size(size).clip(CircleShape).background(NColors.Red))
}

@Composable fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(NColors.Rule))
}

/** 5×7 点阵字形：只含数字、×、→ 与少量标点；0 不带斜杠；. , : 只占 1 列。 */
private val DotGlyphs: Map<Char, List<String>> = mapOf(
    '0' to listOf("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
    '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
    '2' to listOf("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
    '3' to listOf("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
    '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
    '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
    '6' to listOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
    '7' to listOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
    '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
    '9' to listOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
    '×' to listOf("00000", "10001", "01010", "00100", "01010", "10001", "00000"),
    '→' to listOf("00000", "00100", "00010", "11111", "00010", "00100", "00000"),
    '.' to listOf("0", "0", "0", "0", "0", "0", "1"),
    ',' to listOf("0", "0", "0", "0", "0", "0", "1"),
    ':' to listOf("0", "0", "1", "0", "0", "1", "0"),
    ' ' to listOf("00", "00", "00", "00", "00", "00", "00"),
)

/** 代码绘制 5×7 LED 点阵；未点亮灯珠用 dot-off 画出，不依赖字体文件，不按 2×2 放大。 */
@Composable fun DotNumber(
    text: String, pitch: Dp = 6.dp, lit: Color = NColors.Ink, off: Color = NColors.DotOff,
    modifier: Modifier = Modifier, contentDescription: String? = null,
) {
    val glyphs = remember(text) { text.mapNotNull { ch -> DotGlyphs[ch]?.let { ch to it } } }
    if (glyphs.isEmpty()) return
    val p = pitch.coerceAtLeast(3.dp)
    val columns = glyphs.sumOf { (_, rows) -> rows.first().length } + (glyphs.size - 1)
    Canvas(modifier.size((p.value * columns).dp, (p.value * 7).dp).clearAndSetSemantics { this.contentDescription = contentDescription ?: text }) {
        val cell = size.width / columns
        val radius = cell * 0.32f
        var col = 0
        for ((ch, rows) in glyphs) {
            val w = rows.first().length
            val dim = ch == '×' || ch == '→'
            for (row in 0 until 7) {
                for (c in 0 until w) {
                    val center = Offset((col + c + 0.5f) * cell, (row + 0.5f) * cell)
                    if (rows[row][c] == '1') drawCircle(if (dim) NColors.Ink3 else lit, radius, center)
                    else drawCircle(off, radius, center)
                }
            }
            col += w + 1
        }
    }
}

/** 「空」= 全暗点阵圆盘 + 中心一颗 6dp 红点。 */
@Composable fun DotDisc(modifier: Modifier = Modifier, redSize: Dp = 6.dp) {
    Canvas(modifier.size(60.dp)) {
        val cols = 11
        val cell = size.width / cols
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.width / 2f - cell * 0.4f
        val r = cell * 0.24f
        for (row in 0 until cols) {
            for (col in 0 until cols) {
                val pos = Offset((col + 0.5f) * cell, (row + 0.5f) * cell)
                if ((pos - center).getDistance() <= maxR) drawCircle(NColors.DotOff, r, pos)
            }
        }
        drawCircle(NColors.Red, redSize.toPx() / 2f, center)
    }
}
