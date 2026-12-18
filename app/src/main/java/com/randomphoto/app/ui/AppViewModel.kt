package com.randomphoto.app.ui
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlin.random.Random
import kotlin.math.roundToInt
data class ToastState(val message: String, val actionLabel: String? = null, val serial: Long = 0L)
enum class PhotoNav { NONE, NEXT, PREV, GROUP, RESTORE }
private data class UndoState(val photoId: Long, val index: Int)
data class GroupsUiState(val indexing: Boolean = true, val groups: List<GroupUiItem> = emptyList())
data class SimilarGroupUi(val photoIds: List<Long>, val timeMs: Long, val photos: List<PhotoEntity>)
data class CleanupUiState(val ready: Boolean = false, val categories: List<CleanupCategory> = emptyList(), val similarIndexing: Boolean = false, val similarGroups: List<SimilarGroupUi> = emptyList())
data class GroupUiItem(val group: PhotoGroup, val cover: PhotoEntity?, val isAnniversary: Boolean = false) {
    val title: String get() = group.title
    val photoIds: List<Long> get() = group.photoIds
}
data class ActiveGroupUiState(val title: String, val seen: Int, val total: Int, val position: Int = 0)
/** 当前张固定顺序下的相邻张（prev = 下滑方向，next = 上滑方向）；边界为 null。 */
data class PhotoNeighbors(val prev: PhotoEntity? = null, val next: PhotoEntity? = null)
data class FolderUiItem(val bucketId: String, val name: String, val count: Int, val cover: PhotoEntity)
private data class ActiveGroupInfo(val title: String, val ids: List<Long>)
private data class ScopeParams(val allScope: Boolean, val buckets: List<String>)
private data class PreparedNextGroup(val deck: List<Long>?, val startPos: Int, val size: Int, val ids: List<Long>, val photos: List<PhotoEntity?>)
private sealed interface SessionOp { data class Save(val state: SessionState) : SessionOp; data object Clear : SessionOp }
@OptIn(ExperimentalCoroutinesApi::class) class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)
    private val repo = PhotoRepository(application)
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()
    private fun <T> Flow<T>.state(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)
    /** 轻量计数流：首页不再持续收集整张 photo 表，避免索引/待删除变更触发重组风暴。 */
    val hasPhotos: StateFlow<Boolean> = repo.observePhotoCount().map { it > 0 }.distinctUntilChanged().state(false)
    val hasScopedPhotos: StateFlow<Boolean> = combine(_settings, repo.observePhotoCount().distinctUntilChanged()) { s, total -> s to total }.flatMapLatest { (s, total) -> val scope = scopeParams(s)
            if (total == 0) flowOf(false) else repo.observeScopeCount(scope.allScope, scope.buckets).map { it > 0 }.distinctUntilChanged()
        }.state(false)
    val pendingCount: StateFlow<Int> = repo.pendingCount.state(0)
    val pendingPhotos: StateFlow<List<PhotoEntity>> = repo.pendingPhotos.state(emptyList())
    val cleanupStats: StateFlow<List<CleanupStatEntity>> = repo.cleanupStats.state(emptyList())
    /** 文件夹聚合在后台线程计算，设置页/文件夹页订阅时才收集照片表。 */
    val folders: StateFlow<List<FolderUiItem>> = repo.photos.map { photos ->
        photos.groupBy { it.bucketId }.map { (id, list) -> FolderUiItem(id, list.first().folder, list.size, list.maxByOrNull { it.effectiveTimeMs } ?: list.first()) }
            .sortedWith(compareByDescending<FolderUiItem> { it.count }.thenBy { it.name })
    }.flowOn(Dispatchers.Default).distinctUntilChanged().state(emptyList())
    /** 拾忆组只在列表页订阅时计算；索引未完成时直接返回「整理中」，避免每批写回重算全部分组。 */
    val groupsState: StateFlow<GroupsUiState> = repo.observeUnindexedCount().flatMapLatest { unindexed -> if (unindexed > 0) flowOf(GroupsUiState(indexing = true))
        else combine(repo.photos, repo.pendingIdsFlow, _settings) { all, pendingRaw, s -> val pendingIds = pendingRaw.toHashSet()
            val scoped = all.filter { it.id !in pendingIds && inScope(it, s) }
            val byId = scoped.associateBy { it.id }
            val groupPhotos = scoped.map { GroupPhoto(it.id, it.city, it.effectiveTimeMs) }
            val anniversary = AnniversaryRules.group(groupPhotos, java.time.LocalDate.now())
            val groups = listOfNotNull(anniversary) + GroupingRules.group(groupPhotos)
            GroupsUiState(false, groups.map { g -> GroupUiItem(g, g.photoIds.firstOrNull()?.let { byId[it] }, isAnniversary = g === anniversary) })
        }
    }.flowOn(Dispatchers.Default).state(GroupsUiState())
    /** 相似照片清理分类：只读元数据（路径/大小），不依赖 EXIF 索引；dHash 索引未完成时连拍·相似显示「整理中」，不计算聚类。 */
    val cleanupState: StateFlow<CleanupUiState> = combine(repo.photos, repo.pendingIdsFlow, _settings, repo.unindexedHashCount) { all, pendingRaw, s, unindexedHashes ->
        val pending = pendingRaw.toHashSet(); val allScope = !s.scopeConfigured; val buckets = if (s.scopeConfigured) s.selectedFolders else emptySet()
        val photos = all.map { CleanupPhoto(it.id, it.bucketId, it.relativePath, it.folder, it.displayName, it.size, it.effectiveTimeMs) }
        val categories = CleanupRules.categorize(photos, pending, allScope, buckets)
        val indexing = unindexedHashes > 0
        val groups = if (indexing) emptyList() else {
            val byId = all.associateBy { it.id }
            val similarPhotos = all.map { SimilarPhoto(it.id, it.bucketId, it.width, it.height, it.size, it.effectiveTimeMs, it.dHash) }
            SimilarRules.cluster(similarPhotos, pending, allScope, buckets).map { g -> SimilarGroupUi(g.photoIds, g.timeMs, g.photoIds.mapNotNull { byId[it] }) }
        }
        CleanupUiState(true, categories, indexing, groups)
    }.flowOn(Dispatchers.Default).distinctUntilChanged().state(CleanupUiState())
    private val _currentId = MutableStateFlow<Long?>(null)
    private val _currentPhoto = MutableStateFlow<PhotoEntity?>(null)
    val currentPhoto: StateFlow<PhotoEntity?> = _currentPhoto.asStateFlow()
    private val _nav = MutableStateFlow(PhotoNav.NONE)
    val nav: StateFlow<PhotoNav> = _nav.asStateFlow()
    private val _bounds = MutableStateFlow(true to true)
    val navBounds: StateFlow<Pair<Boolean, Boolean>> = _bounds.asStateFlow()
    private val _neighbors = MutableStateFlow(PhotoNeighbors())
    val neighbors: StateFlow<PhotoNeighbors> = _neighbors.asStateFlow()
    private fun updateNeighborsLocked() {
        val curId = _currentId.value
        val prevId: Long?; val nextId: Long?
        if (curId == null) { prevId = null; nextId = null }
        else if (activeGroupInfo != null) {
            val seq = memorySequence
            prevId = seq?.peekPrev(::usableMemory); nextId = seq?.peekNext(::usableMemory)
        } else if (!inSummary && groupIds.isNotEmpty()) {
            val p = DeckSessionRules.prevUsableIndex(groupIds, currentIndex, ::usableRandom)
            val n = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
            prevId = if (p >= 0) groupIds[p] else null; nextId = if (n >= 0) groupIds[n] else null
        } else { prevId = null; nextId = null }
        val photos = if (activeGroupInfo != null) memoryPhotosById else groupPhotoById
        _neighbors.value = PhotoNeighbors(
            prev = prevId?.takeIf { it != curId }?.let { photos[it] },
            next = nextId?.takeIf { it != curId }?.let { photos[it] },
        )
    }
    private fun setCurrent(photo: PhotoEntity?, nav: PhotoNav = PhotoNav.NONE) {
        _currentId.value = photo?.id; _nav.value = nav
        _bounds.value = if (photo == null) false to false else activeGroupInfo?.let { g -> g.ids.any(::usableMemory).let { it to it } }
            ?: ((DeckSessionRules.prevUsableIndex(groupIds, currentIndex, ::usableRandom) >= 0) to (DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom) >= 0))
        updateNeighborsLocked()
        _currentPhoto.value = photo
    }
    private val _streamReady = MutableStateFlow(false)
    val streamReady: StateFlow<Boolean> = _streamReady.asStateFlow()
    private val _upcoming = MutableStateFlow<List<PhotoEntity>>(emptyList())
    val upcoming: StateFlow<List<PhotoEntity>> = _upcoming.asStateFlow()
    private val _toast = MutableStateFlow<ToastState?>(null)
    val toast: StateFlow<ToastState?> = _toast.asStateFlow()
    @Volatile private var undoState: UndoState? = null
    private val _activeGroup = MutableStateFlow<ActiveGroupUiState?>(null)
    val activeGroup: StateFlow<ActiveGroupUiState?> = _activeGroup.asStateFlow()
    private val _summary = MutableStateFlow<GroupSummary?>(null)
    val summary: StateFlow<GroupSummary?> = _summary.asStateFlow()
    private val streamMutex = Mutex()
    private val syncMutex = Mutex()
    private var initialized = false
    // 随机分组牌堆会话
    private var deckIds: List<Long> = emptyList(); private var groupStartPos = 0; private var groupSizeLocked = 0
    private var groupIds: List<Long> = emptyList(); private var groupPhotoById: Map<Long, PhotoEntity> = emptyMap()
    private var currentIndex = 0; private val viewedPositions = HashSet<Int>(); private var lastViewedPhotoId: Long? = null
    private var inSummary = false; private var pendingIds = HashSet<Long>()
    // 下一组预计算
    private var nextGroup: PreparedNextGroup? = null; private val prepLock = Any()
    @Volatile private var nextRoundEpoch = 0; @Volatile private var nextRoundPrepared: List<Long>? = null
    private var nextRoundJob: Job? = null
    private var fixedSource: List<Long>? = null; private var fixedBoundary: Long? = null; private var fixedPending: Set<Long>? = null; private var fixedDeck: List<Long>? = null
    // 拾忆组固定顺序会话
    private var activeGroupInfo: ActiveGroupInfo? = null; private var memorySequence: MemoryGroupSequence? = null
    private var memoryPhotosById: Map<Long, PhotoEntity> = emptyMap()
    private var undoJob: Job? = null; private var toastJob: Job? = null; private var toastSerial = 0L
    private var exifJob: Job? = null; private var hashJob: Job? = null; private var cityJob: Job? = null; private var lastLocationPermission: Boolean? = null
    private var preloadJob: Job? = null
    // 会话持久化单写队列：合并连续滑动产生的 DataStore 写入，不阻塞手势路径
    private val sessionOps = MutableStateFlow<SessionOp?>(null)
    init {
        viewModelScope.launch {
            sessionOps.filterNotNull().collect { op -> if (op is SessionOp.Save) settingsStore.saveSession(op.state) else settingsStore.clearSession() }
        }
        viewModelScope.launch {
            _currentId.flatMapLatest { id -> if (id == null) flowOf(null) else repo.observePhoto(id) }
                .collect { updated -> if (updated != null && updated.id == _currentId.value) _currentPhoto.value = updated }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { new -> val old = _settings.value
                _settings.value = new; _settingsLoaded.value = true
                val scopeChanged = old.scopeConfigured != new.scopeConfigured || old.selectedFolders != new.selectedFolders
                if (initialized && scopeChanged) launchStream { applyScopeChangeLocked() }
                else if (initialized && old.groupSize != new.groupSize) launchStream { onGroupSizeChangedLocked() }
            }
        }
    }
    private fun scopeParams(s: AppSettings) = ScopeParams(!s.scopeConfigured, if (s.scopeConfigured) s.selectedFolders.toList() else emptyList())
    private fun inScope(photo: PhotoEntity, s: AppSettings) = !s.scopeConfigured || photo.bucketId in s.selectedFolders
    private fun queueSession(op: SessionOp) { sessionOps.value = op }
    /** 所有流操作都在 IO 线程执行并串行化，主线程不跑数据库/文件逻辑。 */
    private fun launchStream(block: suspend () -> Unit) {
        viewModelScope.launch { streamMutex.withLock { withContext(Dispatchers.IO) { block() } } }
    }
    /** 授权后进入/回到前台：先元数据快扫，再后台 EXIF 索引；返回前台时增量同步。 */
    fun onPermissionGranted(hasLocationPermission: Boolean) {
        viewModelScope.launch {
            _settings.value = settingsStore.readSettings(); _settingsLoaded.value = true
            val locationJustGranted = hasLocationPermission && lastLocationPermission == false
            lastLocationPermission = hasLocationPermission
            syncMutex.withLock {
                if (!initialized) {
                    val hasLocal = withContext(Dispatchers.IO) { repo.countInScope(true, emptyList()) > 0 }
                    if (hasLocal) {
                        streamMutex.withLock { withContext(Dispatchers.IO) { restoreOrStartLocked() } }
                        initialized = true; _streamReady.value = true
                    }
                }
                val result = repo.syncMetadata() ?: run {
                    if (!initialized) { initialized = true; _streamReady.value = true }
                    return@withLock
                }
                streamMutex.withLock {
                    withContext(Dispatchers.IO) { if (!initialized) { restoreOrStartLocked(); initialized = true } else reconcileAfterSyncLocked() }
                    _streamReady.value = true
                }
                val idsToIndex = withContext(Dispatchers.IO) {
                    val missingCity = repo.idsWithGpsMissingCity()
                    val missingGps = if (locationJustGranted) repo.idsMissingGps() else emptyList()
                    (result + missingCity + missingGps).distinct()
                }
                exifJob?.cancel()
                if (idsToIndex.isNotEmpty()) exifJob = viewModelScope.launch { repo.indexExif(idsToIndex, hasLocationPermission) }
                // 同步后自动启动 dHash 后台索引（增量：新照片/外部修改的 dHashIndexed 重置为 0 会被重新拾取）
                hashJob?.cancel()
                hashJob = viewModelScope.launch { repo.indexDHash() }
                // 数据集版本升级后后台重算存量照片 city（版本一致直接返回；不阻塞浏览）
                cityJob?.cancel()
                cityJob = viewModelScope.launch { repo.recalcCitiesIfNeeded() }
            }
        }
    }
    private suspend fun loadPendingLocked() { pendingIds = repo.pendingIds().toHashSet() }
    private suspend fun loadOrdered(ids: List<Long>): List<PhotoEntity?> {
        if (ids.isEmpty()) return emptyList()
        val byId = repo.getPhotos(ids).associateBy { it.id }
        return ids.map { byId[it] }
    }
    private fun mapOfIds(ids: List<Long>, photos: List<PhotoEntity?>): Map<Long, PhotoEntity> {
        val map = HashMap<Long, PhotoEntity>(ids.size); ids.forEachIndexed { i, id -> photos.getOrNull(i)?.let { map[id] = it } }; return map
    }
    // ---- 随机分组：恢复 / 建轮 / 进组 ----
    private suspend fun restoreOrStartLocked() {
        loadPendingLocked()
        val session = settingsStore.readSession()
        if (session.hasSession && !session.roundPending) {
            val deck = repo.loadDeckIds()
            if (DeckSessionRules.canResume(session.hasSession, session.roundPending, session.groupStartPos, session.groupSize, deck.size)) {
                deckIds = deck; resetPreparedRoundLocked()
                if (showGroupLocked(session.groupStartPos, session.groupSize, session.currentIndex, session.viewedPositions)) {
                    persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked(); return
                }
            }
        }
        deckIds = emptyList(); startNewRoundLocked(session.lastViewedPhotoId)
    }
    private suspend fun startNewRoundLocked(boundary: Long?) {
        clearSummaryAndUndoLocked(); resetPreparedRoundLocked()
        val scope = scopeParams(_settings.value)
        val deck = DeckRules.newRound(repo.scopeIds(scope.allScope, scope.buckets), pendingIds, boundary, Random.Default)
        repo.replaceDeck(deck); deckIds = deck
        if (deck.isEmpty() || !showGroupLocked(0, minOf(_settings.value.groupSize, deck.size), 0, emptySet())) {
            if (deck.isEmpty()) clearRandomGroupStateLocked()
            queueSession(SessionOp.Clear); updateUpcomingLocked(); return
        }
        persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    private fun clearRandomGroupStateLocked() {
        deckIds = emptyList(); groupStartPos = 0; groupSizeLocked = 0; groupIds = emptyList(); groupPhotoById = emptyMap()
        currentIndex = 0; viewedPositions.clear(); lastViewedPhotoId = null; inSummary = false; _summary.value = null; setCurrent(null)
    }
    private fun usableRandom(id: Long): Boolean = groupPhotoById.containsKey(id) && id !in pendingIds
    /** 按已锁定的 deck 切片进入一组；外部删除/待删照片跳过；返回是否找到可展示照片。 */
    private suspend fun showGroupLocked( startPos: Int, size: Int, savedIndex: Int = 0, savedViewed: Set<Int> = emptySet(),
        preloadedIds: List<Long>? = null, preloadedPhotos: List<PhotoEntity?>? = null, nav: PhotoNav = PhotoNav.NONE, ): Boolean {
        val setting = _settings.value.groupSize
        var pos = startPos; var sz = size; var idx = savedIndex; var viewed = savedViewed; var ids = preloadedIds; var photos = preloadedPhotos
        while (true) {
            val slice = ids ?: DeckRules.slice(deckIds, pos, sz)
            val ps = if (photos != null && photos.size == slice.size) photos else loadOrdered(slice)
            val map = HashMap<Long, PhotoEntity>(slice.size); slice.forEachIndexed { i, id -> ps.getOrNull(i)?.let { map[id] = it } }
            groupPhotoById = map
            val first = DeckSessionRules.resumeIndex(slice, idx, ::usableRandom)
            if (first >= 0) {
                groupStartPos = pos; groupSizeLocked = slice.size; groupIds = slice; currentIndex = first
                viewedPositions.clear(); viewedPositions.addAll(DeckSessionRules.viewedAfterResume(viewed, slice, first))
                inSummary = false; _summary.value = null
                val photo = map.getValue(slice[first]); lastViewedPhotoId = photo.id; setCurrent(photo, nav); return true
            }
            val nextPos = pos + slice.size
            if (slice.isEmpty() || nextPos >= deckIds.size || nextPos <= pos) {
                groupStartPos = pos; groupSizeLocked = slice.size; groupIds = slice; currentIndex = 0
                viewedPositions.clear(); inSummary = false; _summary.value = null; setCurrent(null); return false
            }
            pos = nextPos; sz = minOf(setting, deckIds.size - pos); idx = 0; viewed = emptySet(); ids = null; photos = null
        }
    }
    private fun persistRandomSessionLocked() {
        if (activeGroupInfo != null || groupIds.isEmpty()) return
        queueSession(SessionOp.Save(SessionState( groupStartPos = groupStartPos, groupSize = groupSizeLocked, currentIndex = currentIndex,
            viewedPositions = viewedPositions.toSet(), lastViewedPhotoId = lastViewedPhotoId, roundPending = false, hasSession = true, )))
    }
    private fun isLastGroupOfDeck(): Boolean = groupStartPos + groupSizeLocked >= deckIds.size
    // ---- 随机分组：下一组预计算 ----
    private fun resetPreparedRoundLocked() {
        synchronized(prepLock) { nextRoundEpoch++; nextRoundPrepared = null; nextRoundJob?.cancel(); nextRoundJob = null }
        fixedSource = null; fixedBoundary = null; fixedPending = null; fixedDeck = null; nextGroup = null
    }
    private fun launchPrepareNextRoundLocked() {
        if (nextRoundJob?.isActive == true || nextRoundPrepared != null) return
        val epoch = synchronized(prepLock) { ++nextRoundEpoch }
        val scope = scopeParams(_settings.value)
        nextRoundJob = viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                val ids = repo.scopeIds(scope.allScope, scope.buckets)
                if (ids.isEmpty()) emptyList() else DeckRules.shuffle(ids, null, Random.Default)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            synchronized(prepLock) { if (epoch != nextRoundEpoch) return@launch; nextRoundPrepared = result }
            launchStream {
                if (epoch != nextRoundEpoch || activeGroupInfo != null || deckIds.isEmpty() || !isLastGroupOfDeck()) return@launchStream
                val setting = _settings.value.groupSize
                val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
                if (target.needsNewRound) { ensureNextPreviewLocked(target, setting); if (inSummary || isAtTailLocked()) updateUpcomingLocked() }
            }
        }
    }
    private fun resolveNextRoundDeckLocked(): List<Long>? {
        val raw = nextRoundPrepared ?: return null
        if (fixedSource === raw && fixedBoundary == lastViewedPhotoId && fixedPending == pendingIds) return fixedDeck
        val fixed = DeckRules.ensureBoundary(DeckRules.candidates(raw, pendingIds), lastViewedPhotoId, Random.Default)
        fixedSource = raw; fixedBoundary = lastViewedPhotoId; fixedPending = pendingIds.toSet(); fixedDeck = fixed; return fixed
    }
    private suspend fun ensureNextPreviewLocked(target: GroupTarget, setting: Int) {
        if (!target.needsNewRound) {
            val ex = nextGroup
            if (ex == null || ex.deck != null || ex.startPos != target.startPos || ex.ids != target.ids || ex.photos.size != target.ids.size)
                nextGroup = PreparedNextGroup(null, target.startPos, target.size, target.ids, loadOrdered(target.ids))
            return
        }
        val resolved = resolveNextRoundDeckLocked()
        if (resolved == null) { nextGroup = null; return }
        val size = minOf(DeckRules.normalizeGroupSize(setting), resolved.size)
        val ids = if (size <= 0) emptyList() else resolved.subList(0, size).toList()
        val ex = nextGroup
        val photos = if (ex != null && ex.deck === resolved && ex.ids == ids && ex.photos.size == ids.size) ex.photos else loadOrdered(ids)
        nextGroup = PreparedNextGroup(resolved, 0, size, ids, photos)
    }
    private suspend fun refreshNextPreviewLocked() {
        if (activeGroupInfo != null) return
        val setting = _settings.value.groupSize
        val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
        if (target.needsNewRound) launchPrepareNextRoundLocked()
        ensureNextPreviewLocked(target, setting)
    }
    private fun nextGroupFirstPhotoLocked(): PhotoEntity? = nextGroup?.let { ng -> ng.ids.indices.firstNotNullOfOrNull { i -> ng.photos.getOrNull(i)?.takeIf { it.id !in pendingIds } }
    }
    private fun isAtTailLocked(): Boolean = activeGroupInfo == null && (groupIds.isEmpty() || DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom) < 0)
    private fun updateUpcomingLocked() {
        updateNeighborsLocked()
        if (activeGroupInfo != null) { _upcoming.value = emptyList(); return }
        if (inSummary) { _upcoming.value = listOfNotNull(nextGroupFirstPhotoLocked()); return }
        if (deckIds.isEmpty()) { _upcoming.value = emptyList(); return }
        val out = ArrayList<PhotoEntity>(); var i = currentIndex + 1
        while (i < groupIds.size && out.size < 2) { val id = groupIds[i]; if (id !in pendingIds) groupPhotoById[id]?.let { out.add(it) }; i++ }
        if (out.isEmpty()) nextGroupFirstPhotoLocked()?.let { out.add(it) }
        _upcoming.value = out.distinctBy { it.id }.take(3)
    }
    private suspend fun afterRandomCurrentChangeLocked() {
        if (isAtTailLocked()) refreshNextPreviewLocked()
        updateUpcomingLocked()
    }
    // ---- 随机分组：组内浏览 / 总结 ----
    private suspend fun enterSummaryLocked(lastPhotoId: Long?) {
        inSummary = true
        val id = lastPhotoId ?: _currentId.value
        if (id != null) lastViewedPhotoId = id
        _summary.value = DeckSessionRules.summary(groupIds, groupSizeLocked, viewedPositions, pendingIds)
        val setting = _settings.value.groupSize
        val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
        if (!target.needsNewRound) queueSession(SessionOp.Save(SessionState(target.startPos, target.size, 0, emptySet(), lastViewedPhotoId, false, true)))
        else {
            queueSession(SessionOp.Save(SessionState(0, 0, 0, emptySet(), lastViewedPhotoId, true, true)))
            launchPrepareNextRoundLocked()
        }
        ensureNextPreviewLocked(target, setting); updateUpcomingLocked()
    }
    fun nextGroupFromSummary() {
        Log.i("FlowPerf", "summary_click")
        launchStream { nextGroupFromSummaryLocked() }
    }
    /** 漫游顶栏「流」：立即放弃当前组进入下一组，不展示总结页；拾忆模式不触发。 */
    fun skipToNextGroup() {
        Log.i("FlowPerf", "refresh_group_click")
        launchStream {
            if (!DeckSessionRules.canRefreshRoving(activeGroupInfo != null) || inSummary || deckIds.isEmpty() || groupIds.isEmpty()) return@launchStream
            advanceRandomGroupLocked()
            preloadNewGroupFirstLocked(_currentPhoto.value)
        }
    }
    private fun preloadNewGroupFirstLocked(photo: PhotoEntity?) {
        val target = photo ?: return
        preloadJob?.cancel(); preloadJob = null
        val app = getApplication<Application>()
        val config = app.resources.configuration
        val density = app.resources.displayMetrics.density
        val widthPx = (config.screenWidthDp * density).roundToInt(); val heightPx = (config.screenHeightDp * density).roundToInt()
        if (widthPx <= 0 || heightPx <= 0) return
        if (PhotoHdrDecoder.isHdrCandidate(target)) preloadJob = viewModelScope.launch(Dispatchers.IO) { PhotoHdrDecoder.decode(app, target, widthPx, heightPx) }
        else PhotoImageSupport.prefetch(app, listOf(target), widthPx, heightPx)
    }
    private suspend fun nextGroupFromSummaryLocked() {
        if (!inSummary) return
        advanceRandomGroupLocked()
    }
    private suspend fun advanceRandomGroupLocked() {
        val setting = _settings.value.groupSize
        val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
        if (target.needsNewRound && (nextGroup == null || nextGroup?.deck == null)) {
            launchPrepareNextRoundLocked()
            if (nextRoundPrepared == null) nextRoundJob?.join()
            if (nextRoundPrepared == null) {
                val scope = scopeParams(_settings.value)
                val result = DeckRules.newRound(repo.scopeIds(scope.allScope, scope.buckets), pendingIds, lastViewedPhotoId, Random.Default)
                synchronized(prepLock) { nextRoundPrepared = result }
            }
            ensureNextPreviewLocked(target, setting)
        }
        if (nextGroup == null) ensureNextPreviewLocked(target, setting)
        val ng = nextGroup ?: return
        clearUndoAndToastOnlyLocked(); inSummary = false; _summary.value = null
        if (ng.deck != null) {
            val newDeck = ng.deck; resetPreparedRoundLocked()
            if (newDeck.isEmpty()) { clearRandomGroupStateLocked(); repo.replaceDeck(emptyList()); queueSession(SessionOp.Clear); updateUpcomingLocked(); return }
            deckIds = newDeck
            if (!showGroupLocked(0, ng.size, 0, emptySet(), ng.ids, ng.photos, PhotoNav.GROUP)) { queueSession(SessionOp.Clear); updateUpcomingLocked(); return }
            repo.replaceDeck(newDeck)
        } else if (!showGroupLocked(ng.startPos, ng.size, 0, emptySet(), ng.ids, ng.photos, PhotoNav.GROUP)) { queueSession(SessionOp.Clear); updateUpcomingLocked(); return }
        persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    private fun moveToIndexLocked(idx: Int, nav: PhotoNav = PhotoNav.NONE): Boolean {
        currentIndex = idx; viewedPositions.add(idx)
        val photo = groupPhotoById[groupIds[idx]] ?: return false
        lastViewedPhotoId = photo.id; setCurrent(photo, nav); return true
    }
    // ---- 浏览导航 / 待删除标记 / 撤销 ----
    fun goNext() = launchStream {
        if (activeGroupInfo != null) { memoryMoveLocked(true); return@launchStream }
        if (inSummary) return@launchStream
        val curId = _currentId.value ?: return@launchStream
        val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
        if (nextIdx < 0) { enterSummaryLocked(curId); return@launchStream }
        if (!moveToIndexLocked(nextIdx, PhotoNav.NEXT)) return@launchStream
        persistRandomSessionLocked(); afterRandomCurrentChangeLocked()
    }
    fun goPrev() = launchStream {
        if (activeGroupInfo != null) { memoryMoveLocked(false); return@launchStream }
        if (inSummary) return@launchStream
        val prevIdx = DeckSessionRules.prevUsableIndex(groupIds, currentIndex, ::usableRandom)
        if (prevIdx < 0 || !moveToIndexLocked(prevIdx, PhotoNav.PREV)) return@launchStream
        persistRandomSessionLocked(); afterRandomCurrentChangeLocked()
    }
    fun markPending(photoId: Long) = launchStream {
        if (_currentId.value != photoId || photoId in pendingIds) return@launchStream
        if (activeGroupInfo != null) { markMemoryPendingLocked(photoId); return@launchStream }
        if (inSummary) return@launchStream
        val markedIdx = if (groupIds.getOrNull(currentIndex) == photoId) currentIndex else groupIds.indexOf(photoId)
        if (markedIdx < 0) return@launchStream
        repo.addPending(photoId); pendingIds.add(photoId); viewedPositions.add(markedIdx); lastViewedPhotoId = photoId
        val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, markedIdx, ::usableRandom)
        if (nextIdx < 0) {
            currentIndex = markedIdx; enterSummaryLocked(photoId)
            registerUndoLocked(photoId, markedIdx); showToastLocked("已移到待删除", "撤销", UNDO_MILLIS)
        } else {
            moveToIndexLocked(nextIdx, PhotoNav.NEXT); persistRandomSessionLocked(); registerUndoLocked(photoId, markedIdx)
            showToastLocked("已移到待删除", "撤销", UNDO_MILLIS); afterRandomCurrentChangeLocked()
        }
    }
    private suspend fun markMemoryPendingLocked(photoId: Long) {
        repo.addPending(photoId); pendingIds.add(photoId)
        val seq = memorySequence ?: return
        setCurrent(seq.next(::usableMemory)?.let { memoryPhotosById[it] }, PhotoNav.NEXT)
        updateMemoryGroupStateLocked(); registerUndoLocked(photoId, seq.index); showToastLocked("已移到待删除", "撤销", UNDO_MILLIS)
    }
    private fun registerUndoLocked(photoId: Long, index: Int) {
        undoState = UndoState(photoId, index); undoJob?.cancel()
        undoJob = viewModelScope.launch { delay(UNDO_MILLIS); if (undoState?.photoId == photoId && undoState?.index == index) undoState = null }
    }
    private fun clearUndoAndToastOnlyLocked() { undoJob?.cancel(); undoJob = null; undoState = null; clearToastLocked() }
    private fun clearSummaryAndUndoLocked() { inSummary = false; _summary.value = null; clearUndoAndToastOnlyLocked() }
    private fun clearToastLocked() { toastJob?.cancel(); toastJob = null; _toast.value = null }
    fun undoLastMark(onDone: () -> Unit = {}) = launchStream {
        val undo = undoState ?: return@launchStream
        undoJob?.cancel(); undoJob = null; undoState = null; clearToastLocked()
        repo.removePending(undo.photoId); pendingIds.remove(undo.photoId)
        if (activeGroupInfo != null) {
            memorySequence?.restore(undo.photoId, ::usableMemory)?.let { setCurrent(memoryPhotosById[it], PhotoNav.RESTORE) }
            updateMemoryGroupStateLocked(); onDone(); return@launchStream
        }
        if (inSummary) { inSummary = false; _summary.value = null }
        val idx = undo.index.takeIf { groupIds.getOrNull(it) == undo.photoId } ?: groupIds.indexOf(undo.photoId)
        if (idx >= 0 && groupPhotoById.containsKey(undo.photoId)) moveToIndexLocked(idx, PhotoNav.RESTORE)
        persistRandomSessionLocked(); afterRandomCurrentChangeLocked(); onDone()
    }
    fun restorePending(photoId: Long) = launchStream {
        repo.removePending(photoId); pendingIds.remove(photoId)
        if (activeGroupInfo != null) {
            if (_currentId.value == null) {
                val seq = memorySequence ?: return@launchStream
                val restored = if (usableMemory(photoId)) seq.restore(photoId, ::usableMemory) else null
                setCurrent((restored ?: seq.reset(::usableMemory))?.let { memoryPhotosById[it] })
            }
            updateMemoryGroupStateLocked(); return@launchStream
        }
        if (_currentId.value == null) { startNewRoundLocked(lastViewedPhotoId); return@launchStream }
        if (isLastGroupOfDeck()) { resetPreparedRoundLocked(); refreshNextPreviewLocked(); updateUpcomingLocked() }
        else updateNeighborsLocked()
    }
    fun restorePendingBatch(ids: List<Long>) = launchStream {
        if (ids.isEmpty()) return@launchStream
        repo.removePending(ids); pendingIds.removeAll(ids.toHashSet())
        if (activeGroupInfo != null) {
            if (_currentId.value == null) {
                val seq = memorySequence ?: return@launchStream
                val restored = ids.firstOrNull { usableMemory(it) }?.let { seq.restore(it, ::usableMemory) }
                setCurrent((restored ?: seq.reset(::usableMemory))?.let { memoryPhotosById[it] })
            }
            updateMemoryGroupStateLocked(); return@launchStream
        }
        if (_currentId.value == null) { startNewRoundLocked(lastViewedPhotoId); return@launchStream }
        if (isLastGroupOfDeck()) { resetPreparedRoundLocked(); refreshNextPreviewLocked(); updateUpcomingLocked() }
        else updateNeighborsLocked()
    }
    fun onTrashBatchSucceeded(ids: List<Long>, allDone: Boolean) {
        if (ids.isEmpty()) return
        launchStream {
            repo.confirmTrashed(ids); val removed = ids.toHashSet(); pendingIds.removeAll(removed)
            if (activeGroupInfo != null) {
                memoryPhotosById = memoryPhotosById - removed; val curId = _currentId.value
                if ((curId != null && curId in removed) || curId == null) {
                    memorySequence?.let { seq -> setCurrent((if (curId != null) seq.next(::usableMemory) else seq.reset(::usableMemory))?.let { memoryPhotosById[it] })
                    }
                }
                updateMemoryGroupStateLocked()
            } else {
                groupPhotoById = groupPhotoById - removed; val curId = _currentId.value
                if ((curId != null && curId in removed) || curId == null) {
                    val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
                    if (nextIdx >= 0) { if (!moveToIndexLocked(nextIdx)) setCurrent(null); persistRandomSessionLocked() }
                    else if (groupIds.any(::usableRandom)) enterSummaryLocked(lastViewedPhotoId)
                    else { setCurrent(null); updateUpcomingLocked() }
                }
                if (isLastGroupOfDeck()) { resetPreparedRoundLocked(); refreshNextPreviewLocked() }
                updateUpcomingLocked()
            }
            if (allDone) showToastLocked("已移到系统最近删除", durationMs = 2200L)
        }
    }
    fun onTrashFailed(showFailure: Boolean) { if (showFailure) showToastLocked("无法移入回收站", durationMs = 1800L) }
    private fun showToastLocked(message: String, actionLabel: String? = null, durationMs: Long = 1600L) {
        val serial = ++toastSerial
        toastJob?.cancel(); _toast.value = ToastState(message, actionLabel, serial)
        toastJob = viewModelScope.launch { delay(durationMs); if (_toast.value?.serial == serial) _toast.value = null }
    }
    // ---- 拾忆组浏览（固定顺序，不受每组张数/总结影响） ----
    private fun usableMemory(id: Long): Boolean { val photo = memoryPhotosById[id] ?: return false; return id !in pendingIds && inScope(photo, _settings.value) }
    private fun updateMemoryGroupStateLocked() {
        updateNeighborsLocked()
        val info = activeGroupInfo ?: return; val seq = memorySequence ?: return
        val total = info.ids.count(::usableMemory)
        _activeGroup.value = ActiveGroupUiState(info.title, seq.viewedCount(::usableMemory).coerceAtMost(total), total, seq.position(::usableMemory))
    }
    private fun memoryMoveLocked(forward: Boolean) {
        memorySequence?.let {
            val id = if (forward) it.next(::usableMemory) else it.prev(::usableMemory)
            setCurrent(id?.let { photo -> memoryPhotosById[photo] }, if (forward) PhotoNav.NEXT else PhotoNav.PREV); updateMemoryGroupStateLocked()
        }
    }
    private suspend fun reconcileMemoryGroupLocked() {
        val info = activeGroupInfo ?: return; val seq = memorySequence ?: return
        memoryPhotosById = mapOfIds(info.ids, loadOrdered(info.ids))
        val cur = seq.current(); if (cur == null || !usableMemory(cur)) setCurrent(seq.next(::usableMemory)?.let { memoryPhotosById[it] })
        updateMemoryGroupStateLocked()
    }
    fun openGroup(title: String, photoIds: List<Long>, startPhotoId: Long? = null) = launchStream {
        clearUndoAndToastOnlyLocked(); activeGroupInfo = ActiveGroupInfo(title, photoIds)
        memoryPhotosById = mapOfIds(photoIds, loadOrdered(photoIds))
        val seq = MemoryGroupSequence(photoIds); memorySequence = seq; _upcoming.value = emptyList()
        setCurrent(seq.reset(::usableMemory, startPhotoId)?.let { memoryPhotosById[it] }); updateMemoryGroupStateLocked()
    }
    fun closeGroup() = launchStream {
        if (activeGroupInfo == null) return@launchStream
        activeGroupInfo = null; memorySequence = null; memoryPhotosById = emptyMap(); _activeGroup.value = null; _upcoming.value = emptyList()
        clearUndoAndToastOnlyLocked(); loadPendingLocked()
        if (deckIds.isEmpty()) { startNewRoundLocked(lastViewedPhotoId); return@launchStream }
        groupPhotoById = mapOfIds(groupIds, loadOrdered(groupIds))
        val savedId = groupIds.getOrNull(currentIndex)?.takeIf(::usableRandom)
        if (savedId != null) { lastViewedPhotoId = savedId; setCurrent(groupPhotoById[savedId]) }
        else {
            val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom).takeIf { it >= 0 }
                ?: groupIds.indices.firstOrNull { usableRandom(groupIds[it]) } ?: -1
            if (nextIdx >= 0) moveToIndexLocked(nextIdx)
            else if (groupIds.any(::usableRandom)) { enterSummaryLocked(lastViewedPhotoId); return@launchStream }
            else setCurrent(null)
        }
        persistRandomSessionLocked()
        if (isLastGroupOfDeck()) resetPreparedRoundLocked() else nextGroup = null
        refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    // ---- 范围 / 同步 ----
    private suspend fun applyScopeChangeLocked() {
        loadPendingLocked(); val boundary = lastViewedPhotoId
        if (activeGroupInfo != null) { activeGroupInfo = null; memorySequence = null; memoryPhotosById = emptyMap(); _activeGroup.value = null; _upcoming.value = emptyList() }
        deckIds = emptyList(); startNewRoundLocked(boundary)
    }
    private suspend fun onGroupSizeChangedLocked() {
        if (activeGroupInfo != null) return
        refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    private suspend fun reconcileAfterSyncLocked() {
        loadPendingLocked()
        if (activeGroupInfo != null) { reconcileMemoryGroupLocked(); return }
        if (inSummary) return
        if (deckIds.isEmpty()) { startNewRoundLocked(lastViewedPhotoId); return }
        groupPhotoById = mapOfIds(groupIds, loadOrdered(groupIds))
        val curId = _currentId.value
        if (curId == null || !usableRandom(curId)) {
            if (groupIds.none(::usableRandom)) {
                val nextStart = groupStartPos + groupSizeLocked
                if (nextStart < deckIds.size) {
                    val size = minOf(_settings.value.groupSize, deckIds.size - nextStart)
                    if (showGroupLocked(nextStart, size)) { persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked(); return }
                }
                startNewRoundLocked(lastViewedPhotoId); return
            }
            val nextIdx = if (curId != null) DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
            else groupIds.indices.firstOrNull { usableRandom(groupIds[it]) } ?: -1
            if (nextIdx >= 0) { moveToIndexLocked(nextIdx); persistRandomSessionLocked() }
            else { enterSummaryLocked(lastViewedPhotoId); return }
        }
        if (isLastGroupOfDeck()) resetPreparedRoundLocked() else nextGroup = null
        refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    // ---- 设置 ----
    fun setGroupSize(size: Int) { viewModelScope.launch { settingsStore.setGroupSize(size) } }
    fun setFolders(folders: Set<String>) { sessionOps.value = SessionOp.Clear; viewModelScope.launch { settingsStore.setSelectedFolders(folders) } }
    fun markWelcomeDone() { viewModelScope.launch { settingsStore.setWelcomeDone() } }
    fun markGuideSeen() { viewModelScope.launch { settingsStore.setGuideSeen() } }
    fun showMessage(message: String) { showToastLocked(message, durationMs = 1600L) }
    companion object { const val UNDO_MILLIS = 3000L }
}
