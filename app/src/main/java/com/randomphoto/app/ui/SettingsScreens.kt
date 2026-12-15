package com.randomphoto.app.ui

import androidx.annotation.DrawableRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomphoto.app.R
import com.randomphoto.app.data.InfoField
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.effectiveTimeMs

@Composable
private fun PageHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = if (onBack != null) 8.dp else 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            RoundIconButton(
                iconRes = R.drawable.ic_back,
                contentDescription = "返回",
                onClick = onBack,
                background = Color(0xFF18181A),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(text = title, style = AppTextStyles.PageTitle, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
private fun HeaderTextAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White),
        )
    }
}

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenInfo: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val photos by vm.photos.collectAsState()
    val totalFolders = remember(photos) { photos.map { it.bucketId }.distinct().size }
    val selectedCount = if (!settings.scopeConfigured) {
        totalFolders
    } else {
        photos.map { it.bucketId }.distinct().count { it in settings.selectedFolders }
    }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        PageHeader(title = "设置", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp),
        ) {
            Text(
                text = "浏览",
                style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(600), color = AppColors.TextMeta),
                modifier = Modifier.padding(bottom = 9.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppColors.Surface),
            ) {
                SettingsRow(
                    iconRes = R.drawable.ic_folder,
                    title = "文件夹",
                    value = "$selectedCount / $totalFolders",
                    onClick = onOpenFolders,
                )
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(
                    iconRes = R.drawable.ic_info,
                    title = "图片信息",
                    value = "${settings.info.enabledCount} / 5",
                    onClick = onOpenInfo,
                )
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(
                    iconRes = R.drawable.ic_hand,
                    title = "手势",
                    onClick = onOpenGuide,
                )
            }

            Spacer(Modifier.height(26.dp))
            Text(
                text = "其他",
                style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(600), color = AppColors.TextMeta),
                modifier = Modifier.padding(bottom = 9.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppColors.Surface),
            ) {
                SettingsRow(
                    iconRes = R.drawable.ic_shield,
                    title = "隐私",
                    onClick = onOpenPrivacy,
                )
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(
                    iconRes = R.drawable.ic_info,
                    title = "版本",
                    value = "0.3.0",
                    onClick = onOpenAbout,
                )
            }
        }
    }
}

@Composable
private fun SettingsRow(
    @DrawableRes iconRes: Int,
    title: String,
    value: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(AppColors.IconTile),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(text = title, style = AppTextStyles.RowTitle, modifier = Modifier.weight(1f))
        if (value != null) {
            Text(
                text = value,
                style = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = AppColors.TextSecondary,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = AppColors.TextMeta,
            modifier = Modifier.size(18.dp),
        )
    }
}

private data class FolderItem(
    val bucketId: String,
    val name: String,
    val count: Int,
    val cover: PhotoEntity,
)

