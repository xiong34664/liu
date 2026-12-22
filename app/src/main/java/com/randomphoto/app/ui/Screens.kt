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
import androidx.compose.ui.text.font.FontWeight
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
        !settingsLoaded -> Box(Modifier.fillMaxSize().background(AppColors.Background))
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
    val searching = query.trim().isNotEmpty()
    val sections = remember(regularItems, query) {
        MemoryBrowseRules.yearSections(MemoryBrowseRules.filter(regularItems.map { it.group }, query, zone), zone)
    }
    Box(Modifier.fillMaxSize().background(AppColors.Background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Spacer(Modifier.height(56.dp))
            when {
                state.indexing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = AppTextStyles.Secondary) }
                state.groups.isEmpty() -> EmptyState(R.drawable.ic_image, "还没有拾忆", "至少 3 张带有相同月份与地点的照片，才会组成一组回忆。") {}
                else -> {
                    MemorySearchField(query, onQueryChange, listState)
                    if (searching && sections.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) { EmptyState(R.drawable.ic_image, "没有找到") {} }
                    } else {
                        LazyColumn( state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 26.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp), ) {
                            if (!searching) anniversary?.let { ann ->
                                item(key = "anniversary") { MemoryGroupCard(ann.title, ann.photoIds, ann.cover) { onOpenGroup(ann.title, ann.photoIds) } }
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
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).height(44.dp).clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BasicTextField( value = query, onValueChange = { value -> onQueryChange(value); scope.launch { listState.scrollToItem(0) } },
            modifier = Modifier.weight(1f), singleLine = true, textStyle = AppTextStyles.Body.copy(color = AppColors.TextPrimary), cursorBrush = SolidColor(Color.White),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索城市或年月", style = AppTextStyles.Body.copy(color = AppColors.TextMeta), maxLines = 1)
                    inner()
                }
            }, )
        if (query.isNotEmpty()) {
            RoundIconButton(R.drawable.ic_x, "清除搜索", { onQueryChange(""); scope.launch { listState.scrollToItem(0) } },
                background = Color.Transparent, size = 40.dp, iconSize = 15.dp, tint = AppColors.TextMeta)
        }
    }
}
@Composable private fun YearHeader(year: Int) {
    Text("${year}年", style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(600), color = AppColors.TextMeta, fontFeatureSettings = "tnum"),
        modifier = Modifier.fillMaxWidth().background(AppColors.Background).padding(top = 6.dp, bottom = 2.dp))
}
@Composable private fun MemoryGroupCard(title: String, photoIds: List<Long>, cover: PhotoEntity?, onOpen: () -> Unit) {
    val count = photoIds.size
    val interaction = remember { MutableInteractionSource() }
    Box( Modifier.fillMaxWidth().height(166.dp).pressScale(interaction, 0.985f).clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)
            .semantics { contentDescription = "${title}，$count 张" }.clickable(interactionSource = interaction, indication = null) { onOpen() }, ) {
        cover?.let { PhotoThumbnail(it, Modifier.fillMaxSize()) }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.34f to Color.Transparent, 1f to Color(0xC2000000))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 13.dp), verticalAlignment = Alignment.Bottom) {
            Text( title, style = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight(680), color = Color.White),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), )
            Spacer(Modifier.width(12.dp))
            Box(Modifier.clip(CircleShape).background(Color(0xB3000000)).padding(horizontal = 8.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text("$count 张", style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(650), color = Color.White, fontFeatureSettings = "tnum"))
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
    Box(Modifier.fillMaxSize().background(AppColors.Background)) {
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
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButton(R.drawable.ic_back, if (selecting) "退出选择" else "返回", { if (selecting) exitSelection() else onBack() }, background = Color(0xFF18181A))
                    Spacer(Modifier.width(8.dp))
                    if (selecting) {
                        Text("已选 $selectedCount", style = AppTextStyles.PageTitle, modifier = Modifier.weight(1f))
                        HeaderTextAction(if (allSelected) "取消全选" else "全选") { selected = PendingSelectionRules.toggleAll(selected, orderedIds) }
                        HeaderTextAction("取消") { exitSelection() }
                    } else {
                        Text("待删除", style = AppTextStyles.PageTitle); Spacer(Modifier.width(7.dp))
                        Text(items.size.toString(), style = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight(500), color = AppColors.TextMeta, fontFeatureSettings = "tnum"))
                    }
                }
                if (items.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { EmptyState(R.drawable.ic_archive, "待删除区是空的") { PrimaryButton("继续浏览", onClick = onContinueBrowse) } }
                } else {
                    LazyVerticalGrid( columns = GridCells.Fixed(3), modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 100.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp), ) {
                        items(items, key = { it.id }) { photo -> val dateLabel = TimeRules.formatDate(photo.effectiveTimeMs)
                            val interaction = remember { MutableInteractionSource() }
                            val checked = photo.id in selected
                            val base = Modifier.aspectRatio(1f).pressScale(interaction, 0.985f).clip(RoundedCornerShape(3.dp)).background(AppColors.SurfaceElevated)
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
                                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(RoundedCornerShape(6.dp))
                                            .background(if (checked) Color.White else Color(0x66000000))
                                            .border(1.5.dp, if (checked) Color.White else Color.White.copy(alpha = 0.78f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                        if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(15.dp), tint = Color(0xFF080808))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (items.isNotEmpty()) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(AppColors.Background).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)) {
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
        SheetContainer(confirmOpen && items.isNotEmpty() && !selecting, { confirmOpen = false }, Color(0xB8000000)) {
            Column( Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(AppColors.Surface).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 26.dp), ) {
                Text("删除 ${items.size} 张照片？", style = TextStyle(fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary))
                Spacer(Modifier.height(10.dp)); Text("会移到系统「最近删除」，30 天内可恢复。", style = AppTextStyles.Secondary); Spacer(Modifier.height(22.dp))
                PrimaryButton("确认删除", danger = true, onClick = { view.confirmTick(); confirmOpen = false; pendingRequest = items.map { it.id } })
                Spacer(Modifier.height(5.dp)); MutedTextButton("取消", onClick = { confirmOpen = false }, modifier = Modifier.fillMaxWidth())
            }
        }
        ToastHost(toast, { vm.undoLastMark(view.lightTickLater()) }, Modifier.align(Alignment.BottomCenter), if (viewing != null) 88.dp else if (items.isNotEmpty() && viewerId == null) 92.dp else 22.dp)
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
    Box(Modifier.fillMaxSize().background(AppColors.Background)) {
        PhotoStage(
            photo = photo, nav = nav, prevPhoto = prevPhoto, nextPhoto = nextPhoto, ui = ui, reduced = reduced,
            screenWidthPx = screenWidthPx, screenHeightPx = screenHeightPx, photoDescription = photoDescription, handoff = handoff,
            onPrev = { if (size > 1) { nav = PhotoNav.PREV; onSelect(PendingViewerRules.prevIndex(index, size)) } },
            onNext = { if (size > 1) { nav = PhotoNav.NEXT; onSelect(PendingViewerRules.nextIndex(index, size)) } },
            enableLive = false, singleTapTogglesChrome = false, modifier = Modifier.fillMaxSize(),
        )
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIconButton(R.drawable.ic_back, "返回待删除区", onBack, background = Color(0xFF18181A))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("${index + 1} / $size", style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White, fontFeatureSettings = "tnum"))
            }
            RoundIconButton(R.drawable.ic_info, "照片信息", { ui.showInfoSheet = true }, background = Color(0xFF18181A))
        }
        Column(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 110.dp)) {
            Text(TimeRules.formatDate(photo.effectiveTimeMs), style = AppTextStyles.PhotoDate.copy(fontFeatureSettings = "tnum"))
            if (address != null) { Spacer(Modifier.height(3.dp)); Text(address, style = AppTextStyles.SmallSecondary, maxLines = 1) }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
            PrimaryButton("移出待删除", onClick = { nav = PhotoNav.RESTORE; onRestore(photo.id) })
        }
        PhotoInfoSheet(photo, ui.showInfoSheet, { ui.showInfoSheet = false }, onMessage)
    }
}
private const val MAX_TRASH_BATCH = 500
@Composable private fun PageHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row( Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (onBack != null) 8.dp else 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically, ) {
        if (onBack != null) { RoundIconButton(R.drawable.ic_back, "返回", onBack, background = Color(0xFF18181A)); Spacer(Modifier.width(8.dp)) }
        Text(title, style = AppTextStyles.PageTitle, modifier = Modifier.weight(1f)); actions()
    }
}
@Composable private fun HeaderTextAction(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).pressScale(interaction).clip(CircleShape).clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650), color = Color.White))
    }
}
@Composable private fun SectionLabel(text: String) {
    Text(text, style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(600), color = AppColors.TextMeta), modifier = Modifier.padding(bottom = 9.dp))
}
@Composable fun SettingsScreen( vm: AppViewModel, onBack: () -> Unit, onOpenGroupSize: () -> Unit, onOpenFolders: () -> Unit, onOpenGuide: () -> Unit, onOpenPrivacy: () -> Unit, onOpenAbout: () -> Unit, onOpenSimilar: () -> Unit, ) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val versionName = remember(context) { appVersionName(context) }
    val selectedCount = if (!settings.scopeConfigured) folders.size else folders.count { it.bucketId in settings.selectedFolders }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("设置", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp)) {
            SectionLabel("浏览")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                SettingsRow(R.drawable.ic_image, "每组张数", "${settings.groupSize} 张", onOpenGroupSize)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_folder, "文件夹", "$selectedCount / ${folders.size}", onOpenFolders)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_hand, "手势说明", onClick = onOpenGuide)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_image, "相似照片", onClick = onOpenSimilar)
            }
            Spacer(Modifier.height(26.dp)); SectionLabel("其他")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                SettingsRow(R.drawable.ic_shield, "隐私", onClick = onOpenPrivacy)
                HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                SettingsRow(R.drawable.ic_info, "关于", if (versionName.isBlank()) "流" else "流 $versionName", onOpenAbout)
            }
        }
    }
}
@Composable fun SimilarPhotosScreen(vm: AppViewModel, onBack: () -> Unit, onOpenCategory: (title: String, photoIds: List<Long>) -> Unit, onOpenSimilar: () -> Unit) {
    val state by vm.cleanupState.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("相似照片", onBack)
        val hasSimilarRow = state.similarIndexing || state.similarGroups.isNotEmpty()
        when {
            !state.ready -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = AppTextStyles.Secondary) }
            state.categories.isEmpty() && !hasSimilarRow -> EmptyState(R.drawable.ic_image, "还没有可清理的照片") {}
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                    var hasRow = false
                    state.categories.forEach { category ->
                        if (hasRow) HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                        hasRow = true
                        CleanupRow(category.title, "${category.count} 张") { onOpenCategory(category.title, category.ids) }
                    }
                    if (hasSimilarRow) {
                        if (hasRow) HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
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
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).background(if (enabled) pressColor(interaction, Color.Transparent) else Color.Transparent)
            .then(if (enabled) Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = AppTextStyles.RowTitle, modifier = Modifier.weight(1f))
        Text(trailing, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"))
        if (enabled) { Spacer(Modifier.width(6.dp)); Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), tint = AppColors.TextMeta) }
    }
}
@Composable fun SimilarGroupsScreen(vm: AppViewModel, gridState: LazyGridState, onBack: () -> Unit, onOpenGroup: (title: String, photoIds: List<Long>, startPhotoId: Long?) -> Unit) {
    val state by vm.cleanupState.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("连拍·相似", onBack)
        when {
            state.similarIndexing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("整理中", style = AppTextStyles.Secondary) }
            state.similarGroups.isEmpty() -> EmptyState(R.drawable.ic_image, "没有相似照片") {}
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2), state = gridState, modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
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
        val fanShape = RoundedCornerShape(8.dp)
        val frontGradient = Brush.verticalGradient(
            0f to Color.Transparent, 0.42f to Color.Transparent,
            0.68f to Color.Black.copy(alpha = 0.26f), 1f to Color.Black.copy(alpha = 0.80f),
        )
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
                        .clip(fanShape).background(AppColors.SurfaceElevated)
                ) {
                    PhotoThumbnail(photo, Modifier.fillMaxSize(), sizePx = 240)
                    Box(Modifier.matchParentSize().background(frontGradient))
                    Box(Modifier.matchParentSize().graphicsLayer { alpha = el.pose.dim.coerceIn(0f, 1f) }.background(Color.Black))
                    Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = 0.10f), fanShape))
                }
            }
            // 日期/张数固定在堆叠底部叠层，不参与卡片跟手/补位动画。
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).fillMaxWidth(0.82f).height(46.dp).zIndex(34f)
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.52f)), RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp))
            )
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp).fillMaxWidth(0.82f).padding(horizontal = 10.dp).zIndex(40f),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight(650), color = Color.White, fontFeatureSettings = "tnum"), maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.heightIn(min = 22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f)).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                    Text("$count 张", style = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight(650), color = Color.White, fontFeatureSettings = "tnum"), maxLines = 1)
                }
            }
        }
    }
}
@Composable fun GroupSizeScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("每组张数", onBack)
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 4.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                DeckRules.GROUP_SIZES.forEachIndexed { index, size -> if (index > 0) HorizontalDivider(color = Color(0xFF1C1C1F), thickness = 1.dp)
                    val selected = settings.groupSize == size
                    val interaction = remember(size) { MutableInteractionSource() }
                    Row( Modifier.fillMaxWidth().heightIn(min = 58.dp).background(pressColor(interaction, Color.Transparent)).selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.RadioButton, onClick = { vm.setGroupSize(size) }).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, ) {
                        Box(Modifier.size(22.dp).clip(CircleShape).border(1.5.dp, if (selected) Color.White else Color(0xFF55555B), CircleShape), Alignment.Center) {
                            if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White))
                        }
                        Spacer(Modifier.width(14.dp)); Text("$size 张", style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = Color.White))
                    }
                }
            }
        }
    }
}
@Composable private fun SettingsRow(@DrawableRes iconRes: Int, title: String, value: String? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).background(pressColor(interaction, Color.Transparent)).clickable(interactionSource = interaction, indication = null, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(7.dp)).background(AppColors.IconTile), contentAlignment = Alignment.Center) {
            Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp)); Text(title, style = AppTextStyles.RowTitle, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"))
        Spacer(Modifier.width(6.dp)); Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(18.dp), tint = AppColors.TextMeta)
    }
}
@Composable fun FoldersScreen(vm: AppViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val folders by vm.folders.collectAsState()
    val allIds = remember(folders) { folders.map { it.bucketId }.toSet() }
    val selected = if (!settings.scopeConfigured) allIds else settings.selectedFolders
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("文件夹", onBack, actions = {
            if (selected.size < folders.size) HeaderTextAction("全选") { vm.setFolders(allIds) }
            if (selected.isNotEmpty() && folders.isNotEmpty()) HeaderTextAction("清空") { vm.setFolders(emptySet()) }
        })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp)) {
            if (folders.isEmpty()) Text("相册里还没有照片", style = AppTextStyles.Secondary, modifier = Modifier.padding(20.dp))
            if (folders.isNotEmpty() && selected.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).padding(16.dp)) {
                    Text("当前未选择任何文件夹，无法浏览照片。", style = AppTextStyles.Secondary); Spacer(Modifier.height(12.dp))
                    PrimaryButton("全选文件夹", onClick = { vm.setFolders(allIds) })
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                folders.forEach { folder -> val checked = folder.bucketId in selected
                    val interaction = remember(folder.bucketId) { MutableInteractionSource() }
                    Row( Modifier.fillMaxWidth().heightIn(min = 68.dp).clip(RoundedCornerShape(8.dp)).background(pressColor(interaction, AppColors.Surface))
                            .toggleable(value = checked, interactionSource = interaction, indication = null, role = Role.Checkbox, onValueChange = { newValue ->
                                val next = selected.toMutableSet(); if (newValue) next.add(folder.bucketId) else next.remove(folder.bucketId); vm.setFolders(next)
                            }).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, ) {
                        Box(Modifier.size(50.dp).clip(RoundedCornerShape(5.dp)).background(AppColors.SurfaceElevated)) { PhotoThumbnail(folder.cover, Modifier.fillMaxSize()) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(folder.name, style = AppTextStyles.RowTitle); Spacer(Modifier.height(2.dp))
                            Text("${folder.count} 张照片", style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextMeta, fontFeatureSettings = "tnum"))
                        }
                        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (checked) Color.White else Color.Transparent)
                            .border(1.5.dp, if (checked) Color.White else Color(0xFF505056), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                            if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(15.dp), tint = Color(0xFF080808))
                        }
                    }
                }
            }
        }
    }
}
@Composable fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("隐私", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp)) {
            Box(Modifier.size(62.dp).clip(RoundedCornerShape(16.dp)).background(AppColors.IconTileDark), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(29.dp), tint = Color.White)
            }
            Spacer(Modifier.height(20.dp))
            Text("照片只在本机处理", style = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary))
            Spacer(Modifier.height(10.dp)); Text("照片只在本机读取，不会上传。", style = AppTextStyles.Secondary); Spacer(Modifier.height(22.dp))
            PrivacyHeading("会读取")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                PrivacyRow(R.drawable.ic_image, "照片与文件夹", Color.White)
                HorizontalDivider(color = Color(0xFF1D1D20), thickness = 1.dp)
                PrivacyRow(R.drawable.ic_info, "拍摄时间、位置", Color.White)
            }
            Spacer(Modifier.height(24.dp)); PrivacyHeading("不会申请")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) { PrivacyRow(R.drawable.ic_x, "网络访问权限", AppColors.TextSecondary) }
        }
    }
}
@Composable private fun PrivacyHeading(text: String) {
    Text(text, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), color = AppColors.TextSecondary), modifier = Modifier.padding(bottom = 7.dp))
}
@Composable private fun PrivacyRow(@DrawableRes iconRes: Int, label: String, tint: Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = tint); Spacer(Modifier.width(11.dp))
        Text(label, style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = AppColors.TextPrimary))
    }
}
@Composable private fun AppLogo(size: Int = 60, iconSize: Int = 29) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(15.dp)).background(AppColors.IconTileDark), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(iconSize.dp), tint = Color.White)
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
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("关于", onBack)
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppLogo(); Spacer(Modifier.height(20.dp))
            Text("流", style = TextStyle(fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight(680), color = AppColors.TextPrimary))
            Spacer(Modifier.height(8.dp))
            Text(if (versionName.isBlank()) "版本" else "版本 $versionName", style = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"))
            Spacer(Modifier.height(28.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface).padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(CleanupStatsRules.summaryLine(total), style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(550), color = AppColors.TextPrimary, fontFeatureSettings = "tnum"))
                Spacer(Modifier.height(4.dp))
                Text(CleanupStatsRules.CALIBER_NOTE, style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextMeta))
                Spacer(Modifier.height(8.dp))
                Text("今年 ${year.count} 张 · 本月 ${month.count} 张", style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextSecondary, fontFeatureSettings = "tnum"))
            }
            Spacer(Modifier.weight(1f))
            Text("离线城市数据：GeoNames · CC BY 4.0", style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, color = AppColors.TextMeta), modifier = Modifier.navigationBarsPadding().padding(bottom = 28.dp))
        }
    }
}
@Composable fun WelcomeScreen(onContinue: () -> Unit, onSkip: () -> Unit) {
    Column(Modifier.fillMaxSize().background(AppColors.Background).systemBarsPadding().padding(start = 26.dp, end = 26.dp, top = 34.dp, bottom = 20.dp)) {
        AppLogo(); Spacer(Modifier.height(34.dp))
        Text("访问相册", style = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight(700), color = AppColors.TextPrimary))
        Spacer(Modifier.height(14.dp))
        Text("照片只在本机读取，不会上传。", style = TextStyle(fontSize = 16.sp, lineHeight = 25.sp, color = AppColors.TextSecondary))
        Spacer(Modifier.weight(1f)); PrimaryButton("继续", onClick = onContinue); Spacer(Modifier.height(5.dp))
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
    Column(Modifier.fillMaxSize().background(AppColors.Background)) {
        PageHeader("手势说明", onDismiss)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)) {
                guideItems.forEachIndexed { index, (iconRes, text) ->
                    if (index > 0) HorizontalDivider(color = AppColors.Divider, thickness = 1.dp)
                    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(7.dp)).background(AppColors.IconTile), contentAlignment = Alignment.Center) {
                            Icon(painterResource(iconRes), null, Modifier.size(18.dp), tint = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(text, style = AppTextStyles.RowTitle)
                    }
                }
            }
        }
    }
}
private fun appVersionName(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
