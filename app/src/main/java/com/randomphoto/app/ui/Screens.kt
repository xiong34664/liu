package com.randomphoto.app.ui
import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.*
import androidx.activity.compose.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.hypot
import com.randomphoto.app.R
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
private enum class AccessLevel { NONE, PARTIAL, FULL }
private enum class Screen { HOME, GROUP_VIEWER, PENDING, SETTINGS, GROUP_SIZE, FOLDERS, PRIVACY, ABOUT, GUIDE, SIMILAR_PHOTOS, SIMILAR_GROUPS }
private enum class HomeMode { ROVING, GROUPS }
@Composable fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val reduced = rememberReducedMotion()
    val settings by vm.settings.collectAsState()
    val settingsLoaded by vm.settingsLoaded.collectAsState()
    var access by remember { mutableStateOf(checkAccess(context)) }
    var lastSyncAt by remember { mutableStateOf(0L) }
    fun syncFromPermission() {
        val newAccess = checkAccess(context); access = newAccess
        val now = System.currentTimeMillis()
        if (newAccess != AccessLevel.NONE && now - lastSyncAt < 500L) return
        lastSyncAt = now
        if (newAccess != AccessLevel.NONE) vm.onPermissionGranted(hasLocationPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { syncFromPermission() }
    fun requestPermissions() = permissionLauncher.launch(requiredPermissions())
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) syncFromPermission() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    when {
        !settingsLoaded -> Box(Modifier.fillMaxSize().background(NColors.Void))
        !settings.welcomeDone -> WelcomeScreen({ vm.markWelcomeDone(); requestPermissions() }, { vm.markWelcomeDone() })
        access == AccessLevel.NONE -> DeniedScreen( onOpenSettings = {
                try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) } catch (_: Exception) {}
            }, onRecheck = { if (checkAccess(context) == AccessLevel.NONE) requestPermissions() else syncFromPermission() }, )
        else -> {
            val backStack = remember { mutableStateListOf(Screen.HOME) }
            var homeMode by remember { mutableStateOf(HomeMode.ROVING) }
            val tabEntry = remember { TabEntryState() }
            val groupsListState = rememberLazyListState()
            val similarGridState = rememberLazyGridState()
            var groupsQuery by remember { mutableStateOf("") }
            fun push(screen: Screen) { backStack.add(screen) }
            fun pop() { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
            val shift = with(LocalDensity.current) { 8.dp.roundToPx() }
            AnimatedContent(targetState = backStack.last(),
                transitionSpec = {
                    val enteringGuide = targetState == Screen.GUIDE; val leavingGuide = initialState == Screen.GUIDE
                    val enterT = tween<Float>(if (reduced) Motion.FAST else Motion.PAGE_IN, easing = Motion.EaseOut)
                    val enter = if (enteringGuide) EnterTransition.None else fadeIn(enterT) + slideInVertically(tween(if (reduced) Motion.FAST else Motion.PAGE_IN, easing = Motion.EaseOut)) { if (reduced) 0 else shift }
                    val exitMs = if (reduced) Motion.FAST else if (leavingGuide) Motion.GUIDE_OUT else Motion.PAGE_OUT
                    (enter togetherWith fadeOut(tween(exitMs, easing = Motion.EaseIn))) using SizeTransform(clip = false)
                }, label = "page") { current ->
                when (current) {
                    Screen.HOME, Screen.GROUP_VIEWER -> {
                        val inGroup = current == Screen.GROUP_VIEWER
                        val prevScreen = backStack.getOrNull(backStack.lastIndex - 1)
                        val groupBackLabel = when {
                            inGroup && prevScreen == Screen.SIMILAR_PHOTOS -> "返回相似照片"
                            inGroup && prevScreen == Screen.SIMILAR_GROUPS -> "返回相似组"
                            else -> "返回拾忆"
                        }
                        Crossfade(targetState = homeMode, animationSpec = tween(if (reduced) Motion.FAST else 150, easing = Motion.EaseInOut), label = "homeMode") { mode ->
                            if (!inGroup && mode == HomeMode.GROUPS) {
                                GroupsScreen(vm, groupsListState, groupsQuery, { groupsQuery = it }, { tabEntry.animateNext = true; homeMode = HomeMode.ROVING }, { push(Screen.SETTINGS) }, { push(Screen.PENDING) }, tabEntry) { title, photoIds ->
                                    vm.openGroup(title, photoIds); push(Screen.GROUP_VIEWER)
                                }
                            } else {
                                ViewerScreen( vm, access == AccessLevel.PARTIAL, { requestPermissions() }, { tabEntry.animateNext = true; homeMode = HomeMode.GROUPS },
                                    { push(Screen.PENDING) }, { push(Screen.FOLDERS) }, { push(Screen.SETTINGS) }, { syncFromPermission() },
                                    current == Screen.HOME && !settings.guideSeen, { vm.markGuideSeen() }, inGroup, if (inGroup) ({ vm.closeGroup(); pop() }) else null, groupBackLabel, tabEntry, )
                            }
                        }
                    }
                    Screen.PENDING -> PendingScreen(vm, { pop() }, { vm.closeGroup(); homeMode = HomeMode.ROVING; backStack.clear(); backStack.add(Screen.HOME) })
                    Screen.SETTINGS -> SettingsScreen( vm, { pop() }, { push(Screen.GROUP_SIZE) }, { push(Screen.FOLDERS) }, { push(Screen.GUIDE) }, { push(Screen.PRIVACY) }, { push(Screen.ABOUT) }, { push(Screen.SIMILAR_PHOTOS) }, )
                    Screen.SIMILAR_PHOTOS -> SimilarPhotosScreen(vm, { pop() }, { title, photoIds -> vm.openGroup(title, photoIds); push(Screen.GROUP_VIEWER) }, { push(Screen.SIMILAR_GROUPS) })
                    Screen.SIMILAR_GROUPS -> SimilarGroupsScreen(vm, similarGridState, { pop() }) { title, photoIds, startPhotoId -> vm.openGroup(title, photoIds, startPhotoId); push(Screen.GROUP_VIEWER) }
                    Screen.GROUP_SIZE -> GroupSizeScreen(vm, { pop() })
                    Screen.FOLDERS -> FoldersScreen(vm, { pop() })
                    Screen.PRIVACY -> PrivacyScreen { pop() }
                    Screen.ABOUT -> AboutScreen(vm) { pop() }
                    Screen.GUIDE -> GuideScreen { pop() }
                }
            }
        }
    }
}
private fun checkAccess(context: Context): AccessLevel = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> when {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED -> AccessLevel.FULL
        Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED -> AccessLevel.PARTIAL
        else -> AccessLevel.NONE
    }
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED -> AccessLevel.FULL
    else -> AccessLevel.NONE
}
private fun hasLocationPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
private fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.READ_MEDIA_IMAGES)
    else @Suppress("DEPRECATION") add(Manifest.permission.READ_EXTERNAL_STORAGE)
    if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    add(Manifest.permission.ACCESS_MEDIA_LOCATION)
}.toTypedArray()
@OptIn(ExperimentalFoundationApi::class)
@Composable fun GroupsScreen( vm: AppViewModel, listState: LazyListState, query: String, onQueryChange: (String) -> Unit, onSelectRoving: () -> Unit, onOpenSettings: () -> Unit, onOpenPending: () -> Unit, tabEntry: TabEntryState, onOpenGroup: (title: String, photoIds: List<Long>) -> Unit, ) {
    val state by vm.groupsState.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    val zone = remember { ZoneId.systemDefault() }
    val anniversary = remember(state.groups) { state.groups.firstOrNull { it.isAnniversary } }
    val regularItems = remember(state.groups) { state.groups.filterNot { it.isAnniversary } }
    val coverByTitle = remember(regularItems) { regularItems.associate { it.title to it.cover } }
    val anniversaryCover = remember(state.groups) { state.groups.firstOrNull { it.isAnniversary }?.cover }
    val searching = query.trim().isNotEmpty()
    val sections = remember(regularItems, query) {
        MemoryBrowseRules.yearSections(MemoryBrowseRules.filter(regularItems.map { it.group }, query, zone), zone)
    }
    Box(Modifier.fillMaxSize().background(NColors.Void)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Spacer(Modifier.height(56.dp))
            when {
                state.indexing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = NType.Note, color = NColors.Ink2) }
                state.groups.isEmpty() -> EmptyState(R.drawable.ic_image, "还没有拾忆", "至少 3 张带有相同月份与地点的照片，才会组成一组回忆。") {}
                else -> {
                    MemorySearchField(query, onQueryChange, listState)
                    if (searching && sections.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) { EmptyState(R.drawable.ic_image, "没有找到") {} }
                    } else {
                        LazyColumn( state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 26.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp), ) {
                            if (!searching) anniversary?.let { ann ->
                                item(key = "anniversary") { AnniversaryCard(ann.title, ann.photoIds, anniversaryCover) { onOpenGroup(ann.title, ann.photoIds) } }
                            }
                            sections.forEach { section ->
                                stickyHeader { YearHeader(section.year) }
                                items(section.groups, key = { it.title }) { group ->
                                    MemoryGroupCard(group.title, group.photoIds, coverByTitle[group.title]) { onOpenGroup(group.title, group.photoIds) }
                                }
                            }
                        }
                    }
                }
            }
        }
        ModeTopBar(true, pendingCount, onSelectRoving, {}, onOpenSettings, onOpenPending, tabEntry, Modifier.align(Alignment.TopCenter),
            onBrandClick = { state.groups.randomOrNull()?.let { group -> onOpenGroup(group.title, group.photoIds) } })
    }
}
@Composable private fun MemorySearchField(query: String, onQueryChange: (String) -> Unit, listState: LazyListState) {
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).height(48.dp).clip(CircleShape).background(NColors.Tile).padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BasicTextField( value = query, onValueChange = { value -> onQueryChange(value); scope.launch { listState.scrollToItem(0) } },
            modifier = Modifier.weight(1f), singleLine = true, textStyle = NType.Body.copy(color = NColors.Ink), cursorBrush = SolidColor(NColors.Ink),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索城市或年月", style = NType.Body.copy(color = NColors.Ink3), maxLines = 1)
                    inner()
                }
            }, )
        if (query.isNotEmpty()) {
            RoundIconButton(R.drawable.ic_x, "清除搜索", { onQueryChange(""); scope.launch { listState.scrollToItem(0) } },
                background = NColors.Tile2, size = 40.dp, iconSize = 14.dp, tint = NColors.Ink2)
        }
    }
}
@Composable private fun YearHeader(year: Int) {
    Row(Modifier.fillMaxWidth().background(NColors.Void).padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(year.toString(), style = NType.MonoNote, color = NColors.Ink3)
        Spacer(Modifier.width(4.dp))
        Text("年", style = NType.Note, color = NColors.Ink3)
    }
}
@Composable private fun AnniversaryCard(title: String, photoIds: List<Long>, cover: PhotoEntity?, onOpen: () -> Unit) {
    val count = photoIds.size
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().pressScale(interaction, 0.985f).clip(RoundedCornerShape(26.dp)).background(NColors.Tile)
            .border(0.5.dp, NColors.Rule, RoundedCornerShape(26.dp))
            .semantics { contentDescription = "${title}，$count 张" }.clickable(interactionSource = interaction, indication = null) { onOpen() }
            .padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
            if (cover != null) PhotoThumbnail(cover, Modifier.fillMaxSize())
            else Icon(painterResource(R.drawable.ic_image), null, Modifier.size(22.dp), tint = NColors.Ink3)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RedDot()
                Spacer(Modifier.width(8.dp))
                MonoLabel("ON THIS DAY", color = NColors.Ink3)
            }
            Spacer(Modifier.height(6.dp))
            Text(title, style = NType.Body, color = NColors.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
@Composable private fun MemoryGroupCard(title: String, photoIds: List<Long>, cover: PhotoEntity?, onOpen: () -> Unit) {
    val count = photoIds.size
    val interaction = remember { MutableInteractionSource() }
    Column( Modifier.fillMaxWidth().pressScale(interaction, 0.985f).clip(RoundedCornerShape(26.dp)).background(NColors.Tile)
            .semantics { contentDescription = "${title}，$count 张" }.clickable(interactionSource = interaction, indication = null) { onOpen() }, ) {
        Box(Modifier.fillMaxWidth().height(142.dp).background(NColors.Tile2), contentAlignment = Alignment.Center) {
            if (cover != null) PhotoThumbnail(cover, Modifier.fillMaxSize())
            else Icon(painterResource(R.drawable.ic_image), null, Modifier.size(28.dp), tint = NColors.Ink3)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text( title, style = NType.Body, color = NColors.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), )
            Spacer(Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(count.toString(), style = NType.MonoNote, color = NColors.Ink2)
                Spacer(Modifier.width(4.dp))
                Text("张", style = NType.Note, color = NColors.Ink2)
            }
        }
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable fun PendingScreen(vm: AppViewModel, onBack: () -> Unit, onContinueBrowse: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val items by vm.pendingPhotos.collectAsState()
    val toast by vm.toast.collectAsState()
    var viewerId by remember { mutableStateOf<Long?>(null) }
    var confirmOpen by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    val pendingGridState = rememberLazyGridState()
    val gridScrollable by remember { derivedStateOf { pendingGridState.canScrollForward || pendingGridState.canScrollBackward } }
    val orderedIds = items.map { it.id }
    val selectedCount = PendingSelectionRules.count(selected, orderedIds)
    val allSelected = PendingSelectionRules.isAllSelected(selected, orderedIds)
    fun exitSelection() { selecting = false; selected = emptySet() }
    LaunchedEffect(items) {
        if (items.isEmpty()) exitSelection()
        else if (selected.any { it !in orderedIds }) selected = selected.filterTo(HashSet()) { it in orderedIds }
    }
    LaunchedEffect(viewerId) { if (viewerId != null) exitSelection() }
    var pendingRequest by remember { mutableStateOf<List<Long>?>(null) }
    var currentBatchIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var remainingIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    val viewing = viewerId?.let { id -> items.firstOrNull { it.id == id } }
    LaunchedEffect(viewerId, items) { if (viewerId != null && viewing == null) viewerId = null }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result -> val batch = currentBatchIds; currentBatchIds = emptyList()
        if (result.resultCode == Activity.RESULT_OK) {
            val remaining = remainingIds; remainingIds = emptyList()
            vm.onTrashBatchSucceeded(batch, allDone = remaining.isEmpty())
            if (remaining.isNotEmpty()) pendingRequest = remaining
        } else { remainingIds = emptyList(); vm.onTrashFailed(showFailure = false) }
    }
    LaunchedEffect(pendingRequest) {
        val requestIds = pendingRequest ?: return@LaunchedEffect
        pendingRequest = null
        val batch = requestIds.take(MAX_TRASH_BATCH)
        currentBatchIds = batch; remainingIds = requestIds.drop(MAX_TRASH_BATCH)
        try {
            val uris = batch.map { ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it) }
            val pendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris, true)
            launcher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
        } catch (_: Exception) { currentBatchIds = emptyList(); remainingIds = emptyList(); vm.onTrashFailed(showFailure = true) }
    }
    BackHandler { when { viewerId != null -> viewerId = null; confirmOpen -> confirmOpen = false; selecting -> exitSelection(); else -> onBack() } }
    Box(Modifier.fillMaxSize().background(NColors.Void)) {
        if (viewing != null) {
            PendingPhotoViewer(
                items = items, index = items.indexOfFirst { it.id == viewing.id }.coerceAtLeast(0),
                onSelect = { idx -> viewerId = items.getOrNull(idx)?.id },
                onBack = { viewerId = null },
                onRestore = { id ->
                    val idx = items.indexOfFirst { it.id == id }
                    val next = PendingViewerRules.indexAfterRestore(idx, items.size - 1)
                    vm.restorePending(id)
                    viewerId = if (next < 0) null else items.filter { it.id != id }.getOrNull(next)?.id
                },
                onMessage = { vm.showMessage(it) },
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 8.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButton(R.drawable.ic_back, if (selecting) "退出选择" else "返回", { if (selecting) exitSelection() else onBack() })
                    Spacer(Modifier.width(14.dp))
                    if (selecting) {
                        Text("已选 $selectedCount", style = NType.Title, color = NColors.Ink, modifier = Modifier.weight(1f))
                        HeaderTextAction(if (allSelected) "取消全选" else "全选") { selected = PendingSelectionRules.toggleAll(selected, orderedIds) }
                        HeaderTextAction("取消") { exitSelection() }
                    } else {
                        Text("待删除", style = NType.Display, color = NColors.Ink)
                        if (items.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            BracketLabel(items.size.toString().padStart(2, '0'), Modifier.padding(top = 8.dp))
                        }
                    }
                }
                if (items.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { EmptyState(R.drawable.ic_archive, "待删除区是空的") { PrimaryButton("继续浏览", onClick = onContinueBrowse) } }
                } else {
                    LazyVerticalGrid( columns = GridCells.Fixed(3), state = pendingGridState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 128.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), ) {
                        items(items, key = { it.id }) { photo -> val dateLabel = TimeRules.formatDate(photo.effectiveTimeMs)
                            val interaction = remember { MutableInteractionSource() }
                            val checked = photo.id in selected
                            val base = Modifier.aspectRatio(1f).pressScale(interaction, 0.985f).clip(RoundedCornerShape(26.dp)).background(NColors.Tile2)
                            val tileModifier = if (selecting) base
                                .toggleable(value = checked, interactionSource = interaction, indication = null, role = Role.Checkbox) { selected = PendingSelectionRules.toggle(selected, photo.id) }
                                .semantics { contentDescription = "选择 $dateLabel 的照片" }
                            else base
                                .combinedClickable(interactionSource = interaction, indication = null, onClickLabel = "查看大图", onLongClickLabel = "进入多选",
                                    onClick = { viewerId = photo.id }, onLongClick = { confirmOpen = false; selecting = true; selected = setOf(photo.id) })
                                .semantics { contentDescription = "查看 $dateLabel 的照片" }
                            Box(tileModifier) {
                                PhotoThumbnail(photo, Modifier.fillMaxSize())
                                if (selecting) {
                                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp).clip(CircleShape)
                                            .background(if (checked) NColors.Ink else Color(0x99000000))
                                            .border(1.dp, if (checked) NColors.Ink else NColors.Ink2, CircleShape), contentAlignment = Alignment.Center) {
                                        if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = NColors.Void)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (items.isNotEmpty()) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    if (gridScrollable) Box(Modifier.fillMaxWidth().height(28.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to NColors.Void)))
                    Box(Modifier.fillMaxWidth().background(NColors.Void).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 24.dp)) {
                        if (selecting) {
                            PrimaryButton("移出待删除 $selectedCount", enabled = selectedCount > 0, onClick = {
                                val targets = PendingSelectionRules.targets(selected, orderedIds)
                                if (targets.isNotEmpty()) { view.confirmTick(); vm.restorePendingBatch(targets) }
                                exitSelection()
                            })
                        } else {
                            PrimaryButton("确认删除 ${items.size} 张", onClick = { confirmOpen = true }, danger = true)
                        }
                    }
                }
            }
        }
        SheetContainer(confirmOpen && items.isNotEmpty() && !selecting, { confirmOpen = false }, Color(0xB8000000)) {
            Column( Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(NColors.Tile).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, top = 24.dp, bottom = 26.dp), ) {
                Text("删除 ${items.size} 张照片？", style = NType.Title, color = NColors.Ink)
                Spacer(Modifier.height(10.dp)); Text("会移到系统「最近删除」，30 天内可恢复。", style = NType.Note, color = NColors.Ink2); Spacer(Modifier.height(22.dp))
                PrimaryButton("确认删除", danger = true, onClick = { view.confirmTick(); confirmOpen = false; pendingRequest = items.map { it.id } })
                Spacer(Modifier.height(6.dp)); MutedTextButton("取消", onClick = { confirmOpen = false }, modifier = Modifier.fillMaxWidth())
            }
        }
        ToastHost(toast, { vm.undoLastMark(view.lightTickLater()) }, Modifier.align(Alignment.BottomCenter), if (viewing != null) 88.dp else if (items.isNotEmpty() && viewerId == null) 112.dp else 22.dp)
    }
}
@Composable private fun PendingPhotoViewer(
    items: List<PhotoEntity>, index: Int, onSelect: (Int) -> Unit, onBack: () -> Unit,
    onRestore: (Long) -> Unit, onMessage: (String) -> Unit,
) {
    val photo = items.getOrNull(index) ?: return
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }
    val reduced = rememberReducedMotion()
    var nav by remember { mutableStateOf(PhotoNav.NONE) }
    val handoff = remember { EnterHandoffHolder() }
    val ui = rememberPhotoStageState(photo, nav, reduced, screenHeightPx, handoff)
    val size = items.size
    val prevPhoto = if (size > 1) items[(index - 1 + size) % size] else null
    val nextPhoto = if (size > 1) items[(index + 1) % size] else null
    BackHandler(enabled = ui.showInfoSheet) { ui.showInfoSheet = false }
    LaunchedEffect(photo.id, prevPhoto?.id, nextPhoto?.id, screenWidthPx, screenHeightPx) {
        val targets = listOfNotNull(prevPhoto, nextPhoto).filter { it.id != photo.id && !PhotoHdrDecoder.isHdrCandidate(it) }
        if (targets.isNotEmpty()) PhotoImageSupport.prefetch(context.applicationContext, targets, screenWidthPx, screenHeightPx)
    }
    val address = photo.addressLabel
    val photoDescription = buildString {
        append("照片")
        val time = TimeRules.formatDate(photo.effectiveTimeMs)
        if (time.isNotEmpty()) append("，").append(time)
        if (address != null) append("，").append(address)
    }
    Box(Modifier.fillMaxSize().background(NColors.Void)) {
        PhotoStage(
            photo = photo, nav = nav, prevPhoto = prevPhoto, nextPhoto = nextPhoto, ui = ui, reduced = reduced,
            screenWidthPx = screenWidthPx, screenHeightPx = screenHeightPx, photoDescription = photoDescription, handoff = handoff,
            onPrev = { if (size > 1) { nav = PhotoNav.PREV; onSelect(PendingViewerRules.prevIndex(index, size)) } },
            onNext = { if (size > 1) { nav = PhotoNav.NEXT; onSelect(PendingViewerRules.nextIndex(index, size)) } },
            enableLive = false, singleTapTogglesChrome = false, modifier = Modifier.fillMaxSize(),
        )
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(R.drawable.ic_back, "返回待删除区", onBack)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("${index + 1} / $size", style = NType.MonoNote, color = NColors.Ink,
                    modifier = Modifier.clip(CircleShape).background(NColors.Tile).padding(horizontal = 12.dp, vertical = 6.dp))
            }
            RoundIconButton(R.drawable.ic_info, "照片信息", { ui.showInfoSheet = true })
        }
        PhotoCaption(photo, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 108.dp))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
            PrimaryButton("移出待删除", onClick = { nav = PhotoNav.RESTORE; onRestore(photo.id) })
        }
        PhotoInfoSheet(photo, ui.showInfoSheet, { ui.showInfoSheet = false }, onMessage)
    }
}
private const val MAX_TRASH_BATCH = 500
@Composable private fun PageHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row( Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (onBack != null) 16.dp else 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically, ) {
        if (onBack != null) { RoundIconButton(R.drawable.ic_back, "返回", onBack); Spacer(Modifier.width(14.dp)) }
        Text(title, style = NType.Display, color = NColors.Ink, modifier = Modifier.weight(1f)); actions()
    }
}
@Composable private fun HeaderTextAction(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).pressScale(interaction).clip(CircleShape).clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = NType.Note, color = NColors.Ink)
    }
}
@Composable private fun SectionLabel(text: String) {
    Text(text, style = NType.Note, color = NColors.Ink3, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
}
@Composable fun SettingsScreen( vm: AppViewModel, onBack: () -> Unit, onOpenGroupSize: () -> Unit, onOpenFolders: () -> Unit, onOpenGuide: () -> Unit, onOpenPrivacy: () -> Unit, onOpenAbout: () -> Unit, onOpenSimilar: () -> Unit, ) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val versionName = remember(context) { appVersionName(context) }
    val selectedCount = if (!settings.scopeConfigured) folders.size else folders.count { it.bucketId in settings.selectedFolders }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("设置", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)) {
            SectionLabel("浏览")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                SettingsRow(R.drawable.ic_image, "每组张数", "${settings.groupSize} 张", onOpenGroupSize)
                Hairline()
                SettingsRow(R.drawable.ic_folder, "文件夹", "$selectedCount / ${folders.size}", onOpenFolders)
                Hairline()
                SettingsRow(R.drawable.ic_hand, "手势说明", onClick = onOpenGuide)
                Hairline()
                SettingsRow(R.drawable.ic_image, "相似照片", onClick = onOpenSimilar)
            }
            Spacer(Modifier.height(24.dp)); SectionLabel("其他")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                SettingsRow(R.drawable.ic_shield, "隐私", onClick = onOpenPrivacy)
                Hairline()
                SettingsRow(R.drawable.ic_info, "关于", if (versionName.isBlank()) "流" else "流 $versionName", onOpenAbout)
            }
        }
    }
}
@Composable fun SimilarPhotosScreen(vm: AppViewModel, onBack: () -> Unit, onOpenCategory: (title: String, photoIds: List<Long>) -> Unit, onOpenSimilar: () -> Unit) {
    val state by vm.cleanupState.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("相似照片", onBack)
        val hasSimilarRow = state.similarIndexing || state.similarGroups.isNotEmpty()
        when {
            !state.ready -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = NType.Note, color = NColors.Ink2) }
            state.categories.isEmpty() && !hasSimilarRow -> EmptyState(R.drawable.ic_image, "还没有可清理的照片") {}
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 26.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                    var hasRow = false
                    state.categories.forEach { category ->
                        if (hasRow) Hairline()
                        hasRow = true
                        CleanupRow(category.title, "${category.count} 张") { onOpenCategory(category.title, category.ids) }
                    }
                    if (hasSimilarRow) {
                        if (hasRow) Hairline()
                        if (state.similarIndexing) CleanupRow("连拍·相似", "整理中", enabled = false) {}
                        else CleanupRow("连拍·相似", "${state.similarGroups.size} 组", onClick = onOpenSimilar)
                    }
                }
            }
        }
    }
}
@Composable private fun CleanupRow(title: String, trailing: String, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).background(if (enabled) pressColor(interaction, NColors.Tile, NColors.Tile2) else NColors.Tile)
            .then(if (enabled) Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = NType.Body, color = if (enabled) NColors.Ink else NColors.Ink2, modifier = Modifier.weight(1f))
        Text(trailing, style = NType.Note, color = NColors.Ink2)
        if (enabled) { Spacer(Modifier.width(6.dp)); Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(16.dp), tint = NColors.Ink3) }
    }
}
@Composable fun SimilarGroupsScreen(vm: AppViewModel, gridState: LazyGridState, onBack: () -> Unit, onOpenGroup: (title: String, photoIds: List<Long>, startPhotoId: Long?) -> Unit) {
    val state by vm.cleanupState.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("连拍·相似", onBack)
        when {
            state.similarIndexing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = NType.Note, color = NColors.Ink2) }
            state.similarGroups.isEmpty() -> EmptyState(R.drawable.ic_image, "没有相似照片") {}
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2), state = gridState, modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.similarGroups, key = { it.photoIds.first() }) { group ->
                    SimilarStackCard(group) { startPhotoId -> onOpenGroup(TimeRules.formatDate(group.timeMs), group.photoIds, startPhotoId) }
                }
            }
        }
    }
}
private const val STACK_CLICK_SUPPRESS_MS = 350L
private class StackCardAnimState(initialVariant: Int, initialSlot: StackSlot) {
    var variant by mutableIntStateOf(initialVariant)
    var pose by mutableStateOf(SimilarStackRules.canonicalPose(initialSlot))
    var z by mutableIntStateOf(SimilarStackRules.canonicalPose(initialSlot).z)
}
private class StackPreparedTrack(val element: StackCardAnimState, val from: StackPose, val to: StackPose, val durationMs: Int)
private class StackSettleRun(val tracks: List<StackPreparedTrack>, val maxDurationMs: Int, val finalize: () -> Unit) { var job: Job? = null }
private class StackListState(val photos: List<PhotoEntity>) {
    val n = photos.size
    val slots = SimilarStackRules.slotsFor(n)
    val elements = slots.map { slot -> StackCardAnimState(SimilarStackRules.variant(n, 0, slot), slot) }
    val roleElement = IntArray(StackSlot.entries.size) { -1 }.also { arr -> slots.forEachIndexed { i, slot -> arr[slot.ordinal] = i } }
    val progress = Animatable(0f)
    var frontIndex = 0
    var settle: StackSettleRun? = null
    var suppressClickUntil = 0L
    fun element(role: StackSlot): StackCardAnimState? = roleElement[role.ordinal].takeIf { it >= 0 }?.let { elements[it] }
}
/** 方案 B 扇形摊开 + v3 顶部照片手势切换：仅顶部一张跟手，其余卡按牌堆深度预就位/补位，标签固定底部叠层。 */
@Composable private fun SimilarStackCard(group: SimilarGroupUi, onOpen: (startPhotoId: Long) -> Unit) {
    val photos = group.photos
    if (photos.size < SimilarRules.MIN_GROUP_SIZE) return
    val n = photos.size
    val reduced = rememberReducedMotion()
    val reducedState = rememberUpdatedState(reduced)
    val state = remember(group.photoIds) { StackListState(photos) }
    val scope = rememberCoroutineScope()
    val dpScale = LocalDensity.current.density
    val interaction = remember { MutableInteractionSource() }
    val title = TimeRules.formatDate(group.timeMs)
    val count = group.photoIds.size

    fun applyDrag(dxDp: Float, isReduced: Boolean) {
        val poses = SimilarStackRules.dragPoses(n, dxDp, isReduced)
        for (slot in state.slots) {
            val el = state.element(slot) ?: continue
            val p = poses[slot] ?: continue
            if (el.pose != p) el.pose = p
            if (el.z != p.z) el.z = p.z
        }
    }
    fun rebind(newFront: Int, mapping: Map<StackSlot, StackSlot>) {
        val newRoleElement = IntArray(StackSlot.entries.size) { -1 }
        for (oldRole in state.slots) {
            val newRole = mapping[oldRole] ?: continue
            val idx = state.roleElement[oldRole.ordinal]
            if (idx >= 0) newRoleElement[newRole.ordinal] = idx
        }
        newRoleElement.copyInto(state.roleElement)
        for (slot in state.slots) {
            val el = state.element(slot) ?: continue
            val v = SimilarStackRules.variant(n, newFront, slot)
            if (el.variant != v) el.variant = v
            val cp = SimilarStackRules.canonicalPose(slot)
            if (el.pose != cp) el.pose = cp
            if (el.z != cp.z) el.z = cp.z
        }
        state.frontIndex = newFront
    }
    fun runSettle(tracks: List<StackPreparedTrack>, finalize: () -> Unit) {
        state.settle?.job?.cancel()
        val maxDur = tracks.maxOfOrNull { it.durationMs } ?: 1
        val run = StackSettleRun(tracks, maxDur, finalize)
        state.settle = run
        run.job = scope.launch {
            state.progress.snapTo(0f)
            state.progress.animateTo(1f, tween(maxDur, easing = LinearEasing)) {
                val elapsed = value * maxDur
                for (tr in tracks) {
                    val raw = (elapsed / tr.durationMs).coerceIn(0f, 1f)
                    val e = Motion.EaseOut.transform(raw)
                    tr.element.pose = SimilarStackRules.lerpPose(tr.from, tr.to, e)
                }
            }
            for (tr in tracks) tr.element.pose = tr.to
            if (state.settle === run) {
                state.settle = null
                finalize()
            }
        }
    }
    fun finishSettleInstant() {
        val run = state.settle ?: return
        state.settle = null
        run.job?.cancel(); run.job = null
        for (tr in run.tracks) tr.element.pose = tr.to
        run.finalize()
    }
    fun startCancel(isReduced: Boolean) {
        val tracks = state.slots.mapNotNull { slot ->
            state.element(slot)?.let { el -> StackPreparedTrack(el, el.pose, SimilarStackRules.canonicalPose(slot), SimilarStackRules.CANCEL_MS) }
        }
        for (slot in state.slots) state.element(slot)?.let { it.z = SimilarStackRules.canonicalPose(slot).z }
        if (isReduced) {
            for (tr in tracks) tr.element.pose = tr.to
            state.settle = null
        } else {
            runSettle(tracks) {}
        }
    }
    fun startCommit(forward: Boolean, isReduced: Boolean) {
        val newFront = SimilarStackRules.nextFront(state.frontIndex, n, forward)
        val mapping = SimilarStackRules.roleMappingAfter(n, forward)
        if (isReduced) { rebind(newFront, mapping); return }
        val tracks = SimilarStackRules.commitTracks(n, forward).mapNotNull { tr ->
            state.element(tr.slot)?.let { el -> StackPreparedTrack(el, el.pose, tr.to, tr.durationMs) }
        }
        for (slot in state.slots) {
            val el = state.element(slot) ?: continue
            el.z = SimilarStackRules.canonicalPose(mapping.getValue(slot)).z
        }
        runSettle(tracks) { rebind(newFront, mapping) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(175f / 180f)) {
        val topOffset = maxHeight * 0.08f
        val fanShape = RoundedCornerShape(26.dp)
        Box(
            Modifier.fillMaxSize().pressScale(interaction, 0.985f)
                .pointerInput(state) {
                    val axisLockPx = SimilarStackRules.AXIS_LOCK_DP * density
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        finishSettleInstant()
                        val startX = down.position.x; val startY = down.position.y
                        val downTime = down.uptimeMillis; val pointerId = down.id
                        var axis = 0
                        var lastMoveTime = downTime
                        val samples = ArrayList<SwipeSample>(8).apply { add(SwipeSample(0f, downTime)) }
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) {
                                if (axis == 1) {
                                    state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                    startCancel(reducedState.value)
                                } else if (axis == 2) state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == pointerId }
                            if (change == null) {
                                if (axis == 1) {
                                    state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                    startCancel(reducedState.value)
                                }
                                break
                            }
                            if (!change.pressed) {
                                if (axis == 1) {
                                    state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                    val dxDp = (change.position.x - startX) / density
                                    applyDrag(dxDp, reducedState.value)
                                    val upTime = change.uptimeMillis
                                    val vx = if (upTime - lastMoveTime <= SimilarStackRules.VELOCITY_WINDOW_MS) {
                                        samples.add(SwipeSample(dxDp, upTime))
                                        SimilarStackRules.pruneSamples(samples, upTime)
                                        SimilarStackRules.velocityOf(samples)
                                    } else 0f
                                    if (SimilarStackRules.shouldCommit(dxDp, vx)) startCommit(SimilarStackRules.forwardFor(dxDp), reducedState.value)
                                    else startCancel(reducedState.value)
                                } else if (axis == 2) state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                break
                            }
                            val dxPx = change.position.x - startX
                            val dyPx = change.position.y - startY
                            if (axis == 0) {
                                if (hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat() <= axisLockPx) continue
                                if (abs(dxPx) > abs(dyPx)) axis = 1
                                else {
                                    state.suppressClickUntil = SystemClock.uptimeMillis() + STACK_CLICK_SUPPRESS_MS
                                    break
                                }
                            }
                            if (axis == 1) {
                                change.consume()
                                val dxDp = dxPx / density
                                val t = change.uptimeMillis
                                samples.add(SwipeSample(dxDp, t))
                                SimilarStackRules.pruneSamples(samples, t)
                                lastMoveTime = t
                                applyDrag(dxDp, reducedState.value)
                            }
                        }
                    }
                }
                .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                    if (SystemClock.uptimeMillis() < state.suppressClickUntil) return@clickable
                    photos.getOrNull(state.frontIndex)?.let { onOpen(it.id) }
                }
                .semantics { contentDescription = "${title}，${count} 张相似照片" }
        ) {
            state.elements.forEach { el ->
                val photo = photos.getOrNull(el.variant) ?: return@forEach
                Box(
                    Modifier.align(Alignment.TopCenter).offset(y = topOffset)
                        .fillMaxWidth(0.82f).aspectRatio(1f)
                        .zIndex(el.z.toFloat())
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 0.84f)
                            val p = el.pose
                            translationX = p.txDp * dpScale
                            translationY = p.tyDp * dpScale
                            rotationZ = p.rot
                            scaleX = p.scale; scaleY = p.scale
                            alpha = p.alpha
                        }
                        .clip(fanShape).background(NColors.Tile2)
                ) {
                    PhotoThumbnail(photo, Modifier.fillMaxSize(), sizePx = 240)
                    Box(Modifier.matchParentSize().graphicsLayer { alpha = el.pose.dim.coerceIn(0f, 1f) }.background(NColors.Void))
                    Box(Modifier.matchParentSize().border(0.5.dp, NColors.Rule, fanShape))
                }
            }
            // 日期/张数固定在堆叠底部叠层，不参与卡片跟手/补位动画。
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).fillMaxWidth(0.82f).heightIn(min = 32.dp).zIndex(40f)
                    .clip(CircleShape).background(NColors.Tile).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, style = NType.Note, color = NColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(count.toString(), style = NType.MonoNote, color = NColors.Ink2)
                    Spacer(Modifier.width(4.dp))
                    Text("张", style = NType.Note, color = NColors.Ink2, maxLines = 1)
                }
            }
        }
    }
}
@Composable fun GroupSizeScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("每组张数", onBack)
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                DeckRules.GROUP_SIZES.forEachIndexed { index, size -> if (index > 0) Hairline()
                    val selected = settings.groupSize == size
                    val interaction = remember(size) { MutableInteractionSource() }
                    Row( Modifier.fillMaxWidth().heightIn(min = 64.dp).background(pressColor(interaction, NColors.Tile, NColors.Tile2)).selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.RadioButton, onClick = { vm.setGroupSize(size) }).padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically, ) {
                        Box(Modifier.size(22.dp).clip(CircleShape).border(1.5.dp, if (selected) NColors.Ink else NColors.Ink3, CircleShape), Alignment.Center) {
                            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(NColors.Ink))
                        }
                        Spacer(Modifier.width(14.dp)); Text("$size 张", style = NType.Body, color = NColors.Ink)
                    }
                }
            }
        }
    }
}
@Composable private fun SettingsRow(@DrawableRes iconRes: Int, title: String, value: String? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).background(pressColor(interaction, NColors.Tile, NColors.Tile2)).clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
            Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = NColors.Ink)
        }
        Spacer(Modifier.width(14.dp)); Text(title, style = NType.Body, color = NColors.Ink, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = NType.Note, color = NColors.Ink2)
        Spacer(Modifier.width(6.dp)); Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(16.dp), tint = NColors.Ink3)
    }
}
@Composable fun FoldersScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val allIds = remember(folders) { folders.map { it.bucketId }.toSet() }
    val selected = if (!settings.scopeConfigured) allIds else settings.selectedFolders
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("文件夹", onBack, actions = {
            if (selected.size < folders.size) HeaderTextAction("全选") { vm.setFolders(allIds) }
            if (selected.isNotEmpty() && folders.isNotEmpty()) HeaderTextAction("清空") { vm.setFolders(emptySet()) }
        })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp)) {
            if (folders.isEmpty()) Text("相册里还没有照片", style = NType.Note, color = NColors.Ink2, modifier = Modifier.padding(20.dp))
            if (folders.isNotEmpty() && selected.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(26.dp)).background(NColors.Tile).padding(18.dp)) {
                    Text("当前未选择任何文件夹，无法浏览照片。", style = NType.Note, color = NColors.Ink2); Spacer(Modifier.height(14.dp))
                    PrimaryButton("全选文件夹", onClick = { vm.setFolders(allIds) })
                }
            }
            if (folders.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                folders.forEachIndexed { index, folder -> val checked = folder.bucketId in selected
                    if (index > 0) Hairline()
                    val interaction = remember(folder.bucketId) { MutableInteractionSource() }
                    Row( Modifier.fillMaxWidth().heightIn(min = 72.dp).background(pressColor(interaction, NColors.Tile, NColors.Tile2))
                            .toggleable(value = checked, interactionSource = interaction, indication = null, role = Role.Checkbox, onValueChange = { newValue ->
                                val next = selected.toMutableSet(); if (newValue) next.add(folder.bucketId) else next.remove(folder.bucketId); vm.setFolders(next)
                            }).padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, ) {
                        Box(Modifier.size(46.dp).clip(CircleShape).background(NColors.Tile2)) { PhotoThumbnail(folder.cover, Modifier.fillMaxSize()) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.name, style = NType.Body, color = NColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis); Spacer(Modifier.height(2.dp))
                            Text("${folder.count} 张照片", style = NType.Note, color = NColors.Ink2)
                        }
                        Box(Modifier.size(22.dp).clip(CircleShape).background(if (checked) NColors.Ink else Color.Transparent)
                            .border(1.5.dp, if (checked) NColors.Ink else NColors.Ink3, CircleShape), contentAlignment = Alignment.Center) {
                            if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = NColors.Void)
                        }
                    }
                }
            }
        }
    }
}
@Composable fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("隐私", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile).padding(18.dp)) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(22.dp), tint = NColors.Ink)
                }
                Spacer(Modifier.height(16.dp))
                Text("照片只在本机处理", style = NType.Title, color = NColors.Ink)
                Spacer(Modifier.height(8.dp)); Text("照片只在本机读取，不会上传。", style = NType.Body, color = NColors.Ink2)
            }
            Spacer(Modifier.height(24.dp))
            SectionLabel("会读取")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                PrivacyRow(R.drawable.ic_image, "照片与文件夹", NColors.Ink)
                Hairline()
                PrivacyRow(R.drawable.ic_info, "拍摄时间、位置", NColors.Ink)
            }
            Spacer(Modifier.height(24.dp))
            SectionLabel("不会申请")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) { PrivacyRow(R.drawable.ic_x, "网络访问权限", NColors.Ink2) }
        }
    }
}
@Composable private fun PrivacyRow(@DrawableRes iconRes: Int, label: String, tint: Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
            Icon(painterResource(iconRes), null, Modifier.size(16.dp), tint = tint)
        }
        Spacer(Modifier.width(12.dp))
        Text(label, style = NType.Body, color = NColors.Ink)
    }
}
@Composable private fun AppLogo(size: Int = 64, iconSize: Int = 28) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(iconSize.dp), tint = NColors.Ink)
    }
}
@Composable fun AboutScreen(vm: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val versionName = remember(context) { appVersionName(context) }
    val stats by vm.cleanupStats.collectAsState()
    val nowMs = remember { System.currentTimeMillis() }
    val monthKey = CleanupStatsRules.monthKey(nowMs)
    val mapped = remember(stats) { stats.map { CleanupMonthStat(it.monthKey, it.count, it.bytes) } }
    val total = remember(mapped) { CleanupStatsRules.sum(mapped) }
    val month = remember(mapped, monthKey) { CleanupStatsRules.forMonth(mapped, monthKey) }
    val year = remember(mapped, monthKey) { CleanupStatsRules.forYear(mapped, CleanupStatsRules.yearKey(monthKey)) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("关于", onBack)
        Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AppLogo(); Spacer(Modifier.height(14.dp))
                Text("流", style = NType.Display, color = NColors.Ink)
                Spacer(Modifier.height(6.dp))
                Text(if (versionName.isBlank()) "版本" else "版本 $versionName", style = NType.Note, color = NColors.Ink2)
                Spacer(Modifier.height(24.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        MonoLabel("CLEANED", color = NColors.Ink3)
                        Spacer(Modifier.width(8.dp))
                        Text("累计清理", style = NType.Note, color = NColors.Ink3)
                    }
                    Spacer(Modifier.height(14.dp))
                    val digits = total.count.toString()
                    val pitch = when { digits.length <= 4 -> 12.dp; digits.length <= 6 -> 8.dp; else -> 6.dp }
                    DotNumber(text = digits, pitch = pitch, contentDescription = "已清理 ${total.count} 张")
                    Spacer(Modifier.height(14.dp))
                    Hairline()
                    Spacer(Modifier.height(12.dp))
                    Text(CleanupStatsRules.summaryLine(total), style = NType.Body, color = NColors.Ink, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Text(CleanupStatsRules.CALIBER_NOTE, style = NType.Note, color = NColors.Ink3, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile).height(IntrinsicSize.Min)) {
                    StatCell("今年", year.count, Modifier.weight(1f))
                    Box(Modifier.fillMaxHeight().width(0.5.dp).background(NColors.Rule))
                    StatCell("本月", month.count, Modifier.weight(1f))
                }
            }
            Text("离线城市数据：GeoNames · CC BY 4.0", style = NType.Micro, color = NColors.Ink3, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 12.dp))
        }
    }
}
@Composable private fun StatCell(label: String, count: Int, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 14.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = NType.Note, color = NColors.Ink3)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(count.toString(), style = NType.Title, color = NColors.Ink)
            Spacer(Modifier.width(4.dp))
            Text("张", style = NType.Note, color = NColors.Ink3, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}