@Composable
fun FoldersScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val photos by vm.photos.collectAsState()
    val folders = remember(photos) {
        photos.groupBy { it.bucketId }
            .map { (id, list) ->
                val cover = list.maxByOrNull { it.effectiveTimeMs } ?: list.first()
                FolderItem(
                    bucketId = id,
                    name = list.first().folder,
                    count = list.size,
                    cover = cover,
                )
            }
            .sortedWith(compareByDescending<FolderItem> { it.count }.thenBy { it.name })
    }
    val allIds = remember(folders) { folders.map { it.bucketId }.toSet() }
    val selected = if (!settings.scopeConfigured) allIds else settings.selectedFolders
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        PageHeader(
            title = "文件夹",
            onBack = onBack,
            actions = {
                if (selected.size < folders.size) {
                    HeaderTextAction(label = "全选", onClick = { vm.setFolders(allIds) })
                }
                if (selected.isNotEmpty() && folders.isNotEmpty()) {
                    HeaderTextAction(label = "清空", onClick = { vm.setFolders(emptySet()) })
                }
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp),
        ) {
            if (folders.isEmpty()) {
                Text(
                    text = "相册里还没有照片",
                    style = AppTextStyles.Secondary,
                    modifier = Modifier.padding(20.dp),
                )
            }
            if (folders.isNotEmpty() && selected.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AppColors.Surface)
                        .padding(16.dp),
                ) {
                    Text(
                        text = "当前未选择任何文件夹，无法浏览照片。",
                        style = AppTextStyles.Secondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton(text = "全选文件夹", onClick = { vm.setFolders(allIds) })
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                folders.forEach { folder ->
                    val checked = folder.bucketId in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 68.dp)
                            .clip(RoundedCornerShape(8.dp))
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
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(AppColors.SurfaceElevated),
                        ) {
                            PhotoThumbnail(photo = folder.cover, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = folder.name, style = AppTextStyles.RowTitle)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "${folder.count} 张照片",
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = AppColors.TextMeta,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (checked) Color.White else Color.Transparent)
                                .border(
                                    width = 1.5.dp,
                                    color = if (checked) Color.White else Color(0xFF505056),
                                    shape = RoundedCornerShape(6.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = Color(0xFF080808),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InfoSettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val settings by vm.settings.collectAsState()
    val options = listOf(
        InfoField.TIME to "时间",
        InfoField.ADDRESS to "地址",
        InfoField.FILE to "文件信息",
        InfoField.CAMERA to "拍摄参数",
        InfoField.PATH to "文件路径",
    )
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        PageHeader(title = "图片信息", onBack = onBack)
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(AppColors.Surface),
        ) {
            options.forEachIndexed { index, (field, label) ->
                if (index > 0) {
                    HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                }
                val checked = settings.info.isEnabled(field)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .toggleable(
                            value = checked,
                            role = Role.Switch,
                            onValueChange = { vm.toggleInfoField(field, it) },
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = label, style = AppTextStyles.RowTitle, modifier = Modifier.weight(1f))
                    AppToggle(checked = checked)
                }
            }
        }
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        PageHeader(title = "隐私", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppColors.IconTileDark),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_shield),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(29.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "照片只在本机处理",
                style = TextStyle(
                    fontSize = 25.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight(680),
                    color = AppColors.TextPrimary,
                ),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "照片只在本机读取，不会上传。",
                style = AppTextStyles.Secondary,
            )
            Spacer(Modifier.height(22.dp))
            Text(
                text = "会读取",
                style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), color = AppColors.TextSecondary),
                modifier = Modifier.padding(bottom = 7.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppColors.Surface),
            ) {
                PrivacyRow(iconRes = R.drawable.ic_image, label = "照片与文件夹", tint = Color.White)
                HorizontalDivider(color = Color(0xFF1D1D20), thickness = 1.dp)
                PrivacyRow(iconRes = R.drawable.ic_info, label = "拍摄时间、位置", tint = Color.White)
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = "不会申请",
                style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), color = AppColors.TextSecondary),
                modifier = Modifier.padding(bottom = 7.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AppColors.Surface),
            ) {
                PrivacyRow(iconRes = R.drawable.ic_x, label = "网络访问权限", tint = AppColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun PrivacyRow(
    @DrawableRes iconRes: Int,
    label: String,
    tint: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(11.dp))
        Text(
            text = label,
            style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = AppColors.TextPrimary),
        )
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        PageHeader(title = "关于", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .padding(top = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(AppColors.IconTileDark),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_image),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(29.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "随机照片",
                style = TextStyle(
                    fontSize = 25.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight(680),
                    color = AppColors.TextPrimary,
                ),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "版本 0.3.0",
                style = TextStyle(
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    color = AppColors.TextSecondary,
                    fontFeatureSettings = "tnum",
                ),
            )
        }
    }
}

@Composable
fun GroupsPlaceholderScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                iconRes = R.drawable.ic_back,
                contentDescription = "返回",
                onClick = onBack,
                background = Color(0xFF18181A),
            )
            Spacer(Modifier.width(8.dp))
            Text(text = "回忆组", style = AppTextStyles.PageTitle, modifier = Modifier.weight(1f))
            RoundIconButton(
                iconRes = R.drawable.ic_settings,
                contentDescription = "设置",
                onClick = onOpenSettings,
                background = Color(0xFF18181A),
            )
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "整理中", style = AppTextStyles.Secondary)
        }
    }
}

@Composable
fun WelcomeScreen(
    onContinue: () -> Unit,
    onSkip: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background)
            .systemBarsPadding()
            .padding(start = 26.dp, end = 26.dp, top = 34.dp, bottom = 20.dp),
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(AppColors.IconTileDark),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_image),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(29.dp),
            )
        }
        Spacer(Modifier.height(34.dp))
        Text(
            text = "访问相册",
            style = TextStyle(
                fontSize = 30.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight(700),
                color = AppColors.TextPrimary,
            ),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "照片只在本机读取，不会上传。",
            style = TextStyle(fontSize = 16.sp, lineHeight = 25.sp, color = AppColors.TextSecondary),
        )
        Spacer(Modifier.weight(1f))
        PrimaryButton(text = "继续", onClick = onContinue)
        Spacer(Modifier.height(5.dp))
        MutedTextButton(text = "暂不", onClick = onSkip, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun DeniedScreen(
    onOpenSettings: () -> Unit,
    onRecheck: () -> Unit,
) {
    EmptyState(
        iconRes = R.drawable.ic_lock,
        title = "没有相册权限",
        description = "请在系统设置中允许访问。",
    ) {
        PrimaryButton(text = "去系统设置", onClick = onOpenSettings)
        MutedTextButton(text = "重新检查", onClick = onRecheck)
    }
}

@Composable
fun GuideScreen(onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        GuideOverlay(pinned = true, onDismiss = onDismiss)
    }
}
