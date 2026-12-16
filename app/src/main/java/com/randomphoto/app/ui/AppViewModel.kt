package com.randomphoto.app.ui
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.randomphoto.app.data.*
import com.randomphoto.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
data class ToastState(val message: String, val actionLabel: String? = null, val serial: Long = 0L)
data class UndoState(val photoId: Long, val index: Int, val fromSummary: Boolean)
data class GroupsUiState(val indexing: Boolean = true, val groups: List<GroupUiItem> = emptyList())
data class GroupUiItem(val title: String, val photoIds: List<Long>, val cover: PhotoEntity?)
data class ActiveGroupUiState(val title: String, val seen: Int, val total: Int)
data class FolderUiItem(val bucketId: String, val name: String, val count: Int, val cover: PhotoEntity)
private data class ActiveGroupInfo(val title: String, val ids: List<Long>)
private data class ScopeParams(val allScope: Boolean, val buckets: List<String>)
private data class PreparedNextGroup(val deck: List<Long>?, val startPos: Int, val size: Int, val ids: List<Long>, val photos: List<PhotoEntity?>)
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)
    private val repo = PhotoRepository(application)
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()
    /** 轻量计数流：首页不再持续收集整张 photo 表，避免索引/待删除变更触发重组风暴。 */
    val hasPhotos: StateFlow<Boolean> = repo.observePhotoCount().map { it > 0 }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hasScopedPhotos: StateFlow<Boolean> =
        combine(_settings, repo.observePhotoCount().distinctUntilChanged()) { s, total -> s to total }
            .flatMapLatest { (s, total) ->
                if (total == 0) flowOf(false) else {
                    val scope = scopeParams(s)
                    repo.observeScopeCount(scope.allScope, scope.buckets).map { it > 0 }.distinctUntilChanged()
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val indexing: StateFlow<Boolean> = repo.observeUnindexedCount().map { it > 0 }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val pendingCount: StateFlow<Int> = repo.pendingCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val pendingPhotos: StateFlow<List<PhotoEntity>> =
        repo.pendingPhotos.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** 文件夹聚合在后台线程计算，设置页/文件夹页订阅时才收集照片表。 */
    val folders: StateFlow<List<FolderUiItem>> = repo.photos.map { photos ->
        photos.groupBy { it.bucketId }.map { (id, list) ->
            FolderUiItem(id, list.first().folder, list.size, list.maxByOrNull { it.effectiveTimeMs } ?: list.first())
        }.sortedWith(compareByDescending<FolderUiItem> { it.count }.thenBy { it.name })
    }.flowOn(Dispatchers.Default).distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** 回忆组只在列表页订阅时计算。 */
    val groupsState: StateFlow<GroupsUiState> =
        combine(repo.photos, repo.pendingIdsFlow, _settings) { all, pendingIdsRaw, s ->
            val pendingIds = pendingIdsRaw.toHashSet()
            val scoped = all.filter { it.id !in pendingIds && inScope(it, s) }
            val byId = scoped.associateBy { it.id }
            val groups = GroupingRules.group(scoped.map { GroupPhoto(it.id, it.city, it.effectiveTimeMs) })
            GroupsUiState(
                indexing = all.any { !it.exifIndexed },
                groups = groups.map { g -> GroupUiItem(g.title, g.photoIds, g.photoIds.firstOrNull()?.let { byId[it] }) },
            )
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GroupsUiState())
    private val _currentId = MutableStateFlow<Long?>(null)
    private val _currentPhoto = MutableStateFlow<PhotoEntity?>(null)
    val currentPhoto: StateFlow<PhotoEntity?> = _currentPhoto.asStateFlow()
    private fun setCurrent(photo: PhotoEntity?) { _currentId.value = photo?.id; _currentPhoto.value = photo }
    private val _streamReady = MutableStateFlow(false)
    val streamReady: StateFlow<Boolean> = _streamReady.asStateFlow()
    private val _upcoming = MutableStateFlow<List<PhotoEntity>>(emptyList())
    val upcoming: StateFlow<List<PhotoEntity>> = _upcoming.asStateFlow()
    private val _toast = MutableStateFlow<ToastState?>(null)
    val toast: StateFlow<ToastState?> = _toast.asStateFlow()
    private val _undo = MutableStateFlow<UndoState?>(null)
    val undo: StateFlow<UndoState?> = _undo.asStateFlow()
    private val _activeGroup = MutableStateFlow<ActiveGroupUiState?>(null)
    val activeGroup: StateFlow<ActiveGroupUiState?> = _activeGroup.asStateFlow()
    private val _summary = MutableStateFlow<GroupSummary?>(null)
    val summary: StateFlow<GroupSummary?> = _summary.asStateFlow()
    private val streamMutex = Mutex()
    private val syncMutex = Mutex()
    private var initialized = false
    // 随机分组牌堆会话
    private var deckIds: List<Long> = emptyList()
    private var groupStartPos = 0
    private var groupSizeLocked = 0
    private var groupIds: List<Long> = emptyList()
    private var groupPhotoById: Map<Long, PhotoEntity> = emptyMap()
    private var currentIndex = 0
    private val viewedPositions = HashSet<Int>()
    private var lastViewedPhotoId: Long? = null
    private var inSummary = false
    private var pendingIds = HashSet<Long>()
    // 下一组预计算
    private var nextGroup: PreparedNextGroup? = null
    private val prepLock = Any()
    @Volatile private var nextRoundEpoch = 0
    @Volatile private var nextRoundPrepared: List<Long>? = null
    private var nextRoundJob: Job? = null
    private var resolvedSource: List<Long>? = null
    private var resolvedBoundary: Long? = null
    private var resolvedPending: Set<Long>? = null
    private var resolvedDeck: List<Long>? = null
    // 回忆组固定顺序会话
    private var activeGroupInfo: ActiveGroupInfo? = null
    private var memorySequence: MemoryGroupSequence? = null
    private var memoryPhotosById: Map<Long, PhotoEntity> = emptyMap()
    private var undoJob: Job? = null
    private var toastJob: Job? = null
    private var toastSerial = 0L
    private var exifJob: Job? = null
    private var lastLocationPermission: Boolean? = null
    init {
        viewModelScope.launch {
            _currentId.flatMapLatest { id -> if (id == null) flowOf(null) else repo.observePhoto(id) }
                .collect { updated -> if (updated != null && updated.id == _currentId.value) _currentPhoto.value = updated }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { new ->
                val old = _settings.value
                _settings.value = new
                _settingsLoaded.value = true
                val scopeChanged = old.scopeConfigured != new.scopeConfigured || old.selectedFolders != new.selectedFolders
                if (initialized && scopeChanged) launchStream { applyScopeChangeLocked() }
                else if (initialized && old.groupSize != new.groupSize) launchStream { onGroupSizeChangedLocked() }
            }
        }
    }
    private fun scopeParams(s: AppSettings) = ScopeParams(!s.scopeConfigured, if (s.scopeConfigured) s.selectedFolders.toList() else emptyList())
    private fun inScope(photo: PhotoEntity, s: AppSettings) = !s.scopeConfigured || photo.bucketId in s.selectedFolders
    /** 所有流操作都在 IO 线程执行并串行化，主线程不跑数据库/文件逻辑。 */
    private fun launchStream(block: suspend () -> Unit) {
        viewModelScope.launch { streamMutex.withLock { withContext(Dispatchers.IO) { block() } } }
    }
    /** 授权后进入/回到前台：先元数据快扫，再后台 EXIF 索引；返回前台时增量同步。 */
    fun onPermissionGranted(hasLocationPermission: Boolean) {
        viewModelScope.launch {
            _settings.value = settingsStore.readSettings()
            _settingsLoaded.value = true
            val locationJustGranted = hasLocationPermission && lastLocationPermission == false
            lastLocationPermission = hasLocationPermission
            syncMutex.withLock {
                if (!initialized) {
                    val hasLocal = withContext(Dispatchers.IO) { repo.countInScope(true, emptyList()) > 0 }
                    if (hasLocal) {
                        streamMutex.withLock { withContext(Dispatchers.IO) { restoreOrStartLocked() } }
                        initialized = true
                        _streamReady.value = true
                    }
                }
                val result = repo.syncMetadata() ?: run {
                    if (!initialized) { initialized = true; _streamReady.value = true }
                    return@withLock
                }
                streamMutex.withLock {
                    withContext(Dispatchers.IO) {
                        if (!initialized) { restoreOrStartLocked(); initialized = true } else reconcileAfterSyncLocked()
                    }
                    _streamReady.value = true
                }
                val idsToIndex = withContext(Dispatchers.IO) {
                    val missingCity = repo.idsWithGpsMissingCity()
                    val missingGps = if (locationJustGranted) repo.idsMissingGps() else emptyList()
                    (result + missingCity + missingGps).distinct()
                }
                exifJob?.cancel()
                if (idsToIndex.isNotEmpty()) exifJob = viewModelScope.launch { repo.indexExif(idsToIndex, hasLocationPermission) }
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
        val map = HashMap<Long, PhotoEntity>(ids.size)
        ids.forEachIndexed { i, id -> photos.getOrNull(i)?.let { map[id] = it } }
        return map
    }
    // ---- 随机分组：恢复 / 建轮 / 进组 ----
    private suspend fun restoreOrStartLocked() {
        loadPendingLocked()
        val session = settingsStore.readSession()
        if (session.hasSession && !session.roundPending) {
            val deck = repo.loadDeckIds()
            if (DeckSessionRules.canResume(session.hasSession, session.roundPending, session.groupStartPos, session.groupSize, deck.size)) {
                deckIds = deck
                resetPreparedRoundLocked()
                if (showGroupLocked(session.groupStartPos, session.groupSize, session.currentIndex, session.viewedPositions)) {
                    persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked(); return
                }
            }
        }
        deckIds = emptyList()
        startNewRoundLocked(session.lastViewedPhotoId)
    }
    private suspend fun startNewRoundLocked(boundary: Long?) {
        clearSummaryAndUndoLocked()
        resetPreparedRoundLocked()
        val scope = scopeParams(_settings.value)
        val deck = DeckRules.newRound(repo.scopeIds(scope.allScope, scope.buckets), pendingIds, boundary, Random.Default)
        repo.replaceDeck(deck)
        deckIds = deck
        if (deck.isEmpty() || !showGroupLocked(0, minOf(_settings.value.groupSize, deck.size), 0, emptySet())) {
            if (deck.isEmpty()) clearRandomGroupStateLocked()
            settingsStore.clearSession(); updateUpcomingLocked(); return
        }
        persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    private fun clearRandomGroupStateLocked() {
        deckIds = emptyList(); groupStartPos = 0; groupSizeLocked = 0; groupIds = emptyList()
        groupPhotoById = emptyMap(); currentIndex = 0; viewedPositions.clear(); lastViewedPhotoId = null
        inSummary = false; _summary.value = null; setCurrent(null)
    }
    private fun usableRandom(id: Long): Boolean = groupPhotoById.containsKey(id) && id !in pendingIds
    /** 按已锁定的 deck 切片进入一组；外部删除/待删照片跳过；返回是否找到可展示照片。 */
    private suspend fun showGroupLocked(
        startPos: Int, size: Int, savedIndex: Int = 0, savedViewed: Set<Int> = emptySet(),
        preloadedIds: List<Long>? = null, preloadedPhotos: List<PhotoEntity?>? = null,
    ): Boolean {
        val setting = _settings.value.groupSize
        var pos = startPos; var sz = size; var idx = savedIndex; var viewed = savedViewed
        var ids = preloadedIds; var photos = preloadedPhotos
        while (true) {
            val slice = ids ?: DeckRules.slice(deckIds, pos, sz)
            val ps = if (photos != null && photos.size == slice.size) photos else loadOrdered(slice)
            val map = HashMap<Long, PhotoEntity>(slice.size)
            slice.forEachIndexed { i, id -> ps.getOrNull(i)?.let { map[id] = it } }
            groupPhotoById = map
            val first = DeckSessionRules.resumeIndex(slice, idx, ::usableRandom)
            if (first >= 0) {
                groupStartPos = pos; groupSizeLocked = slice.size; groupIds = slice; currentIndex = first
                viewedPositions.clear(); viewedPositions.addAll(viewed.filter { it in slice.indices }); viewedPositions.add(first)
                inSummary = false; _summary.value = null
                val photo = map.getValue(slice[first])
                lastViewedPhotoId = photo.id; setCurrent(photo); return true
            }
            val nextPos = pos + slice.size
            if (slice.isEmpty() || nextPos >= deckIds.size || nextPos <= pos) {
                groupStartPos = pos; groupSizeLocked = slice.size; groupIds = slice; currentIndex = 0
                viewedPositions.clear(); inSummary = false; _summary.value = null; setCurrent(null); return false
            }
            pos = nextPos; sz = minOf(setting, deckIds.size - pos)
            idx = 0; viewed = emptySet(); ids = null; photos = null
        }
    }
    private suspend fun persistRandomSessionLocked() {
        if (activeGroupInfo != null || groupIds.isEmpty()) return
        settingsStore.saveSession(SessionState(
            groupStartPos = groupStartPos, groupSize = groupSizeLocked, currentIndex = currentIndex,
            viewedPositions = viewedPositions.toSet(), lastViewedPhotoId = lastViewedPhotoId,
            roundPending = false, hasSession = true,
        ))
    }
    private fun isLastGroupOfDeck(): Boolean = groupStartPos + groupSizeLocked >= deckIds.size
    // ---- 随机分组：下一组预计算 ----
    private fun resetPreparedRoundLocked() {
        synchronized(prepLock) {
            nextRoundEpoch++; nextRoundPrepared = null; nextRoundJob?.cancel(); nextRoundJob = null
        }
        resolvedSource = null; resolvedBoundary = null; resolvedPending = null; resolvedDeck = null; nextGroup = null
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
            synchronized(prepLock) {
                if (epoch != nextRoundEpoch) return@launch
                nextRoundPrepared = result
            }
            viewModelScope.launch {
                streamMutex.withLock {
                    withContext(Dispatchers.IO) {
                        if (epoch != nextRoundEpoch || activeGroupInfo != null || deckIds.isEmpty() || !isLastGroupOfDeck()) return@withContext
                        val setting = _settings.value.groupSize
                        val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
                        if (target.needsNewRound) {
                            ensureNextPreviewLocked(target, setting)
                            if (inSummary || isAtTailLocked()) updateUpcomingLocked()
                        }
                    }
                }
            }
        }
    }
    private fun resolveNextRoundDeckLocked(): List<Long>? {
        val raw = nextRoundPrepared ?: return null
        if (resolvedSource === raw && resolvedBoundary == lastViewedPhotoId && resolvedPending == pendingIds) return resolvedDeck
        val fixed = DeckRules.ensureBoundary(DeckRules.candidates(raw, pendingIds), lastViewedPhotoId, Random.Default)
        resolvedSource = raw; resolvedBoundary = lastViewedPhotoId; resolvedPending = pendingIds.toSet(); resolvedDeck = fixed
        return fixed
    }
    private suspend fun ensureNextPreviewLocked(target: GroupTarget, setting: Int) {
        if (!target.needsNewRound) {
            val existing = nextGroup
            if (existing == null || existing.deck != null || existing.startPos != target.startPos ||
                existing.ids != target.ids || existing.photos.size != target.ids.size
            ) nextGroup = PreparedNextGroup(null, target.startPos, target.size, target.ids, loadOrdered(target.ids))
            return
        }
        val resolved = resolveNextRoundDeckLocked()
        if (resolved == null) { nextGroup = null; return }
        val size = minOf(DeckRules.normalizeGroupSize(setting), resolved.size)
        val ids = if (size <= 0) emptyList() else resolved.subList(0, size).toList()
        val existing = nextGroup
        val photos = if (existing != null && existing.deck === resolved && existing.ids == ids && existing.photos.size == ids.size) existing.photos
        else loadOrdered(ids)
        nextGroup = PreparedNextGroup(resolved, 0, size, ids, photos)
    }
    private suspend fun refreshNextPreviewLocked() {
        if (activeGroupInfo != null) return
        val setting = _settings.value.groupSize
        val target = DeckSessionRules.target(deckIds, groupStartPos, groupSizeLocked, setting)
        if (target.needsNewRound) launchPrepareNextRoundLocked()
        ensureNextPreviewLocked(target, setting)
    }
    private fun nextGroupFirstPhotoLocked(): PhotoEntity? {
        val ng = nextGroup ?: return null
        for (i in ng.ids.indices) {
            val p = ng.photos.getOrNull(i) ?: continue
            if (p.id !in pendingIds) return p
        }
        return null
    }
    private fun isAtTailLocked(): Boolean =
        activeGroupInfo == null && (groupIds.isEmpty() || DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom) < 0)
    private fun updateUpcomingLocked() {
        if (activeGroupInfo != null) { _upcoming.value = emptyList(); return }
        if (inSummary) { _upcoming.value = listOfNotNull(nextGroupFirstPhotoLocked()); return }
        if (deckIds.isEmpty()) { _upcoming.value = emptyList(); return }
        val out = ArrayList<PhotoEntity>()
        var i = currentIndex + 1
        while (i < groupIds.size && out.size < 2) {
            val id = groupIds[i]
            if (id !in pendingIds) groupPhotoById[id]?.let { out.add(it) }
            i++
        }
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
        if (!target.needsNewRound) settingsStore.saveSession(SessionState(target.startPos, target.size, 0, emptySet(), lastViewedPhotoId, false, true))
        else {
            settingsStore.saveSession(SessionState(0, 0, 0, emptySet(), lastViewedPhotoId, true, true))
            launchPrepareNextRoundLocked()
        }
        ensureNextPreviewLocked(target, setting)
        updateUpcomingLocked()
    }
    fun nextGroupFromSummary() {
        Log.i("FlowPerf", "summary_click")
        viewModelScope.launch { streamMutex.withLock { withContext(Dispatchers.IO) { nextGroupFromSummaryLocked() } } }
    }
    private suspend fun nextGroupFromSummaryLocked() {
        if (!inSummary) return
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
        clearUndoAndToastOnlyLocked()
        inSummary = false; _summary.value = null
        if (ng.deck != null) {
            val newDeck = ng.deck
            resetPreparedRoundLocked()
            if (newDeck.isEmpty()) {
                clearRandomGroupStateLocked(); repo.replaceDeck(emptyList()); settingsStore.clearSession(); updateUpcomingLocked(); return
            }
            deckIds = newDeck
            if (!showGroupLocked(0, ng.size, 0, emptySet(), ng.ids, ng.photos)) { settingsStore.clearSession(); updateUpcomingLocked(); return }
            repo.replaceDeck(newDeck)
        } else if (!showGroupLocked(ng.startPos, ng.size, 0, emptySet(), ng.ids, ng.photos)) {
            settingsStore.clearSession(); updateUpcomingLocked(); return
        }
        persistRandomSessionLocked(); refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    // ---- 浏览导航 ----
    fun goNext() = launchStream {
        if (activeGroupInfo != null) { memoryGoNextLocked(); return@launchStream }
        if (inSummary) return@launchStream
        val curId = _currentId.value ?: return@launchStream
        val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
        if (nextIdx < 0) { enterSummaryLocked(curId); return@launchStream }
        currentIndex = nextIdx; viewedPositions.add(nextIdx)
        val photo = groupPhotoById[groupIds[nextIdx]] ?: return@launchStream
        lastViewedPhotoId = photo.id; setCurrent(photo); persistRandomSessionLocked(); afterRandomCurrentChangeLocked()
    }
    fun goPrev() = launchStream {
        if (activeGroupInfo != null) { memoryGoPrevLocked(); return@launchStream }
        if (inSummary) return@launchStream
        val prevIdx = DeckSessionRules.prevUsableIndex(groupIds, currentIndex, ::usableRandom)
        if (prevIdx < 0) return@launchStream
        currentIndex = prevIdx; viewedPositions.add(prevIdx)
        val photo = groupPhotoById[groupIds[prevIdx]] ?: return@launchStream
        lastViewedPhotoId = photo.id; setCurrent(photo); persistRandomSessionLocked(); afterRandomCurrentChangeLocked()
    }
    // ---- 待删除标记 / 撤销 ----
    fun markPending(photoId: Long) = launchStream {
        if (_currentId.value != photoId || photoId in pendingIds) return@launchStream
        if (activeGroupInfo != null) { markMemoryPendingLocked(photoId); return@launchStream }
        if (inSummary) return@launchStream
        val markedIdx = if (groupIds.getOrNull(currentIndex) == photoId) currentIndex else groupIds.indexOf(photoId)
        if (markedIdx < 0) return@launchStream
        repo.addPending(photoId); pendingIds.add(photoId); viewedPositions.add(markedIdx); lastViewedPhotoId = photoId
        val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, markedIdx, ::usableRandom)
        if (nextIdx < 0) {
            currentIndex = markedIdx
            enterSummaryLocked(photoId)
            registerUndoLocked(photoId, markedIdx, fromSummary = true)
            showToastLocked("已移到待删除", "撤销", UNDO_MILLIS)
        } else {
            currentIndex = nextIdx; viewedPositions.add(nextIdx)
            groupPhotoById[groupIds[nextIdx]]?.let { lastViewedPhotoId = it.id; setCurrent(it) }
            persistRandomSessionLocked(); registerUndoLocked(photoId, markedIdx, fromSummary = false)
            showToastLocked("已移到待删除", "撤销", UNDO_MILLIS); afterRandomCurrentChangeLocked()
        }
    }
    private suspend fun markMemoryPendingLocked(photoId: Long) {
        repo.addPending(photoId); pendingIds.add(photoId)
        val seq = memorySequence ?: return
        setCurrent(seq.next(::usableMemory)?.let { memoryPhotosById[it] })
        updateMemoryGroupStateLocked(); registerUndoLocked(photoId, seq.index, fromSummary = false)
        showToastLocked("已移到待删除", "撤销", UNDO_MILLIS)
    }
    private fun registerUndoLocked(photoId: Long, index: Int, fromSummary: Boolean) {
        _undo.value = UndoState(photoId, index, fromSummary)
        undoJob?.cancel()
        undoJob = viewModelScope.launch { delay(UNDO_MILLIS); _undo.value = null }
    }
    private fun clearUndoAndToastOnlyLocked() { undoJob?.cancel(); undoJob = null; _undo.value = null; clearToastLocked() }
    private fun clearSummaryAndUndoLocked() { inSummary = false; _summary.value = null; clearUndoAndToastOnlyLocked() }
    private fun clearToastLocked() { toastJob?.cancel(); toastJob = null; _toast.value = null }
    fun undoLastMark() = launchStream {
        val undo = _undo.value ?: return@launchStream
        undoJob?.cancel(); undoJob = null; _undo.value = null; clearToastLocked()
        repo.removePending(undo.photoId); pendingIds.remove(undo.photoId)
        if (activeGroupInfo != null) {
            memorySequence?.restore(undo.photoId, ::usableMemory)?.let { setCurrent(memoryPhotosById[it]) }
            updateMemoryGroupStateLocked(); return@launchStream
        }
        if (inSummary) { inSummary = false; _summary.value = null }
        val idx = undo.index.takeIf { groupIds.getOrNull(it) == undo.photoId } ?: groupIds.indexOf(undo.photoId)
        val photo = groupPhotoById[undo.photoId]
        if (idx >= 0 && photo != null) {
            currentIndex = idx; viewedPositions.add(idx); lastViewedPhotoId = photo.id; setCurrent(photo)
        }
        persistRandomSessionLocked(); afterRandomCurrentChangeLocked()
    }
    fun restorePending(photoId: Long) = launchStream {
        repo.removePending(photoId); pendingIds.remove(photoId)
        if (activeGroupInfo != null) {
            if (_currentId.value == null) {
                val seq = memorySequence ?: return@launchStream
                val restored = if (usableMemory(photoId)) seq.restore(photoId, ::usableMemory) else null
                val id = restored ?: seq.reset(::usableMemory)
                setCurrent(id?.let { memoryPhotosById[it] })
            }
            updateMemoryGroupStateLocked(); return@launchStream
        }
        if (_currentId.value == null) { startNewRoundLocked(lastViewedPhotoId); return@launchStream }
        if (isLastGroupOfDeck()) { resetPreparedRoundLocked(); refreshNextPreviewLocked(); updateUpcomingLocked() }
    }
    fun onTrashBatchSucceeded(ids: List<Long>, allDone: Boolean) {
        if (ids.isEmpty()) return
        launchStream {
            repo.deleteTrashedRecords(ids)
            val removed = ids.toHashSet()
            pendingIds.removeAll(removed)
            if (activeGroupInfo != null) {
                memoryPhotosById = memoryPhotosById - removed
                val curId = _currentId.value
                if ((curId != null && curId in removed) || curId == null) {
                    val seq = memorySequence
                    if (seq != null) {
                        val nextId = if (curId != null) seq.next(::usableMemory) else seq.reset(::usableMemory)
                        setCurrent(nextId?.let { memoryPhotosById[it] })
                    }
                }
                updateMemoryGroupStateLocked()
            } else {
                groupPhotoById = groupPhotoById - removed
                val curId = _currentId.value
                if ((curId != null && curId in removed) || curId == null) {
                    val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom)
                    if (nextIdx >= 0) {
                        currentIndex = nextIdx; viewedPositions.add(nextIdx)
                        groupPhotoById[groupIds[nextIdx]]?.let { lastViewedPhotoId = it.id; setCurrent(it) } ?: setCurrent(null)
                        persistRandomSessionLocked()
                    } else if (groupIds.any(::usableRandom)) enterSummaryLocked(lastViewedPhotoId)
                    else { setCurrent(null); updateUpcomingLocked() }
                }
                if (isLastGroupOfDeck()) { resetPreparedRoundLocked(); refreshNextPreviewLocked() }
                updateUpcomingLocked()
            }
            if (allDone) showToastLocked("已移到系统最近删除", durationMs = 2200L)
        }
    }
    fun onTrashFailed(showFailure: Boolean) {
        if (showFailure) showToastLocked("无法移入回收站", durationMs = 1800L)
    }
    private fun showToastLocked(message: String, actionLabel: String? = null, durationMs: Long = 1600L) {
        val serial = ++toastSerial
        toastJob?.cancel(); _toast.value = ToastState(message, actionLabel, serial)
        toastJob = viewModelScope.launch { delay(durationMs); if (_toast.value?.serial == serial) _toast.value = null }
    }
    // ---- 回忆组浏览（固定顺序，不受每组张数/总结影响） ----
    private fun usableMemory(id: Long): Boolean { val photo = memoryPhotosById[id] ?: return false; return id !in pendingIds && inScope(photo, _settings.value) }
    private fun updateMemoryGroupStateLocked() {
        val info = activeGroupInfo ?: return; val seq = memorySequence ?: return
        val total = info.ids.count(::usableMemory)
        _activeGroup.value = ActiveGroupUiState(info.title, seq.viewedCount(::usableMemory).coerceAtMost(total), total)
    }
    private fun memoryGoNextLocked() { memorySequence?.let { setCurrent(it.next(::usableMemory)?.let { id -> memoryPhotosById[id] }); updateMemoryGroupStateLocked() } }
    private fun memoryGoPrevLocked() { memorySequence?.let { setCurrent(it.prev(::usableMemory)?.let { id -> memoryPhotosById[id] }); updateMemoryGroupStateLocked() } }
    private suspend fun reconcileMemoryGroupLocked() {
        val info = activeGroupInfo ?: return
        val seq = memorySequence ?: return
        memoryPhotosById = mapOfIds(info.ids, loadOrdered(info.ids))
        val cur = seq.current()
        if (cur == null || !usableMemory(cur)) setCurrent(seq.next(::usableMemory)?.let { memoryPhotosById[it] })
        updateMemoryGroupStateLocked()
    }
    fun openGroup(title: String, photoIds: List<Long>) = launchStream {
        clearUndoAndToastOnlyLocked()
        activeGroupInfo = ActiveGroupInfo(title, photoIds)
        memoryPhotosById = mapOfIds(photoIds, loadOrdered(photoIds))
        val seq = MemoryGroupSequence(photoIds)
        memorySequence = seq; _upcoming.value = emptyList()
        setCurrent(seq.reset(::usableMemory)?.let { memoryPhotosById[it] })
        updateMemoryGroupStateLocked()
    }
    fun closeGroup() = launchStream {
        if (activeGroupInfo == null) return@launchStream
        activeGroupInfo = null; memorySequence = null; memoryPhotosById = emptyMap(); _activeGroup.value = null; _upcoming.value = emptyList()
        clearUndoAndToastOnlyLocked(); loadPendingLocked()
        if (deckIds.isEmpty()) { startNewRoundLocked(lastViewedPhotoId); return@launchStream }
        groupPhotoById = mapOfIds(groupIds, loadOrdered(groupIds))
        val savedId = groupIds.getOrNull(currentIndex)?.takeIf(::usableRandom)
        if (savedId != null) {
            lastViewedPhotoId = savedId; setCurrent(groupPhotoById[savedId])
        } else {
            val nextIdx = DeckSessionRules.nextUsableIndex(groupIds, currentIndex, ::usableRandom).takeIf { it >= 0 }
                ?: groupIds.indices.firstOrNull { usableRandom(groupIds[it]) } ?: -1
            if (nextIdx >= 0) {
                currentIndex = nextIdx; viewedPositions.add(nextIdx)
                groupPhotoById[groupIds[nextIdx]]?.let { lastViewedPhotoId = it.id; setCurrent(it) }
            } else if (groupIds.any(::usableRandom)) { enterSummaryLocked(lastViewedPhotoId); return@launchStream }
            else setCurrent(null)
        }
        persistRandomSessionLocked()
        if (isLastGroupOfDeck()) resetPreparedRoundLocked() else nextGroup = null
        refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    // ---- 范围 / 同步 ----
    private suspend fun applyScopeChangeLocked() {
        loadPendingLocked()
        val boundary = lastViewedPhotoId
        if (activeGroupInfo != null) {
            activeGroupInfo = null; memorySequence = null; memoryPhotosById = emptyMap()
            _activeGroup.value = null; _upcoming.value = emptyList()
        }
        deckIds = emptyList()
        startNewRoundLocked(boundary)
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
            if (nextIdx >= 0) {
                currentIndex = nextIdx; viewedPositions.add(nextIdx)
                groupPhotoById[groupIds[nextIdx]]?.let { lastViewedPhotoId = it.id; setCurrent(it) }
                persistRandomSessionLocked()
            } else { enterSummaryLocked(lastViewedPhotoId); return }
        }
        if (isLastGroupOfDeck()) resetPreparedRoundLocked() else nextGroup = null
        refreshNextPreviewLocked(); updateUpcomingLocked()
    }
    // ---- 设置 ----
    fun setGroupSize(size: Int) { viewModelScope.launch { settingsStore.setGroupSize(size) } }
    fun setFolders(folders: Set<String>) { viewModelScope.launch { settingsStore.setSelectedFolders(folders) } }
    fun markWelcomeDone() { viewModelScope.launch { settingsStore.setWelcomeDone() } }
    fun markGuideSeen() { viewModelScope.launch { settingsStore.setGuideSeen() } }
    fun showMessage(message: String) { showToastLocked(message, durationMs = 1600L) }
    companion object { const val UNDO_MILLIS = 3000L }
}
