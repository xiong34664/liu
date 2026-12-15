package com.randomphoto.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.randomphoto.app.data.AppSettings
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.PhotoRepository
import com.randomphoto.app.data.SettingsStore
import com.randomphoto.app.data.effectiveTimeMs
import com.randomphoto.app.domain.GroupPhoto
import com.randomphoto.app.domain.GroupingRules
import com.randomphoto.app.domain.RecentSeenRules
import com.randomphoto.app.domain.StreamQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ToastState(val message: String, val actionLabel: String? = null, val serial: Long = 0L)
data class UndoState(val photoId: Long, val historyBefore: List<Long>)
data class GroupsUiState(val indexing: Boolean = true, val groups: List<GroupUiItem> = emptyList())
data class GroupUiItem(val title: String, val photoIds: List<Long>, val cover: PhotoEntity?)
data class ActiveGroupUiState(val title: String, val seen: Int, val total: Int)
data class FolderUiItem(val bucketId: String, val name: String, val count: Int, val cover: PhotoEntity)

private data class ActiveGroupInfo(val title: String, val photoIds: List<Long>, val photoIdSet: Set<Long>)
private data class ScopeParams(val allScope: Boolean, val buckets: List<String>)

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

    val pendingCount: StateFlow<Int> =
        repo.pendingCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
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
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GroupsUiState())

    private val _currentId = MutableStateFlow<Long?>(null)
    private val _currentPhoto = MutableStateFlow<PhotoEntity?>(null)
    val currentPhoto: StateFlow<PhotoEntity?> = _currentPhoto.asStateFlow()
    private fun setCurrent(photo: PhotoEntity?) {
        _currentId.value = photo?.id
        _currentPhoto.value = photo
    }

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

    private val streamMutex = Mutex()
    private val syncMutex = Mutex()
    private var initialized = false
    private val history = ArrayList<Long>()
    private val groupHistory = ArrayList<Long>()
    private val prefetch = StreamQueue<PhotoEntity> { it.id }
    private var pendingIds = HashSet<Long>()
    private var activeGroupInfo: ActiveGroupInfo? = null
    private var groupPhotos: List<PhotoEntity> = emptyList()
    private var savedMixedCurrentId: Long? = null
    private var savedMixedHistory: List<Long> = emptyList()
    private var scopeTotal = 0
    private var capacity = 0
    private var undoJob: Job? = null
    private var toastJob: Job? = null
    private var toastSerial = 0L
    private var exifJob: Job? = null
    private var lastLocationPermission: Boolean? = null

    init {
        // 只观察当前照片这一行；索引批量写回时不会反复刷新整表
        viewModelScope.launch {
            _currentId.flatMapLatest { id -> if (id == null) flowOf(null) else repo.observePhoto(id) }
                .collect { updated ->
                    if (updated != null && updated.id == _currentId.value) _currentPhoto.value = updated
                }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { new ->
                val old = _settings.value
                _settings.value = new
                _settingsLoaded.value = true
                val scopeChanged = old.scopeConfigured != new.scopeConfigured || old.selectedFolders != new.selectedFolders
                if (initialized && scopeChanged) launchStream { applyScopeChangeLocked() }
            }
        }
    }

    private fun scopeParams(s: AppSettings) =
        ScopeParams(!s.scopeConfigured, if (s.scopeConfigured) s.selectedFolders.toList() else emptyList())

    private fun inScope(photo: PhotoEntity, s: AppSettings) =
        !s.scopeConfigured || photo.bucketId in s.selectedFolders

    private fun mixedCurrentValid(photo: PhotoEntity?, s: AppSettings) =
        photo != null && photo.id !in pendingIds && inScope(photo, s) && scopeTotal > 0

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
                    if (!initialized) {
                        initialized = true
                        _streamReady.value = true
                    }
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

    private suspend fun refreshScopeTotalsLocked(s: AppSettings = _settings.value) {
        val scope = scopeParams(s)
        scopeTotal = repo.countInScope(scope.allScope, scope.buckets)
        capacity = RecentSeenRules.capacity(scopeTotal)
    }

    private suspend fun loadPendingLocked() {
        pendingIds = repo.pendingIds().toHashSet()
        prefetch.setPending(pendingIds)
    }

    private suspend fun restoreOrStartLocked() {
        val s = _settings.value
        loadPendingLocked()
        val session = settingsStore.readSession()
        val byId = repo.getPhotos(session.history + listOfNotNull(session.currentId)).associateBy { it.id }
        history.clear()
        prefetch.clear()
        refreshScopeTotalsLocked(s)
        val restored = session.currentId?.let { byId[it] }?.takeIf { inScope(it, s) && it.id !in pendingIds }
        if (restored != null) {
            history.addAll(session.history.filter { id -> byId[id]?.let { inScope(it, s) && id !in pendingIds } == true }.takeLast(HISTORY_LIMIT))
            setCurrent(restored)
            repo.markSeen(restored.id, capacity)
            primeUpcomingLocked(restored.id)
            persistSessionLocked()
            return
        }
        if (scopeTotal == 0) {
            setCurrent(null)
            updateUpcomingLocked()
        } else {
            setCurrent(nextPhotoLocked())
        }
        persistSessionLocked()
    }

    private suspend fun reconcileAfterSyncLocked() {
        val s = _settings.value
        loadPendingLocked()
        refreshScopeTotalsLocked(s)
        if (activeGroupInfo != null) { reconcileGroupLocked(s, reload = true); return }
        val current = _currentId.value?.let { repo.getPhoto(it) }
        if (mixedCurrentValid(current, s)) return
        advanceMixedLocked(s, clearHistory = false)
    }

    private suspend fun applyScopeChangeLocked() {
        val s = _settings.value
        loadPendingLocked()
        refreshScopeTotalsLocked(s)
        if (activeGroupInfo != null) { reconcileGroupLocked(s, reload = false); return }
        val current = _currentId.value?.let { repo.getPhoto(it) }
        if (mixedCurrentValid(current, s)) {
            prefetch.clear()
            primeUpcomingLocked(current!!.id)
            persistSessionLocked()
            return
        }
        advanceMixedLocked(s, clearHistory = true)
    }

    /** 当前照片失效时统一推进：清空预取，按范围推进下一张或进入空态。 */
    private suspend fun advanceMixedLocked(s: AppSettings, clearHistory: Boolean) {
        prefetch.clear()
        if (scopeTotal == 0) {
            setCurrent(null)
            updateUpcomingLocked()
        } else {
            setCurrent(nextPhotoLocked())
            if (clearHistory) history.clear()
        }
        persistSessionLocked()
    }

    private suspend fun reconcileGroupLocked(s: AppSettings, reload: Boolean) {
        val group = activeGroupInfo ?: return
        if (reload) groupPhotos = repo.getPhotos(group.photoIds.toList()).filter { it.id in group.photoIdSet }
        val current = _currentId.value?.let { id -> groupPhotos.firstOrNull { it.id == id } }
        if (current == null || !inScope(current, s) || current.id in pendingIds) {
            groupHistory.clear()
            setCurrent(nextGroupPhotoLocked())
        }
        updateGroupStateLocked()
    }

    private suspend fun primeUpcomingLocked(currentId: Long?) {
        val s = _settings.value
        val scope = scopeParams(s)
        val batch = repo.randomCandidates(scope.allScope, scope.buckets, 4)
            .filter { it.id != currentId && it.id !in pendingIds && inScope(it, s) }
        prefetch.reset(batch, pendingIds)
        updateUpcomingLocked()
    }

    private suspend fun nextPhotoLocked(excludeId: Long? = null): PhotoEntity? {
        val s = _settings.value
        prefetch.next(excludeId) { inScope(it, s) }?.let { fromQueue ->
            repo.markSeen(fromQueue.id, capacity)
            updateUpcomingLocked()
            return fromQueue
        }
        val scope = scopeParams(s)
        fun usable(list: List<PhotoEntity>) = list.filter { it.id != excludeId && it.id !in pendingIds && inScope(it, s) }
        var batch = usable(repo.randomCandidates(scope.allScope, scope.buckets, 6))
        if (batch.isEmpty()) {
            repo.clearRecentSeenInScope(scope.allScope, scope.buckets)
            batch = usable(repo.randomCandidates(scope.allScope, scope.buckets, 6))
        }
        if (batch.isEmpty()) {
            prefetch.clear()
            updateUpcomingLocked()
            return null
        }
        val picked = batch.first()
        prefetch.reset(batch.drop(1), pendingIds)
        repo.markSeen(picked.id, capacity)
        updateUpcomingLocked()
        return picked
    }

    private fun updateUpcomingLocked() {
        _upcoming.value = prefetch.upcoming(3)
    }

    private suspend fun persistSessionLocked() {
        settingsStore.saveSession(_currentId.value, history.toList())
    }

    // ---- 浏览导航 ----

    fun goNext() = launchStream {
        val currentId = _currentId.value ?: return@launchStream
        if (activeGroupInfo != null) {
            groupHistory.add(currentId)
            if (groupHistory.size > HISTORY_LIMIT) groupHistory.removeAt(0)
            setCurrent(nextGroupPhotoLocked())
            updateGroupStateLocked()
            return@launchStream
        }
        history.add(currentId)
        if (history.size > HISTORY_LIMIT) history.removeAt(0)
        setCurrent(nextPhotoLocked())
        persistSessionLocked()
    }

    fun goPrev() = launchStream {
        if (activeGroupInfo != null) {
            if (groupHistory.isEmpty()) return@launchStream
            val byId = groupPhotos.associateBy { it.id }
            while (groupHistory.isNotEmpty()) {
                val item = byId[groupHistory.removeAt(groupHistory.lastIndex)] ?: continue
                if (inScope(item, _settings.value) && item.id !in pendingIds) {
                    setCurrent(item)
                    updateGroupStateLocked()
                    break
                }
            }
            return@launchStream
        }
        if (history.isEmpty()) return@launchStream
        val byId = repo.getPhotos(history.toList()).associateBy { it.id }
        while (history.isNotEmpty()) {
            val item = byId[history.removeAt(history.lastIndex)] ?: continue
            if (inScope(item, _settings.value) && item.id !in pendingIds) {
                setCurrent(item)
                persistSessionLocked()
                break
            }
        }
    }

    /** 换一批：清空最近已看队列重抽起点。 */
    fun shuffle() = launchStream {
        if (activeGroupInfo != null) return@launchStream
        val scope = scopeParams(_settings.value)
        if (repo.countAvailableInScope(scope.allScope, scope.buckets) < 2) return@launchStream
        val currentId = _currentId.value
        repo.clearRecentSeenInScope(scope.allScope, scope.buckets)
        prefetch.clear()
        val picked = nextPhotoLocked(excludeId = currentId) ?: return@launchStream
        setCurrent(picked)
        history.clear()
        persistSessionLocked()
    }

    // ---- 待删除标记 / 撤销 ----

    /** 标记只做增量操作：插入待删除、从内存队列剔除、推进下一张。 */
    fun markPending(photoId: Long) = launchStream {
        if (_currentId.value != photoId || photoId in pendingIds) return@launchStream
        val group = activeGroupInfo
        val historyBefore = if (group != null) groupHistory.toList() else history.toList()
        repo.addPending(photoId)
        pendingIds.add(photoId)
        val next = if (group != null) {
            nextGroupPhotoLocked().also { updateGroupStateLocked() }
        } else {
            prefetch.markPending(photoId)
            nextPhotoLocked()
        }
        setCurrent(next)
        registerUndoLocked(photoId, historyBefore)
        if (next != null) showToastLocked("已移到待删除", "撤销", UNDO_MILLIS) else clearToastLocked()
        if (group == null) persistSessionLocked()
    }

    private fun registerUndoLocked(photoId: Long, historyBefore: List<Long>) {
        _undo.value = UndoState(photoId, historyBefore)
        undoJob?.cancel()
        undoJob = viewModelScope.launch {
            delay(UNDO_MILLIS)
            _undo.value = null
        }
    }

    private fun clearToastLocked() {
        toastJob?.cancel()
        toastJob = null
        _toast.value = null
    }

    fun undoLastMark() = launchStream {
        val undo = _undo.value ?: return@launchStream
        undoJob?.cancel()
        _undo.value = null
        clearToastLocked()
        repo.removePending(undo.photoId)
        pendingIds.remove(undo.photoId)
        prefetch.restorePending(undo.photoId)
        val item = repo.getPhoto(undo.photoId)
        val group = activeGroupInfo
        if (group != null) {
            groupHistory.clear()
            groupHistory.addAll(undo.historyBefore.takeLast(HISTORY_LIMIT))
            if (item != null && item.id in group.photoIdSet && inScope(item, _settings.value)) setCurrent(item)
            else setCurrent(nextGroupPhotoLocked())
            updateGroupStateLocked()
            return@launchStream
        }
        history.clear()
        history.addAll(undo.historyBefore.takeLast(HISTORY_LIMIT))
        if (item != null && inScope(item, _settings.value)) setCurrent(item)
        else setCurrent(nextPhotoLocked())
        persistSessionLocked()
    }

    fun restorePending(photoId: Long) = launchStream {
        repo.removePending(photoId)
        pendingIds.remove(photoId)
        prefetch.restorePending(photoId)
        val group = activeGroupInfo
        if (group != null) {
            if (_currentId.value == null) {
                val item = repo.getPhoto(photoId)
                if (item != null && item.id in group.photoIdSet && inScope(item, _settings.value)) setCurrent(item)
            }
            updateGroupStateLocked()
            return@launchStream
        }
        if (_currentId.value == null && scopeTotal > 0) {
            setCurrent(nextPhotoLocked())
            persistSessionLocked()
        }
    }

    fun onTrashBatchSucceeded(ids: List<Long>, allDone: Boolean) {
        if (ids.isEmpty()) return
        launchStream {
            repo.deleteTrashedRecords(ids)
            val removed = ids.toHashSet()
            pendingIds.removeAll(removed)
            val group = activeGroupInfo
            if (group != null) groupPhotos = groupPhotos.filter { it.id !in removed }
            if (_currentId.value?.let { it in removed } == true) {
                setCurrent(null)
                if (group != null) groupHistory.clear() else { history.clear(); prefetch.clear() }
            }
            prefetch.setPending(pendingIds)
            refreshScopeTotalsLocked()
            if (_currentId.value == null) {
                if (group != null) {
                    setCurrent(nextGroupPhotoLocked())
                    updateGroupStateLocked()
                } else if (scopeTotal > 0) {
                    setCurrent(nextPhotoLocked())
                }
            }
            if (allDone) showToastLocked("已移到系统最近删除", durationMs = 2200L)
            if (group == null) persistSessionLocked()
        }
    }

    fun onTrashFailed(showFailure: Boolean) {
        if (showFailure) showToastLocked("无法移入回收站", durationMs = 1800L)
    }

    private fun showToastLocked(message: String, actionLabel: String? = null, durationMs: Long = 1600L) {
        val serial = ++toastSerial
        toastJob?.cancel()
        _toast.value = ToastState(message, actionLabel, serial)
        toastJob = viewModelScope.launch {
            delay(durationMs)
            if (_toast.value?.serial == serial) _toast.value = null
        }
    }

    // ---- 回忆组浏览 ----

    fun openGroup(title: String, photoIds: List<Long>) = launchStream {
        if (activeGroupInfo == null) {
            savedMixedCurrentId = _currentId.value
            savedMixedHistory = history.toList()
        }
        val group = ActiveGroupInfo(title, photoIds, photoIds.toSet())
        activeGroupInfo = group
        groupPhotos = repo.getPhotos(photoIds).filter { it.id in group.photoIdSet }
        groupHistory.clear()
        prefetch.clear()
        _upcoming.value = emptyList()
        undoJob?.cancel()
        undoJob = null
        _undo.value = null
        clearToastLocked()
        setCurrent(nextGroupPhotoLocked())
        updateGroupStateLocked()
    }

    fun closeGroup() = launchStream {
        if (activeGroupInfo == null) return@launchStream
        activeGroupInfo = null
        groupPhotos = emptyList()
        groupHistory.clear()
        _activeGroup.value = null
        _upcoming.value = emptyList()
        undoJob?.cancel()
        undoJob = null
        _undo.value = null
        clearToastLocked()
        restoreMixedAfterGroupLocked()
    }

    private suspend fun restoreMixedAfterGroupLocked() {
        val s = _settings.value
        loadPendingLocked()
        refreshScopeTotalsLocked(s)
        val byId = repo.getPhotos(savedMixedHistory + listOfNotNull(savedMixedCurrentId)).associateBy { it.id }
        val restored = savedMixedCurrentId?.let { byId[it] }?.takeIf { inScope(it, s) && it.id !in pendingIds }
        history.clear()
        prefetch.clear()
        if (restored != null) {
            history.addAll(savedMixedHistory.filter { id -> byId[id]?.let { inScope(it, s) && id !in pendingIds } == true }.takeLast(HISTORY_LIMIT))
            setCurrent(restored)
            primeUpcomingLocked(restored.id)
        } else if (scopeTotal == 0) {
            setCurrent(null)
            updateUpcomingLocked()
        } else {
            setCurrent(nextPhotoLocked())
        }
        persistSessionLocked()
    }

    private suspend fun nextGroupPhotoLocked(): PhotoEntity? {
        val group = activeGroupInfo ?: return null
        val s = _settings.value
        val available = groupPhotos.filter { it.id in group.photoIdSet && inScope(it, s) && it.id !in pendingIds }
        if (available.isEmpty()) return null
        val seen = repo.recentSeenIds()
        var candidates = available.filter { it.id !in seen }
        if (candidates.isEmpty()) {
            repo.clearRecentSeenForIds(available.map { it.id })
            candidates = available
        }
        val picked = candidates.random()
        repo.markSeen(picked.id, capacity)
        return picked
    }

    private suspend fun updateGroupStateLocked() {
        val group = activeGroupInfo ?: return
        val s = _settings.value
        val available = groupPhotos.filter { it.id in group.photoIdSet && inScope(it, s) && it.id !in pendingIds }
        val seen = repo.recentSeenIds()
        _activeGroup.value = ActiveGroupUiState(group.title, available.count { it.id in seen }.coerceAtMost(available.size), available.size)
    }

    // ---- 设置 ----

    fun setFolders(folders: Set<String>) {
        viewModelScope.launch { settingsStore.setSelectedFolders(folders) }
    }

    fun markWelcomeDone() {
        viewModelScope.launch { settingsStore.setWelcomeDone() }
    }

    fun markGuideSeen() {
        viewModelScope.launch { settingsStore.setGuideSeen() }
    }

    fun showMessage(message: String) {
        showToastLocked(message, durationMs = 1600L)
    }

    companion object {
        const val HISTORY_LIMIT = 50
        const val UNDO_MILLIS = 3000L
    }
}
