package com.randomphoto.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.randomphoto.app.data.AppSettings
import com.randomphoto.app.data.InfoField
import com.randomphoto.app.data.PhotoEntity
import com.randomphoto.app.data.PhotoRepository
import com.randomphoto.app.data.SettingsStore
import com.randomphoto.app.data.effectiveTimeMs
import com.randomphoto.app.domain.GroupPhoto
import com.randomphoto.app.domain.GroupingRules
import com.randomphoto.app.domain.RecentSeenRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ToastState(
    val message: String,
    val actionLabel: String? = null,
    val serial: Long = 0L,
)

data class UndoState(
    val photoId: Long,
    val historyBefore: List<Long>,
)

data class GroupsUiState(
    val indexing: Boolean = true,
    val groups: List<GroupUiItem> = emptyList(),
)

data class GroupUiItem(
    val title: String,
    val photoIds: List<Long>,
    val cover: PhotoEntity?,
)

data class ActiveGroupUiState(
    val title: String,
    val seen: Int,
    val total: Int,
)

private data class ActiveGroupInfo(
    val title: String,
    val photoIds: List<Long>,
    val photoIdSet: Set<Long>,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)
    private val repo = PhotoRepository(application)

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()

    val photos: StateFlow<List<PhotoEntity>> =
        repo.photos.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pendingPhotos: StateFlow<List<PhotoEntity>> =
        repo.pendingPhotos.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val pendingCount: StateFlow<Int> =
        repo.pendingCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val groupsState: StateFlow<GroupsUiState> =
        combine(photos, pendingPhotos, _settings) { all, pending, s ->
            val pendingIds = pending.mapTo(HashSet()) { it.id }
            val scoped = HashMap<Long, PhotoEntity>()
            for (photo in all) {
                if (photo.id in pendingIds) continue
                if (s.scopeConfigured && photo.bucketId !in s.selectedFolders) continue
                scoped[photo.id] = photo
            }
            val domainPhotos = scoped.values.map { GroupPhoto(it.id, it.city, it.effectiveTimeMs) }
            val groups = GroupingRules.group(domainPhotos)
            GroupsUiState(
                indexing = all.any { !it.exifIndexed },
                groups = groups.map { group ->
                    GroupUiItem(
                        title = group.title,
                        photoIds = group.photoIds,
                        cover = scoped[group.photoIds.firstOrNull()],
                    )
                },
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, GroupsUiState())

    private val _currentId = MutableStateFlow<Long?>(null)
    private val _currentPhoto = MutableStateFlow<PhotoEntity?>(null)
    val currentPhoto: StateFlow<PhotoEntity?> = _currentPhoto.asStateFlow()

    private fun setCurrent(photo: PhotoEntity?) {
        _currentId.value = photo?.id
        _currentPhoto.value = photo
    }

    private val _streamReady = MutableStateFlow(false)
    val streamReady: StateFlow<Boolean> = _streamReady.asStateFlow()

    private val _roundEmpty = MutableStateFlow(false)
    val roundEmpty: StateFlow<Boolean> = _roundEmpty.asStateFlow()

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
    private var visible = false
    private val history = ArrayList<Long>()
    private val groupHistory = ArrayList<Long>()
    private var activeGroupInfo: ActiveGroupInfo? = null
    private var groupPhotos: List<PhotoEntity> = emptyList()
    private var savedMixedCurrentId: Long? = null
    private var savedMixedHistory: List<Long> = emptyList()
    private val prefetchQueue = ArrayDeque<PhotoEntity>()
    private var undoJob: Job? = null
    private var toastJob: Job? = null
    private var toastSerial = 0L
    private var exifJob: Job? = null
    private var lastLocationPermission: Boolean? = null

    init {
        viewModelScope.launch {
            repo.photos.collect { list ->
                val id = _currentId.value ?: return@collect
                val updated = list.firstOrNull { it.id == id }
                if (updated != null) {
                    _currentPhoto.value = updated
                }
            }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { new ->
                val old = _settings.value
                _settings.value = new
                _settingsLoaded.value = true
                val oldScope = old.scopeConfigured to old.selectedFolders
                val newScope = new.scopeConfigured to new.selectedFolders
                if (initialized && oldScope != newScope) {
                    streamMutex.withLock { applyScopeChangeLocked() }
                }
            }
        }
    }

    private data class ScopeParams(val allScope: Boolean, val buckets: List<String>)

    private fun scopeParams(s: AppSettings): ScopeParams {
        val allScope = !s.scopeConfigured
        return ScopeParams(allScope, if (allScope) emptyList() else s.selectedFolders.toList())
    }

    private fun inScope(photo: PhotoEntity, s: AppSettings): Boolean {
        if (!s.scopeConfigured) return true
        return s.selectedFolders.contains(photo.bucketId)
    }

    /** 授权后进入/回到前台：先元数据快扫，再后台 EXIF 索引；返回前台时增量同步。 */
    fun onPermissionGranted(partialAccess: Boolean, hasLocationPermission: Boolean) {
        visible = true
        viewModelScope.launch {
            val freshSettings = settingsStore.readSettings()
            _settings.value = freshSettings
            _settingsLoaded.value = true
            val locationJustGranted = hasLocationPermission && lastLocationPermission == false
            lastLocationPermission = hasLocationPermission
            syncMutex.withLock {
                // 冷启动若本地已有索引，先用本地库恢复并立刻展示第一张，再后台做元数据增量同步
                if (!initialized) {
                    val existing = repo.getAllPhotos()
                    if (existing.isNotEmpty()) {
                        streamMutex.withLock {
                            restoreOrStartLocked()
                            initialized = true
                            _streamReady.value = true
                        }
                    }
                }
                val result = repo.syncMetadata(partialAccess) ?: run {
                    if (!initialized) {
                        initialized = true
                        _streamReady.value = true
                    }
                    return@withLock
                }
                streamMutex.withLock {
                    if (!initialized) {
                        restoreOrStartLocked()
                        initialized = true
                    } else {
                        reconcileAfterSyncLocked()
                    }
                    _streamReady.value = true
                }
                val existingPhotos = repo.getAllPhotos()
                val missingCity = existingPhotos.filter { it.city == null && it.lat != null }.map { it.id }
                val idsToIndex = if (locationJustGranted) {
                    val missingGps = existingPhotos.filter { it.lat == null }.map { it.id }
                    (result.needsExif + missingGps + missingCity).distinct()
                } else {
                    (result.needsExif + missingCity).distinct()
                }
                exifJob?.cancel()
                if (idsToIndex.isNotEmpty()) {
                    exifJob = viewModelScope.launch {
                        repo.indexExif(idsToIndex, hasLocationPermission)
                    }
                }
            }
        }
    }

    fun onPermissionLost() {
        visible = false
    }

    private suspend fun restoreOrStartLocked() {
        val s = _settings.value
        val all = repo.getAllPhotos()
        val pendingIds = repo.pendingIds().toSet()
        val session = settingsStore.readSession()
        val byId = all.associateBy { it.id }
        history.clear()
        val restored = session.currentId
            ?.let { byId[it] }
            ?.takeIf { inScope(it, s) && it.id !in pendingIds }
        if (restored != null) {
            val validHistory = session.history.filter { id ->
                val item = byId[id]
                item != null && inScope(item, s) && id !in pendingIds
            }
            history.addAll(validHistory.takeLast(HISTORY_LIMIT))
            setCurrent(restored)
            _roundEmpty.value = false
            val scope = scopeParams(s)
            val total = repo.countInScope(scope.allScope, scope.buckets)
            repo.markSeen(restored.id, RecentSeenRules.capacity(total))
            primeUpcomingLocked(restored.id)
            persistSessionLocked()
        } else if (all.isEmpty()) {
            setCurrent(null)
            _roundEmpty.value = false
            prefetchQueue.clear()
            updateUpcomingLocked(pendingIds)
        } else {
            val scope = scopeParams(s)
            val total = repo.countInScope(scope.allScope, scope.buckets)
            if (total == 0) {
                setCurrent(null)
                _roundEmpty.value = false
                prefetchQueue.clear()
                updateUpcomingLocked(pendingIds)
            } else {
                prefetchQueue.clear()
                val next = nextPhotoLocked()
                setCurrent(next)
                _roundEmpty.value = next == null
                persistSessionLocked()
            }
        }
    }

    private suspend fun reconcileAfterSyncLocked() {
        val group = activeGroupInfo
        if (group != null) {
            groupPhotos = repo.getAllPhotos().filter { it.id in group.photoIdSet }
            val s = _settings.value
            val pendingIds = repo.pendingIds().toSet()
            val current = _currentId.value?.let { id -> groupPhotos.firstOrNull { it.id == id } }
            val currentValid = current != null && inScope(current, s) && current.id !in pendingIds
            if (!currentValid) {
                groupHistory.clear()
                setCurrent(nextGroupPhotoLocked())
            }
            updateGroupStateLocked()
            return
        }
        val s = _settings.value
        val all = repo.getAllPhotos()
        val pendingIds = repo.pendingIds().toSet()
        val current = _currentId.value?.let { id -> all.firstOrNull { it.id == id } }
        val currentValid = current != null && inScope(current, s) && current.id !in pendingIds
        if (currentValid) {
            _roundEmpty.value = false
            return
        }
        prefetchQueue.clear()
        val scope = scopeParams(s)
        val total = repo.countInScope(scope.allScope, scope.buckets)
        if (all.isEmpty() || total == 0) {
            setCurrent(null)
            _roundEmpty.value = false
            updateUpcomingLocked(pendingIds)
        } else {
            val next = nextPhotoLocked()
            setCurrent(next)
            _roundEmpty.value = next == null
        }
        persistSessionLocked()
    }

    private suspend fun applyScopeChangeLocked() {
        if (activeGroupInfo != null) {
            val s = _settings.value
            val pendingIds = repo.pendingIds().toSet()
            val current = _currentId.value?.let { id -> groupPhotos.firstOrNull { it.id == id } }
            val currentValid = current != null && inScope(current, s) && current.id !in pendingIds
            if (!currentValid) {
                groupHistory.clear()
                setCurrent(nextGroupPhotoLocked())
            }
            updateGroupStateLocked()
            return
        }
        val s = _settings.value
        val all = repo.getAllPhotos()
        val pendingIds = repo.pendingIds().toSet()
        val current = _currentId.value?.let { id -> all.firstOrNull { it.id == id } }
        val currentValid = current != null && inScope(current, s) && current.id !in pendingIds
        prefetchQueue.clear()
        if (currentValid) {
            _roundEmpty.value = false
            primeUpcomingLocked(current!!.id)
            persistSessionLocked()
            return
        }
        val scope = scopeParams(s)
        val total = repo.countInScope(scope.allScope, scope.buckets)
        if (all.isEmpty() || total == 0) {
            setCurrent(null)
            _roundEmpty.value = false
            updateUpcomingLocked(pendingIds)
        } else {
            val next = nextPhotoLocked()
            setCurrent(next)
            _roundEmpty.value = next == null
            history.clear()
        }
        persistSessionLocked()
    }

    private suspend fun primeUpcomingLocked(currentId: Long?) {
        val s = _settings.value
        val scope = scopeParams(s)
        val pendingIds = repo.pendingIds().toSet()
        val batch = repo.randomCandidates(scope.allScope, scope.buckets, 4)
            .filter { it.id != currentId && it.id !in pendingIds && inScope(it, s) }
        prefetchQueue.clear()
        prefetchQueue.addAll(batch.take(4))
        updateUpcomingLocked(pendingIds)
    }

    private suspend fun nextPhotoLocked(excludeId: Long? = null): PhotoEntity? {
        val s = _settings.value
        val scope = scopeParams(s)
        val total = repo.countInScope(scope.allScope, scope.buckets)
        val capacity = RecentSeenRules.capacity(total)
        val pendingIds = repo.pendingIds().toSet()
        while (prefetchQueue.isNotEmpty()) {
            val candidate = prefetchQueue.removeFirst()
            if (candidate.id == excludeId) continue
            if (candidate.id in pendingIds) continue
            if (!inScope(candidate, s)) continue
            repo.markSeen(candidate.id, capacity)
            updateUpcomingLocked(pendingIds)
            return candidate
        }
        var batch = repo.randomCandidates(scope.allScope, scope.buckets, 6)
        if (batch.isEmpty()) {
            repo.clearRecentSeenInScope(scope.allScope, scope.buckets)
            batch = repo.randomCandidates(scope.allScope, scope.buckets, 6)
        }
        val usable = batch.filter {
            it.id != excludeId && it.id !in pendingIds && inScope(it, s)
        }
        if (usable.isNotEmpty()) {
            val picked = usable.first()
            prefetchQueue.clear()
            prefetchQueue.addAll(usable.drop(1))
            repo.markSeen(picked.id, capacity)
            updateUpcomingLocked(pendingIds)
            return picked
        }
        prefetchQueue.clear()
        updateUpcomingLocked(pendingIds)
        return null
    }

    private fun updateUpcomingLocked(pendingIds: Set<Long> = emptySet()) {
        val s = _settings.value
        _upcoming.value = prefetchQueue
            .filter { it.id !in pendingIds && inScope(it, s) }
            .take(3)
    }

    private suspend fun persistSessionLocked() {
        settingsStore.saveSession(_currentId.value, history.toList())
    }

    private suspend fun hasScopedPhotosLocked(): Boolean {
        val scope = scopeParams(_settings.value)
        return repo.countInScope(scope.allScope, scope.buckets) > 0
    }

    // ---- 浏览导航 ----

    fun goNext() {
        viewModelScope.launch {
            streamMutex.withLock {
                val currentId = _currentId.value ?: return@withLock
                if (activeGroupInfo != null) {
                    groupHistory.add(currentId)
                    if (groupHistory.size > HISTORY_LIMIT) groupHistory.removeAt(0)
                    val next = nextGroupPhotoLocked()
                    setCurrent(next)
                    updateGroupStateLocked()
                    return@withLock
                }
                history.add(currentId)
                if (history.size > HISTORY_LIMIT) history.removeAt(0)
                val next = nextPhotoLocked()
                setCurrent(next)
                _roundEmpty.value = next == null && hasScopedPhotosLocked()
                persistSessionLocked()
            }
        }
    }

    fun goPrev() {
        viewModelScope.launch {
            streamMutex.withLock {
                if (activeGroupInfo != null) {
                    if (groupHistory.isEmpty()) return@withLock
                    val s = _settings.value
                    val pendingIds = repo.pendingIds().toSet()
                    val byId = groupPhotos.associateBy { it.id }
                    while (groupHistory.isNotEmpty()) {
                        val id = groupHistory.removeAt(groupHistory.size - 1)
                        val item = byId[id] ?: continue
                        if (!inScope(item, s) || id in pendingIds) continue
                        setCurrent(item)
                        updateGroupStateLocked()
                        break
                    }
                    return@withLock
                }
                if (history.isEmpty()) return@withLock
                val s = _settings.value
                val pendingIds = repo.pendingIds().toSet()
                val byId = repo.getAllPhotos().associateBy { it.id }
                var prev: PhotoEntity? = null
                while (history.isNotEmpty()) {
                    val id = history.removeAt(history.size - 1)
                    val item = byId[id] ?: continue
                    if (!inScope(item, s) || id in pendingIds) continue
                    prev = item
                    break
                }
                if (prev != null) {
                    setCurrent(prev)
                    _roundEmpty.value = false
                    persistSessionLocked()
                }
            }
        }
    }

    /** 换一批：清空最近已看队列重抽起点。 */
    fun shuffle() {
        viewModelScope.launch {
            streamMutex.withLock {
                if (activeGroupInfo != null) return@withLock
                val s = _settings.value
                val pendingIds = repo.pendingIds().toSet()
                val available = repo.getAllPhotos().filter {
                    inScope(it, s) && it.id !in pendingIds
                }
                if (available.size < 2) return@withLock
                val currentId = _currentId.value
                val scope = scopeParams(s)
                repo.clearRecentSeenInScope(scope.allScope, scope.buckets)
                prefetchQueue.clear()
                val picked = nextPhotoLocked(excludeId = currentId)
                if (picked != null) {
                    setCurrent(picked)
                    history.clear()
                    _roundEmpty.value = false
                    persistSessionLocked()
                }
            }
        }
    }

    // ---- 待删除标记 / 撤销 ----

    fun markPending(photoId: Long) {
        viewModelScope.launch {
            streamMutex.withLock {
                if (_currentId.value != photoId) return@withLock
                if (activeGroupInfo != null) {
                    val historyBefore = groupHistory.toList()
                    repo.addPending(photoId)
                    val next = nextGroupPhotoLocked()
                    setCurrent(next)
                    registerUndoLocked(photoId, historyBefore)
                    if (next != null) {
                        showToastLocked("已移到待删除", actionLabel = "撤销", durationMs = UNDO_MILLIS)
                    } else {
                        clearToastLocked()
                    }
                    updateGroupStateLocked()
                    return@withLock
                }
                val historyBefore = history.toList()
                repo.addPending(photoId)
                val next = nextPhotoLocked()
                setCurrent(next)
                _roundEmpty.value = next == null && hasScopedPhotosLocked()
                registerUndoLocked(photoId, historyBefore)
                if (next != null) {
                    showToastLocked("已移到待删除", actionLabel = "撤销", durationMs = UNDO_MILLIS)
                } else {
                    clearToastLocked()
                }
                persistSessionLocked()
            }
        }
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

    fun undoLastMark() {
        viewModelScope.launch {
            streamMutex.withLock {
                val undo = _undo.value ?: return@withLock
                undoJob?.cancel()
                _undo.value = null
                clearToastLocked()
                repo.removePending(undo.photoId)
                val item = repo.getAllPhotos().firstOrNull { it.id == undo.photoId }
                val group = activeGroupInfo
                if (group != null) {
                    groupHistory.clear()
                    groupHistory.addAll(undo.historyBefore.takeLast(HISTORY_LIMIT))
                    if (item != null && item.id in group.photoIdSet && inScope(item, _settings.value)) {
                        setCurrent(item)
                    } else {
                        setCurrent(nextGroupPhotoLocked())
                    }
                    updateGroupStateLocked()
                    return@withLock
                }
                history.clear()
                history.addAll(undo.historyBefore.takeLast(HISTORY_LIMIT))
                if (item != null && inScope(item, _settings.value)) {
                    setCurrent(item)
                    _roundEmpty.value = false
                } else {
                    val next = nextPhotoLocked()
                    setCurrent(next)
                    _roundEmpty.value = next == null && hasScopedPhotosLocked()
                }
                persistSessionLocked()
            }
        }
    }

    fun restorePending(photoId: Long) {
        viewModelScope.launch {
            streamMutex.withLock {
                repo.removePending(photoId)
                val group = activeGroupInfo
                if (group != null) {
                    if (_currentId.value == null) {
                        val item = repo.getAllPhotos().firstOrNull { it.id == photoId }
                        if (item != null && item.id in group.photoIdSet && inScope(item, _settings.value)) {
                            setCurrent(item)
                        }
                    }
                    updateGroupStateLocked()
                    return@withLock
                }
                if (_currentId.value == null) {
                    val scope = scopeParams(_settings.value)
                    if (repo.countInScope(scope.allScope, scope.buckets) > 0) {
                        val next = nextPhotoLocked()
                        setCurrent(next)
                        _roundEmpty.value = next == null
                        persistSessionLocked()
                    }
                }
            }
        }
    }

    fun onTrashBatchSucceeded(ids: List<Long>, allDone: Boolean) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            streamMutex.withLock {
                repo.deleteTrashedRecords(ids)
                if (activeGroupInfo != null) {
                    groupPhotos = groupPhotos.filter { it.id !in ids }
                }
                if (_currentId.value in ids) {
                    setCurrent(null)
                    if (activeGroupInfo != null) groupHistory.clear() else history.clear()
                    prefetchQueue.clear()
                }
                if (_currentId.value == null) {
                    if (activeGroupInfo != null) {
                        setCurrent(nextGroupPhotoLocked())
                        updateGroupStateLocked()
                    } else {
                        val s = _settings.value
                        val scope = scopeParams(s)
                        if (repo.countInScope(scope.allScope, scope.buckets) > 0) {
                            val next = nextPhotoLocked()
                            setCurrent(next)
                            _roundEmpty.value = next == null
                        } else {
                            _roundEmpty.value = false
                        }
                    }
                }
                if (allDone) {
                    showToastLocked("已移到系统最近删除", durationMs = 2200L)
                }
                if (activeGroupInfo == null) persistSessionLocked()
            }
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

    fun openGroup(title: String, photoIds: List<Long>) {
        viewModelScope.launch {
            streamMutex.withLock {
                if (activeGroupInfo == null) {
                    savedMixedCurrentId = _currentId.value
                    savedMixedHistory = history.toList()
                }
                val group = ActiveGroupInfo(title, photoIds, photoIds.toSet())
                activeGroupInfo = group
                groupPhotos = repo.getAllPhotos().filter { it.id in group.photoIdSet }
                groupHistory.clear()
                prefetchQueue.clear()
                _upcoming.value = emptyList()
                undoJob?.cancel()
                undoJob = null
                _undo.value = null
                clearToastLocked()
                setCurrent(nextGroupPhotoLocked())
                updateGroupStateLocked()
            }
        }
    }

    fun closeGroup() {
        viewModelScope.launch {
            streamMutex.withLock {
                if (activeGroupInfo == null) return@withLock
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
        }
    }

    private suspend fun restoreMixedAfterGroupLocked() {
        val s = _settings.value
        val all = repo.getAllPhotos()
        val pendingIds = repo.pendingIds().toSet()
        val byId = all.associateBy { it.id }
        val restored = savedMixedCurrentId
            ?.let { byId[it] }
            ?.takeIf { inScope(it, s) && it.id !in pendingIds }
        history.clear()
        prefetchQueue.clear()
        if (restored != null) {
            val validHistory = savedMixedHistory.filter { id ->
                val item = byId[id]
                item != null && inScope(item, s) && id !in pendingIds
            }
            history.addAll(validHistory.takeLast(HISTORY_LIMIT))
            setCurrent(restored)
            _roundEmpty.value = false
            primeUpcomingLocked(restored.id)
            persistSessionLocked()
        } else {
            val scope = scopeParams(s)
            val total = repo.countInScope(scope.allScope, scope.buckets)
            if (all.isEmpty() || total == 0) {
                setCurrent(null)
                _roundEmpty.value = false
                updateUpcomingLocked(pendingIds)
            } else {
                val next = nextPhotoLocked()
                setCurrent(next)
                _roundEmpty.value = next == null
            }
            persistSessionLocked()
        }
    }

    private suspend fun nextGroupPhotoLocked(): PhotoEntity? {
        val group = activeGroupInfo ?: return null
        val s = _settings.value
        val pendingIds = repo.pendingIds().toSet()
        val available = groupPhotos.filter {
            it.id in group.photoIdSet && inScope(it, s) && it.id !in pendingIds
        }
        if (available.isEmpty()) return null
        val seen = repo.recentSeenIds()
        var candidates = available.filter { it.id !in seen }
        if (candidates.isEmpty()) {
            repo.clearRecentSeenForIds(available.map { it.id })
            candidates = available
        }
        val picked = candidates.random()
        val scope = scopeParams(s)
        val capacity = RecentSeenRules.capacity(repo.countInScope(scope.allScope, scope.buckets))
        repo.markSeen(picked.id, capacity)
        return picked
    }

    private suspend fun updateGroupStateLocked() {
        val group = activeGroupInfo ?: return
        val s = _settings.value
        val pendingIds = repo.pendingIds().toSet()
        val available = groupPhotos.filter {
            it.id in group.photoIdSet && inScope(it, s) && it.id !in pendingIds
        }
        val seen = repo.recentSeenIds()
        val seenCount = available.count { it.id in seen }.coerceAtMost(available.size)
        _activeGroup.value = ActiveGroupUiState(
            title = group.title,
            seen = seenCount,
            total = available.size,
        )
    }

    // ---- 设置 ----

    fun setFolders(folders: Set<String>) {
        viewModelScope.launch { settingsStore.setSelectedFolders(folders) }
    }

    fun toggleInfoField(field: InfoField, enabled: Boolean) {
        viewModelScope.launch { settingsStore.setInfoField(field, enabled) }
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
