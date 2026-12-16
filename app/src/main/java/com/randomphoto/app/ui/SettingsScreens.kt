package com.randomphoto.app.ui
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.randomphoto.app.R
@Composable
internal fun PageHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
            .padding(start = if (onBack != null) 8.dp else 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            RoundIconButton(R.drawable.ic_back, "返回", onBack, background = Color(0xFF18181A))
            Spacer(Modifier.width(8.dp))
        }
        Text(title, style = AppTextStyles.PageTitle, modifier = Modifier.weight(1f))
        actions()
    }
}
@Composable
private fun HeaderTextAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White))
    }
}
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(600), color = AppColors.TextMeta),
        modifier = Modifier.padding(bottom = 9.dp),
    )
}
@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenGroupSize: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val selectedCount = if (!settings.scopeConfigured) folders.size else folders.count { it.bucketId in settings.selectedFolders }
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader(title = "设置", onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp),
        ) {
            SectionLabel("浏览")
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                SettingsRow(R.drawable.ic_image, "每组张数", "${settings.groupSize} 张", onOpenGroupSize)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_folder, "文件夹", "$selectedCount / ${folders.size}", onOpenFolders)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_hand, "手势说明", onClick = onOpenGuide)
            }
            Spacer(Modifier.height(26.dp))
            SectionLabel("其他")
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                SettingsRow(R.drawable.ic_shield, "隐私", onClick = onOpenPrivacy)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_info, "关于", "流 1.1", onOpenAbout)
            }
        }
    }
}
@Composable
fun GroupSizeScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader(title = "每组张数", onBack = onBack)
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 4.dp)) {
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                listOf(10, 30, 50, 100).forEachIndexed { index, size ->
                    if (index > 0) HorizontalDivider(color = Color(0xFF1C1C1F), thickness = 1.dp)
                    val selected = settings.groupSize == size
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { vm.setGroupSize(size) })
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(22.dp).clip(CircleShape).border(1.5.dp, if (selected) Color.White else Color(0xFF55555B), CircleShape), Alignment.Center) {
                            if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White))
                        }
                        Spacer(Modifier.width(14.dp))
                        Text("$size 张", style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = Color.White))
                    }
                }
            }
        }
    }
}
@Composable
private fun SettingsRow(@DrawableRes iconRes: Int, title: String, value: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(7.dp)).background(AppColors.IconTile), contentAlignment = Alignment.Center) {
            Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = AppTextStyles.RowTitle, modifier = Modifier.weight(1f))
        if (value != null) {
            Text(value, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"))
        }
        Spacer(Modifier.width(6.dp))
        Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), tint = AppColors.TextMeta)
    }
}
@Composable
fun FoldersScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val allIds = remember(folders) { folders.map { it.bucketId }.toSet() }
    val selected = if (!settings.scopeConfigured) allIds else settings.selectedFolders
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader(
            title = "文件夹",
            onBack = onBack,
            actions = {
                if (selected.size < folders.size) HeaderTextAction("全选") { vm.setFolders(allIds) }
                if (selected.isNotEmpty() && folders.isNotEmpty()) HeaderTextAction("清空") { vm.setFolders(emptySet()) }
            },
        )
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp),
        ) {
            if (folders.isEmpty()) Text("相册里还没有照片", style = AppTextStyles.Secondary, modifier = Modifier.padding(20.dp))
            if (folders.isNotEmpty() && selected.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).padding(16.dp),
                ) {
                    Text("当前未选择任何文件夹，无法浏览照片。", style = AppTextStyles.Secondary)
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton("全选文件夹", onClick = { vm.setFolders(allIds) })
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                folders.forEach { folder ->
                    val checked = folder.bucketId in selected
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(RoundedCornerShape(8.dp))
                            .background(AppColors.Surface)
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { newValue ->
                                    val next = selected.toMutableSet()
                                    if (newValue) next.add(folder.bucketId) else next.remove(folder.bucketId)
                                    vm.setFolders(next)
                                },
                            )
                            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(50.dp).clip(RoundedCornerShape(5.dp)).background(AppColors.SurfaceElevated)) {
                            PhotoThumbnail(folder.cover, Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folder.name, style = AppTextStyles.RowTitle)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${folder.count} 张照片",
                                style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextMeta, fontFeatureSettings = "tnum"),
                            )
                        }
                        Box(
                            modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (checked) Color.White else Color.Transparent)
                                .border(1.5.dp, if (checked) Color.White else Color(0xFF505056), RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(15.dp), tint = Color(0xFF080808))
                        }
                    }
                }
            }
        }
    }
}
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader(title = "隐私", onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp),
        ) {
            Box(Modifier.size(62.dp).clip(RoundedCornerShape(16.dp)).background(AppColors.IconTileDark), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(29.dp), tint = Color.White)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "照片只在本机处理",
                style = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary),
            )
            Spacer(Modifier.height(10.dp))
            Text("照片只在本机读取，不会上传。", style = AppTextStyles.Secondary)
            Spacer(Modifier.height(22.dp))
            PrivacyHeading("会读取")
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                PrivacyRow(R.drawable.ic_image, "照片与文件夹", Color.White)
                HorizontalDivider(color = Color(0xFF1D1D20), thickness = 1.dp)
                PrivacyRow(R.drawable.ic_info, "拍摄时间、位置", Color.White)
            }
            Spacer(Modifier.height(24.dp))
            PrivacyHeading("不会申请")
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                PrivacyRow(R.drawable.ic_x, "网络访问权限", AppColors.TextSecondary)
            }
        }
    }
}
@Composable
private fun PrivacyHeading(text: String) {
    Text(
        text,
        style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), color = AppColors.TextSecondary),
        modifier = Modifier.padding(bottom = 7.dp),
    )
}
@Composable
private fun PrivacyRow(@DrawableRes iconRes: Int, label: String, tint: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = tint)
        Spacer(Modifier.width(11.dp))
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = AppColors.TextPrimary))
    }
}
@Composable
private fun AppLogo(size: Int = 60, iconSize: Int = 29) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(15.dp)).background(AppColors.IconTileDark), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(iconSize.dp), tint = Color.White)
    }
}
@Composable
fun AboutScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader(title = "关于", onBack = onBack)
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(top = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppLogo()
            Spacer(Modifier.height(20.dp))
            Text("流", style = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary))
            Spacer(Modifier.height(8.dp))
            Text(
                "版本 1.1",
                style = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"),
            )
            Spacer(Modifier.weight(1f))
            Text(
                "离线城市数据：GeoNames · CC BY 4.0",
                style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextMeta),
                modifier = Modifier.navigationBarsPadding().padding(bottom = 28.dp),
            )
        }
    }
}
@Composable
fun WelcomeScreen(onContinue: () -> Unit, onSkip: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(AppColors.Background).systemBarsPadding()
            .padding(start = 26.dp, end = 26.dp, top = 34.dp, bottom = 20.dp),
    ) {
        AppLogo()
        Spacer(Modifier.height(34.dp))
        Text("访问相册", style = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight(700), color = AppColors.TextPrimary))
        Spacer(Modifier.height(14.dp))
        Text("照片只在本机读取，不会上传。", style = TextStyle(fontSize = 16.sp, lineHeight = 25.sp, color = AppColors.TextSecondary))
        Spacer(Modifier.weight(1f))
        PrimaryButton("继续", onClick = onContinue)
        Spacer(Modifier.height(5.dp))
        MutedTextButton("暂不", onClick = onSkip, modifier = Modifier.fillMaxWidth())
    }
}
@Composable
fun DeniedScreen(onOpenSettings: () -> Unit, onRecheck: () -> Unit) {
    EmptyState(R.drawable.ic_lock, "没有相册权限", "请在系统设置中允许访问。") {
        PrimaryButton("去系统设置", onClick = onOpenSettings)
        MutedTextButton("重新检查", onClick = onRecheck)
    }
}
@Composable
fun GuideScreen(onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        GuideOverlay(pinned = true, onDismiss = onDismiss)
    }
}
