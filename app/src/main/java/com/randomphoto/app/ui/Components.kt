package com.randomphoto.app.ui
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomphoto.app.R
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.addressLabel
import com.randomphoto.app.data.contentUri
import com.randomphoto.app.data.effectiveTimeMs
import com.randomphoto.app.data.fullPath
import com.randomphoto.app.domain.PhotoFormat
import com.randomphoto.app.domain.TimeRules
import kotlinx.coroutines.delay
@Composable
fun RoundIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = AppColors.Surface,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    tint: Color = Color.White,
) {
    Box(modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onClick), Alignment.Center) {
        Icon(painterResource(iconRes), contentDescription, Modifier.size(iconSize), tint = tint)
    }
}
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        modifier.fillMaxWidth().height(54.dp).alpha(if (enabled) 1f else 0.36f).clip(CircleShape)
            .background(if (danger) AppColors.Danger else AppColors.TextPrimary).clickable(enabled = enabled, onClick = onClick),
        Alignment.Center,
    ) { Text(text, style = AppTextStyles.Control, color = if (danger) Color.White else Color(0xFF080808)) }
}
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 132.dp).clip(CircleShape).background(Color(0xFF1A1A1C))
            .clickable(onClick = onClick).padding(horizontal = 20.dp),
        Alignment.Center,
    ) { Text(text, style = AppTextStyles.Control.copy(fontSize = 14.sp)) }
}
@Composable
fun MutedTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 112.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 18.dp),
        Alignment.Center,
    ) { Text(text, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White)) }
}
@Composable
fun EmptyState(
    @DrawableRes iconRes: Int,
    title: String,
    description: String? = null,
    actions: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().background(AppColors.Background)
            .systemBarsPadding().padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 310.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(74.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF151517)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(iconRes), null, Modifier.size(31.dp), tint = Color.White)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                title,
                style = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary),
                textAlign = TextAlign.Center,
            )
            if (description != null) {
                Spacer(Modifier.height(10.dp))
                Text(description, style = AppTextStyles.Secondary, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = actions,
            )
        }
    }
}
/** 首次手势引导 / 设置中重播；非固定模式 3 秒自动收起。 */
@Composable
fun GuideOverlay(pinned: Boolean, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    LaunchedEffect(pinned) {
        if (!pinned) {
            delay(3000)
            onDismiss()
        }
    }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xC2000000))
            .clickable(interactionSource = interaction, indication = null) { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 26.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(modifier = Modifier.size(width = 290.dp, height = 310.dp)) {
                Box(
                    modifier = Modifier.align(Alignment.Center).size(118.dp, 176.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0xFF0C0C0D))
                        .border(1.dp, Color(0xFF4A4A4F), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_image), null, Modifier.size(34.dp), tint = Color(0xFF8B8B90))
                }
                GuideAxis(R.drawable.ic_arrow_up, "下一张", Color.White, Modifier.align(Alignment.TopCenter))
                GuideAxis(R.drawable.ic_arrow_down, "上一张", Color.White, Modifier.align(Alignment.BottomCenter))
                GuideAxis(R.drawable.ic_arrow_left, "待删除", AppColors.DeleteSignal, Modifier.align(Alignment.CenterStart))
                GuideAxis(R.drawable.ic_arrow_right, "待删除", AppColors.DeleteSignal, Modifier.align(Alignment.CenterEnd))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "上下切换，左右待删除",
                style = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight(600), color = AppColors.TextPrimary),
                textAlign = TextAlign.Center,
            )
        }
    }
}
@Composable
private fun GuideAxis(@DrawableRes iconRes: Int, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(painterResource(iconRes), null, Modifier.size(22.dp), tint = color)
        Text(label, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight(650), color = color))
    }
}
@Composable
fun ToastBar(toast: ToastState, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(8.dp)).background(AppColors.SurfaceSheet)
            .padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            toast.message,
            style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(550), color = AppColors.TextPrimary),
            modifier = Modifier.weight(1f).padding(vertical = 14.dp),
        )
        if (toast.actionLabel != null) {
            Box(
                modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onAction).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    toast.actionLabel,
                    style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White),
                )
            }
        }
    }
}
private val galleryPackages = listOf(
    "com.miui.gallery", "com.google.android.apps.photos", "com.android.gallery3d",
    "com.sec.android.gallery3d", "com.samsung.android.gallery3d", "com.coloros.gallery3d",
    "com.oplus.gallery", "com.vivo.gallery", "com.iqoo.gallery", "com.huawei.photos",
    "com.hihonor.photos", "com.oneplus.gallery", "com.motorola.gallery",
)
private val fileManagerPackages = listOf(
    "com.google.android.documentsui", "com.android.documentsui", "com.android.fileexplorer",
    "com.miui.fileexplorer", "com.sec.android.app.myfiles",
)
/** 在系统应用中选择明确的处理组件，绕过包含第三方 App 的「打开方式」选择框。 */
private fun resolveSystemComponent(
    context: Context,
    intent: Intent,
    preferredPackages: List<String>,
): ComponentName? {
    val matches = context.packageManager.queryIntentActivities(intent, 0)
    for (pkg in preferredPackages) {
        val match = matches.firstOrNull { it.activityInfo.packageName == pkg } ?: continue
        return ComponentName(match.activityInfo.packageName, match.activityInfo.name)
    }
    return null
}
fun openWithGallery(context: Context, photo: PhotoEntity): Boolean {
    return try {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(photo.contentUri, photo.mime ?: "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val component = resolveSystemComponent(context, intent, galleryPackages) ?: return false
        context.startActivity(Intent(intent).setComponent(component))
        true
    } catch (_: Exception) {
        false
    }
}
fun openWithFolder(context: Context, photo: PhotoEntity): Boolean {
    val rel = photo.relativePath.trim().trim('/').trimEnd('/')
    if (rel.isEmpty()) return false
    return try {
        val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val component = resolveSystemComponent(context, intent, fileManagerPackages) ?: return false
        context.startActivity(Intent(intent).setComponent(component))
        true
    } catch (_: Exception) {
        false
    }
}
@Composable
fun PhotoInfoSheet(
    photo: PhotoEntity,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var showPathChooser by remember(photo.id) { mutableStateOf(false) }
    BackHandler { if (showPathChooser) showPathChooser = false else onDismiss() }
    val timeText = TimeRules.formatDateTime(photo.effectiveTimeMs).ifEmpty { "未记录" }
    val address = photo.addressLabel ?: "未记录"
    val fileInfo = PhotoFormat.formatFileInfo(
        photo.width, photo.height, photo.size, photo.mime, photo.displayName, photo.isUltraHdr, photo.isMotionPhoto,
    )
    val camera = PhotoFormat.formatCameraParams(
        photo.focalLengthMm, photo.aperture, photo.exposureTimeSec, photo.iso,
    ) ?: "未记录拍摄参数"
    val fullPath = photo.fullPath
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val maxSheetHeight = maxHeight * 0.78f
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0x99000000))
                .clickable(interactionSource = scrimInteraction, indication = null) { onDismiss() },
        )
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxSheetHeight)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(AppColors.SurfaceElevated)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("信息", style = AppTextStyles.SectionTitle, modifier = Modifier.weight(1f))
                RoundIconButton(R.drawable.ic_x, "关闭", onDismiss, background = Color.Transparent)
            }
            HorizontalDivider(color = AppColors.DividerStrong, thickness = 1.dp)
            InfoDetailRow("时间", timeText)
            InfoDetailRow("地址", address)
            InfoDetailRow("文件信息", fileInfo)
            InfoDetailRow("拍摄参数", camera)
            HorizontalDivider(color = AppColors.DividerStrong, thickness = 1.dp)
            Column(modifier = Modifier.padding(vertical = 14.dp)) {
                Text(
                    "文件路径",
                    style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight(500), color = AppColors.TextMeta),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .semantics(mergeDescendants = true) { contentDescription = fullPath }
                        .clickable(role = Role.Button, onClickLabel = "打开文件位置") { showPathChooser = true },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        fullPath,
                        style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = AppColors.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        painterResource(R.drawable.ic_chevron),
                        null,
                        Modifier.size(20.dp),
                        tint = AppColors.TextSecondary,
                    )
                }
            }
        }
        if (showPathChooser) {
            val choiceScrim = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0x8F000000))
                    .clickable(interactionSource = choiceScrim, indication = null) { showPathChooser = false },
            )
            Column(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 14.dp, end = 14.dp, bottom = 18.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppColors.SurfaceSheet)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 10.dp),
            ) {
                Text(
                    "打开文件位置",
                    style = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight(650), color = Color.White),
                    modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 10.dp),
                )
                PathChoiceRow(R.drawable.ic_image, "相册") {
                    showPathChooser = false
                    val ok = openWithGallery(context, photo)
                    onDismiss()
                    if (!ok) onMessage("无法打开照片")
                }
                HorizontalDivider(color = Color(0xFF343438), thickness = 1.dp)
                PathChoiceRow(R.drawable.ic_folder, "文件夹") {
                    showPathChooser = false
                    val ok = openWithFolder(context, photo)
                    onDismiss()
                    if (!ok) onMessage("无法打开文件夹")
                }
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { showPathChooser = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = AppColors.TextSecondary))
                }
            }
        }
    }
}
@Composable
private fun InfoDetailRow(label: String, value: String) {
    HorizontalDivider(color = AppColors.DividerStrong, thickness = 1.dp)
    Column(modifier = Modifier.padding(vertical = 14.dp)) {
        Text(
            label,
            style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight(500), color = AppColors.TextMeta),
        )
        Spacer(Modifier.height(4.dp))
        Text(value, style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = AppColors.TextPrimary))
    }
}
@Composable
private fun PathChoiceRow(@DrawableRes iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), null, Modifier.size(21.dp), tint = Color.White)
        Spacer(Modifier.width(13.dp))
        Text(
            label,
            style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(550), color = Color.White),
        )
    }
}
