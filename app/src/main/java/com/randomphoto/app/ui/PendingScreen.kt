package com.randomphoto.app.ui

import android.app.Activity
import android.content.ContentUris
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomphoto.app.R
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.addressLabel
import com.randomphoto.app.data.contentUri
import com.randomphoto.app.data.effectiveTimeMs
import com.randomphoto.app.domain.TimeRules

@Composable
fun PendingScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onContinueBrowse: () -> Unit,
) {
    val context = LocalContext.current
    val pendingPhotos by vm.pendingPhotos.collectAsState()
    val toast by vm.toast.collectAsState()
    val items = pendingPhotos

    var viewerId by remember { mutableStateOf<Long?>(null) }
    var confirmOpen by remember { mutableStateOf(false) }
    var pendingRequest by remember { mutableStateOf<List<Long>?>(null) }
    var currentBatchIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var remainingIds by remember { mutableStateOf<List<Long>>(emptyList()) }

    val viewing = viewerId?.let { id -> items.firstOrNull { it.id == id } }
    LaunchedEffect(viewerId, items) {
        if (viewerId != null && viewing == null) {
            viewerId = null
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val batch = currentBatchIds
        currentBatchIds = emptyList()
        if (result.resultCode == Activity.RESULT_OK) {
            val remaining = remainingIds
            remainingIds = emptyList()
            vm.onTrashBatchSucceeded(batch, allDone = remaining.isEmpty())
            if (remaining.isNotEmpty()) {
                pendingRequest = remaining
            }
        } else {
            // 取消或失败：保留 pending_delete 数据
            remainingIds = emptyList()
            vm.onTrashFailed(showFailure = false)
        }
    }

    LaunchedEffect(pendingRequest) {
        val requestIds = pendingRequest ?: return@LaunchedEffect
        pendingRequest = null
        val batch = requestIds.take(MAX_TRASH_BATCH)
        val rest = requestIds.drop(MAX_TRASH_BATCH)
        currentBatchIds = batch
        remainingIds = rest
        try {
            val uris = batch.map { id ->
                ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            }
            val pendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris, true)
            launcher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
        } catch (_: Exception) {
            currentBatchIds = emptyList()
            remainingIds = emptyList()
            vm.onTrashFailed(showFailure = true)
        }
    }

    BackHandler {
        when {
            viewerId != null -> viewerId = null
            confirmOpen -> confirmOpen = false
            else -> onBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        if (viewing != null) {
            val index = items.indexOfFirst { it.id == viewing.id }.coerceAtLeast(0)
            val meta = pendingPhotos
            PendingPhotoViewer(
                photo = viewing,
                index = index,
                total = meta.size,
                onBack = { viewerId = null },
                onRestore = {
                    vm.restorePending(viewing.id)
                    viewerId = null
                },
                onMessage = { vm.showMessage(it) },
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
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
                    Text(text = "待删除", style = AppTextStyles.PageTitle)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = items.size.toString(),
                        style = TextStyle(
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight(500),
                            color = AppColors.TextMeta,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }

                if (items.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        EmptyState(
                            iconRes = R.drawable.ic_archive,
                            title = "待删除区是空的",
                        ) {
                            PrimaryButton(text = "继续浏览", onClick = onContinueBrowse)
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 100.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(items, key = { it.id }) { photo ->
                            val dateLabel = TimeRules.formatDate(photo.effectiveTimeMs)
                            Box(
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(AppColors.SurfaceElevated)
                                    .semantics { contentDescription = "查看 ${dateLabel} 的照片" }
                                    .clickable { viewerId = photo.id },
                            ) {
                                PhotoThumbnail(photo = photo, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }

            if (items.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(AppColors.Background)
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                ) {
                    PrimaryButton(
                        text = "确认删除 ${items.size} 张",
                        onClick = { confirmOpen = true },
                        danger = true,
                    )
                }
            }
        }

        if (confirmOpen && items.isNotEmpty()) {
            val scrimInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB8000000))
                    .clickable(interactionSource = scrimInteraction, indication = null) { confirmOpen = false },
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(AppColors.Surface)
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 26.dp),
            ) {
                Text(
                    text = "删除 ${items.size} 张照片？",
                    style = TextStyle(
                        fontSize = 23.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight(680),
                        color = AppColors.TextPrimary,
                    ),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "会移到系统「最近删除」，30 天内可恢复。",
                    style = AppTextStyles.Secondary,
                )
                Spacer(Modifier.height(22.dp))
                PrimaryButton(
                    text = "确认删除",
                    danger = true,
                    onClick = {
                        confirmOpen = false
                        pendingRequest = items.map { it.id }
                    },
                )
                Spacer(Modifier.height(5.dp))
                MutedTextButton(
                    text = "取消",
                    onClick = { confirmOpen = false },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val currentToast = toast
        if (currentToast != null) {
            ToastBar(
                toast = currentToast,
                onAction = { vm.undoLastMark() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (viewing != null) 88.dp else if (items.isNotEmpty() && viewerId == null) 92.dp else 22.dp),
            )
        }
    }
}

@Composable
private fun PendingPhotoViewer(
    photo: PhotoEntity,
    index: Int,
    total: Int,
    onBack: () -> Unit,
    onRestore: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }
    var showInfo by remember(photo.id) { mutableStateOf(false) }
    BackHandler(enabled = showInfo) { showInfo = false }
    val address = photo.addressLabel
    val photoDescription = buildString {
        append("照片")
        val time = TimeRules.formatDateTime(photo.effectiveTimeMs)
        if (time.isNotEmpty()) append("，").append(time)
        if (address != null) append("，").append(address)
    }

    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        PhotoImageView(
            photo = photo,
            widthPx = screenWidthPx,
            heightPx = screenHeightPx,
            modifier = Modifier.fillMaxSize(),
            contentDescription = photoDescription,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xA6000000),
                        0.24f to Color.Transparent,
                        0.62f to Color.Transparent,
                        1f to Color(0xD1000000),
                    )
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                iconRes = R.drawable.ic_back,
                contentDescription = "返回待删除区",
                onClick = onBack,
                background = Color(0xFF18181A),
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = "${index + 1} / $total",
                    style = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight(650),
                        color = Color.White,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
            RoundIconButton(
                iconRes = R.drawable.ic_info,
                contentDescription = "照片信息",
                onClick = { showInfo = true },
                background = Color(0xFF18181A),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 110.dp),
        ) {
            Text(
                text = TimeRules.formatDate(photo.effectiveTimeMs),
                style = AppTextStyles.PhotoDate.copy(fontFeatureSettings = "tnum"),
            )
            if (address != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = address,
                    style = AppTextStyles.SmallSecondary,
                    maxLines = 1,
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 22.dp),
        ) {
            PrimaryButton(text = "移出待删除", onClick = onRestore)
        }
        if (showInfo) {
            PhotoInfoSheet(
                photo = photo,
                onDismiss = { showInfo = false },
                onMessage = onMessage,
            )
        }
    }
}

private const val MAX_TRASH_BATCH = 500