@Composable fun WelcomeScreen(onContinue: () -> Unit, onSkip: () -> Unit) {
    Column(Modifier.fillMaxSize().background(NColors.Void).systemBarsPadding().padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 20.dp)) {
        DotDisc(Modifier.size(64.dp)); Spacer(Modifier.height(28.dp))
        MonoLabel("LOCAL ONLY", color = NColors.Ink3, modifier = Modifier.padding(bottom = 10.dp))
        Text("访问相册", style = NType.Display, color = NColors.Ink)
        Spacer(Modifier.height(14.dp))
        Text("照片只在本机读取，不会上传。", style = NType.Body, color = NColors.Ink2)
        Spacer(Modifier.weight(1f)); PrimaryButton("继续", onClick = onContinue); Spacer(Modifier.height(6.dp))
        MutedTextButton("暂不", onClick = onSkip, modifier = Modifier.fillMaxWidth())
    }
}
@Composable fun DeniedScreen(onOpenSettings: () -> Unit, onRecheck: () -> Unit) {
    EmptyState(R.drawable.ic_lock, "没有相册权限", "请在系统设置中允许访问。") {
        PrimaryButton("去系统设置", onClick = onOpenSettings); MutedTextButton("重新检查", onClick = onRecheck)
    }
}
/** 设置 → 手势说明：6 条「图标 + 一句话」；首次 3 秒引导仍用 GuideOverlay。 */
private val guideItems: List<Pair<Int, String>> = listOf(
    R.drawable.ic_tap to "单击：显示或隐藏控件",
    R.drawable.ic_zoom to "双击：放大 2×，再双击还原",
    R.drawable.ic_pinch to "双指捏合：缩放 1×–4×",
    R.drawable.ic_hand to "放大后单指拖动：查看照片细节",
    R.drawable.ic_live to "长按 LIVE 照片：原地播放，松手停止",
    R.drawable.ic_switch to "点「流」：换一组（拾忆下随机进一组）",
)
@Composable fun GuideScreen(onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Column(Modifier.fillMaxSize().background(NColors.Void)) {
        PageHeader("手势说明", onDismiss)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(NColors.Tile)) {
                guideItems.forEachIndexed { index, (iconRes, text) ->
                    if (index > 0) Hairline()
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(NColors.Tile2), contentAlignment = Alignment.Center) {
                            Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = NColors.Ink)
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(text, style = NType.Body, color = NColors.Ink)
                    }
                }
            }
        }
    }
}
private fun appVersionName(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
