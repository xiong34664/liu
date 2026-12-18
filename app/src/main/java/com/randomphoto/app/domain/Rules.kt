package com.randomphoto.app.domain
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import kotlin.math.abs
import kotlin.math.sign
import java.text.SimpleDateFormat
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.*
import kotlin.math.*
import kotlin.random.Random
// ---- 时间回退规则：DATE_TAKEN -> DATE_ADDED -> DATE_MODIFIED；展示按本地时区 ----
object TimeRules {
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    fun resolveTimestamp(dateTakenMs: Long?, dateAddedMs: Long?, dateModifiedMs: Long?): Long = dateTakenMs?.takeIf { it > 0L } ?: dateAddedMs?.takeIf { it > 0L } ?: dateModifiedMs?.takeIf { it > 0L } ?: 0L
    fun formatDate(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = if (ms <= 0L) "" else dateFormatter.format(Instant.ofEpochMilli(ms).atZone(zone))
    /** 本地时区的 yyyy-MM，用于月份分组。 */
    fun monthKey(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
    }
    fun yearMonthLabel(monthKey: String): String {
        val parts = monthKey.split('-')
        if (parts.size != 2) return monthKey
        val year = parts[0].toIntOrNull() ?: return monthKey
        val month = parts[1].toIntOrNull() ?: return monthKey
        return "${year}年${month}月"
    }
}
/** 文件名、路径、文件信息、拍摄参数等纯展示规则。 */
object PhotoFormat {
    private val exifFormats = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { isLenient = false }
    }
    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
    fun formatKind(mime: String?, displayName: String, isUltraHdr: Boolean, isMotionPhoto: Boolean): String {
        val m = mime?.lowercase(Locale.US).orEmpty(); val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        val base = when {
            m == "image/jpeg" || m == "image/jpg" || ext == "jpg" || ext == "jpeg" -> "JPEG"
            m == "image/png" || ext == "png" -> "PNG"
            m == "image/webp" || ext == "webp" -> "WEBP"
            m == "image/gif" || ext == "gif" -> "GIF"
            m == "image/heif" || ext == "heif" -> "HEIF"
            m == "image/heic" || ext == "heic" -> "HEIC"
            ext.isNotBlank() -> ext.uppercase(Locale.US)
            else -> "未知格式"
        }
        if (isMotionPhoto) return if (base == "JPEG" || base == "HEIF" || base == "HEIC") "Motion Photo · $base" else "Motion Photo"
        if (isUltraHdr) return if (base == "JPEG") "Ultra HDR JPEG" else "Ultra HDR $base"
        return base
    }
    fun formatFileInfo(width: Int, height: Int, sizeBytes: Long, mime: String?, displayName: String, isUltraHdr: Boolean, isMotionPhoto: Boolean): String = buildString {
        if (width > 0 && height > 0) append("$width × $height").append(" · ")
        append(formatSize(sizeBytes)).append(" · "); append(formatKind(mime, displayName, isUltraHdr, isMotionPhoto))
    }
    /** 缺失项省略；全部缺失返回 null（界面显示「未记录拍摄参数」）。 */
    fun formatCameraParams(focalLengthMm: Double?, aperture: Double?, exposureTimeSec: Double?, iso: Int?): String? {
        val parts = ArrayList<String>(4)
        if (focalLengthMm != null && focalLengthMm > 0.0) {
            val rounded = (focalLengthMm * 10).roundToInt() / 10.0
            parts.add(if (abs(rounded - rounded.roundToInt()) < 0.05) "${rounded.roundToInt()} mm" else String.format(Locale.US, "%.1f mm", rounded))
        }
        if (aperture != null && aperture > 0.0) parts.add("f/" + String.format(Locale.US, "%.1f", aperture))
        if (exposureTimeSec != null && exposureTimeSec > 0.0) {
            parts.add(if (exposureTimeSec >= 1.0) String.format(Locale.US, "%.1f", exposureTimeSec) + " s" else "1/${(1.0 / exposureTimeSec).roundToInt()} s")
        }
        if (iso != null && iso > 0) parts.add("ISO $iso")
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }
    /** 解析 EXIF 的 "yyyy:MM:dd HH:mm:ss"（按本地时区）。 */
    fun parseExifDateTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return try { val format = exifFormats.get()!!; format.timeZone = TimeZone.getDefault(); format.parse(raw.trim())?.time } catch (_: Exception) { null }
    }
    /** 规范化相对目录，如 "DCIM/Camera/" -> "/DCIM/Camera/"。 */
    fun normalizeRelativePath(relativePath: String?): String {
        val trimmed = relativePath?.trim().orEmpty().trim('/')
        return if (trimmed.isEmpty()) "/" else "/$trimmed/"
    }
    fun fullPath(relativePath: String?, displayName: String, storageRoot: String = "/storage/emulated/0"): String = storageRoot.trimEnd('/') + normalizeRelativePath(relativePath) + displayName
    fun folderDisplayName(relativePath: String?, displayName: String): String {
        val dir = normalizeRelativePath(relativePath)
        return if (dir == "/") "" else dir.trim('/').substringAfterLast('/')
    }
    /** 主画面地址行：有城市用城市；有 GPS 但尚无城市库时归「未知地点」；无 GPS 返回 null（只显示时间）。 */
    fun addressLabel(city: String?, lat: Double?, lng: Double?): String? {
        city?.takeIf { it.isNotBlank() }?.let { return it }
        return if (lat != null && lng != null) "未知地点" else null
    }
}
// ---- 离线最近城市索引：1° 网格 + 环形扩展 + 球面距离下界剪枝；60km 上限；距离优先，5km 内按人口消歧 ----
data class CityPoint(val lat: Double, val lng: Double, val name: String, val population: Long = 0L)
object CityRules {
    const val MAX_RADIUS_KM = 60.0
    const val TIE_RADIUS_KM = 5.0
    const val DATASET_VERSION = 2
    const val UNKNOWN_CITY = "未知地点"
    /** 存量 city 重算版本判定：资源数据集升级后每次递增，已处理过则跳过。 */
    fun needsRecalc(storedVersion: Int): Boolean = storedVersion < DATASET_VERSION
    /** 无有效坐标返回 null；60km 内无城市归「未知地点」。 */
    fun cityOrUnknown(index: CityIndex, lat: Double, lng: Double): String? =
        if (lat.isNaN() || lng.isNaN()) null else index.nearest(lat, lng) ?: UNKNOWN_CITY
    /** 仅提取重算所需字段；更新只写 city，其余字段不动。 */
    data class PhotoCity(val id: Long, val lat: Double, val lng: Double, val city: String?)
    data class CityUpdate(val id: Long, val lat: Double, val lng: Double, val city: String)
    /** 计算需要写回的行：只包含 city 变化的照片；重复调用（已更新后）返回空，保证幂等。 */
    fun planCityUpdates(photos: List<PhotoCity>, resolve: (Double, Double) -> String?): List<CityUpdate> =
        photos.mapNotNull { p ->
            val city = resolve(p.lat, p.lng) ?: return@mapNotNull null
            if (city == p.city) null else CityUpdate(p.id, p.lat, p.lng, city)
        }
}
class CityIndex(points: List<CityPoint>) {
    private val names = Array(points.size) { points[it].name }
    private val lats = DoubleArray(points.size) { Math.toRadians(points[it].lat) }
    private val lngs = DoubleArray(points.size) { Math.toRadians(points[it].lng) }
    private val pops = LongArray(points.size) { points[it].population }
    private val cells: Map<Int, IntArray> = HashMap<Int, MutableList<Int>>().also { map -> points.forEachIndexed { i, p -> map.getOrPut(cellKey(p.lat, p.lng)) { ArrayList() }.add(i) }
    }.mapValues { it.value.toIntArray() }
    /** 返回 60km 内最近城市名；无候选/超出 60km/空索引返回 null。距离接近（≤TIE_RADIUS_KM）时取人口多者。 */
    fun nearest(lat: Double, lng: Double): String? {
        if (names.isEmpty() || lat.isNaN() || lng.isNaN()) return null
        val qLat = lat.coerceIn(-90.0, 90.0); val qLng = normalizeLng(lng)
        val latCell = floor(qLat).toInt().coerceIn(-90, 89); val lngCell = floor(qLng).toInt().coerceIn(-180, 179)
        val qLatRad = Math.toRadians(qLat); val qLngRad = Math.toRadians(qLng)
        var bestKm = Double.MAX_VALUE
        val near = ArrayList<Int>(8); val nearKm = ArrayList<Double>(8)
        fun checkCell(cellLat: Int, cellLng: Int) {
            if (cellLat < -90 || cellLat > 89) return
            val bucket = cells[cellKeyOfCell(cellLat, normalizeLngCell(cellLng))] ?: return
            for (idx in bucket) {
                val d = distanceKm(qLatRad, qLngRad, lats[idx], lngs[idx])
                if (d > CityRules.MAX_RADIUS_KM) continue
                if (d < bestKm) bestKm = d
                // 只保留可能落在最近距离 ±TIE 窗口内的候选；剪枝上限单调缩小，先访问的候选不会漏。
                if (d <= bestKm + CityRules.TIE_RADIUS_KM) { near.add(idx); nearKm.add(d) }
            }
        }
        var r = 0
        while (r <= 180) {
            if (r > 0) {
                // 第 r 圈任意网格距查询点：上下边纬度差 ≥ r-1；左右边经度差 ≥ r-1 时的最短球面距离。
                val gap = r - 1
                val sideDeg = if (gap <= 90) Math.toDegrees(asin(cos(qLatRad) * sin(Math.toRadians(gap.toDouble())))) else 90.0 - abs(qLat)
                val lowerKm = 111.195 * min(gap.toDouble(), sideDeg)
                if (lowerKm > CityRules.MAX_RADIUS_KM) break
                if (bestKm < Double.MAX_VALUE && lowerKm > bestKm + CityRules.TIE_RADIUS_KM) break
            }
            if (r == 0) checkCell(latCell, lngCell) else {
                for (dLng in -r..r) { checkCell(latCell - r, lngCell + dLng); checkCell(latCell + r, lngCell + dLng) }
                for (dLat in -r + 1..r - 1) { checkCell(latCell + dLat, lngCell - r); checkCell(latCell + dLat, lngCell + r) }
            }
            r++ }
        if (near.isEmpty()) return null
        var chosen = -1; var chosenPop = Long.MIN_VALUE; var chosenKm = Double.MAX_VALUE
        for (i in near.indices) {
            val idx = near[i]; val d = nearKm[i]
            if (d > bestKm + CityRules.TIE_RADIUS_KM) continue
            val pop = pops[idx]
            if (chosen < 0 || pop > chosenPop || (pop == chosenPop && d < chosenKm)) { chosen = idx; chosenPop = pop; chosenKm = d }
        }
        return if (chosen >= 0) names[chosen] else null
    }
    private fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = lat2 - lat1; val dLng = lng2 - lng1
        val s = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(s.coerceIn(0.0, 1.0)))
    }
    private fun normalizeLng(lng: Double): Double = ((lng + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    private fun normalizeLngCell(lngCell: Int): Int = ((lngCell + 180) % 360 + 360) % 360 - 180
    private fun cellKey(lat: Double, lng: Double): Int = cellKeyOfCell(floor(lat.coerceIn(-90.0, 89.999999)).toInt(), floor(normalizeLng(lng)).toInt().coerceIn(-180, 179))
    private fun cellKeyOfCell(latCell: Int, lngCell: Int): Int = (latCell + 90) * 360 + (lngCell + 180)
    private companion object { const val EARTH_RADIUS_KM = 6371.0 }
}
// ---- 随机分组牌堆规则（纯逻辑，可注入种子随机单测） ----
object DeckRules {
    val GROUP_SIZES = listOf(10, 30, 50, 100)
    const val DEFAULT_GROUP_SIZE = 10
    fun normalizeGroupSize(value: Int): Int = if (value in GROUP_SIZES) value else DEFAULT_GROUP_SIZE
    /** 均匀 Fisher–Yates；换轮首张与上张相同则与下标 1..size-1 的随机位置交换一次。 */
    fun shuffle(ids: List<Long>, boundary: Long? = null, random: Random = Random.Default): List<Long> {
        val out = ids.toMutableList()
        for (i in out.lastIndex downTo 1) { val j = random.nextInt(i + 1); val tmp = out[i]; out[i] = out[j]; out[j] = tmp }
        return ensureBoundary(out, boundary, random)
    }
    fun candidates(scopeIds: List<Long>, pendingIds: Set<Long>): List<Long> = scopeIds.filter { it !in pendingIds }
    fun newRound(scopeIds: List<Long>, pendingIds: Set<Long>, boundary: Long?, random: Random = Random.Default): List<Long> = shuffle(candidates(scopeIds, pendingIds), boundary, random)
    fun ensureBoundary(ids: List<Long>, boundary: Long?, random: Random = Random.Default): List<Long> {
        if (ids.size <= 1 || boundary == null || ids[0] != boundary) return ids
        val out = ids.toMutableList(); val j = 1 + random.nextInt(out.size - 1)
        val tmp = out[0]; out[0] = out[j]; out[j] = tmp
        return out
    }
    fun slice(ids: List<Long>, start: Int, limit: Int): List<Long> = if (start < 0 || start >= ids.size || limit <= 0) emptyList() else ids.subList(start, minOf(ids.size, start + limit)).toList()
    fun parsePositions(value: String?): Set<Int> = value?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it >= 0 }?.toSet().orEmpty()
    fun formatPositions(positions: Set<Int>): String = positions.sorted().joinToString(",")
}
data class GroupTarget(val needsNewRound: Boolean, val startPos: Int, val size: Int, val ids: List<Long>)
data class GroupSummary(val total: Int, val viewed: Int, val pending: Int)
object DeckSessionRules {
    /** 下一组目标：仍在当前牌堆内按最新设置切片；牌堆耗尽则需新一轮。 */
    fun target(deck: List<Long>, groupStartPos: Int, groupSize: Int, setting: Int): GroupTarget {
        val nextStart = groupStartPos + groupSize
        if (nextStart >= deck.size) return GroupTarget(true, 0, 0, emptyList())
        val size = minOf(DeckRules.normalizeGroupSize(setting), deck.size - nextStart)
        return GroupTarget(false, nextStart, size, deck.subList(nextStart, nextStart + size).toList())
    }
    fun firstGroup(deck: List<Long>, setting: Int): GroupTarget {
        if (deck.isEmpty()) return GroupTarget(false, 0, 0, emptyList())
        val size = minOf(DeckRules.normalizeGroupSize(setting), deck.size)
        return GroupTarget(false, 0, size, deck.subList(0, size).toList())
    }
    fun resumeIndex(ids: List<Long>, savedIndex: Int, usable: (Long) -> Boolean): Int {
        if (ids.isEmpty()) return -1
        val start = savedIndex.coerceIn(0, ids.lastIndex)
        for (i in start until ids.size) if (usable(ids[i])) return i
        for (i in 0 until start) if (usable(ids[i])) return i
        return -1
    }
    fun nextUsableIndex(ids: List<Long>, fromExclusive: Int, usable: (Long) -> Boolean): Int {
        for (i in (fromExclusive + 1) until ids.size) if (usable(ids[i])) return i
        return -1
    }
    fun prevUsableIndex(ids: List<Long>, fromExclusive: Int, usable: (Long) -> Boolean): Int {
        for (i in (fromExclusive - 1) downTo 0) if (usable(ids[i])) return i
        return -1
    }
    fun canResume(hasSession: Boolean, roundPending: Boolean, groupStartPos: Int, groupSize: Int, deckSize: Int): Boolean =
        hasSession && !roundPending && groupSize > 0 && groupStartPos >= 0 && groupStartPos + groupSize <= deckSize
    fun summary(groupIds: List<Long>, groupSize: Int, viewedPositions: Set<Int>, pendingIds: Set<Long>): GroupSummary =
        GroupSummary(groupSize, viewedPositions.count { it in groupIds.indices }, groupIds.count { it in pendingIds })
    /** 进入新组（含漫游顶栏刷新）时只保留落在此组范围内的旧已看位置，并记入首张。 */
    fun viewedAfterResume(savedViewed: Set<Int>, ids: List<Long>, first: Int): Set<Int> =
        savedViewed.filterTo(HashSet()) { it in ids.indices }.apply { add(first) }
    /** 漫游顶栏刷新入口守卫：拾忆模式及拾忆组内浏览不触发换组。 */
    fun canRefreshRoving(inMemoryGroup: Boolean): Boolean = !inMemoryGroup
}
/** 拾忆组固定顺序列表：进入时锁定顺序，上下滑只移下标，看完一轮重置；不涉及每组张数/总结。 */
class MemoryGroupSequence(private val ids: List<Long>) {
    var index: Int = 0; private set
    var cycles: Int = 0; private set
    private val viewed = LinkedHashSet<Long>()
    val size: Int get() = ids.size
    fun current(): Long? = ids.getOrNull(index)
    fun reset(usable: (Long) -> Boolean): Long? = reset(usable, null)
    fun reset(usable: (Long) -> Boolean, startId: Long?): Long? {
        viewed.clear()
        val preferred = startId?.let { ids.indexOf(it) } ?: -1
        index = if (preferred >= 0 && usable(ids[preferred])) preferred else ids.indexOfFirst(usable)
        if (index < 0) { index = 0; return null }
        return ids[index].also { viewed.add(it) }
    }
    fun next(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index + step) % ids.size
            if (!usable(ids[i])) continue
            if (index + step >= ids.size) { viewed.clear(); cycles++ }
            index = i; viewed.add(ids[i]); return ids[i]
        }
        return null
    }
    fun prev(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index - step + ids.size * 2) % ids.size
            if (!usable(ids[i])) continue
            index = i; viewed.add(ids[i]); return ids[i]
        }
        return null
    }
    /** 只读预览相邻项，不移动下标、不改已看/循环计数；双卡跟手用作相邻卡。 */
    fun peekPrev(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index - step + ids.size * 2) % ids.size
            if (usable(ids[i])) return ids[i]
        }
        return null
    }
    fun peekNext(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index + step) % ids.size
            if (usable(ids[i])) return ids[i]
        }
        return null
    }
    fun restore(id: Long, usable: (Long) -> Boolean): Long? {
        val i = ids.indexOf(id)
        if (i < 0 || !usable(id)) return null
        index = i; viewed.add(id); return id
    }
    fun viewedCount(usable: (Long) -> Boolean): Int = viewed.count(usable)
    /** 当前位置（1-based，按可用照片计数；当前项不可用时取它之前最近的可用序号）；无可用项返回 0。 */
    fun position(usable: (Long) -> Boolean): Int {
        val total = ids.count(usable)
        if (total == 0) return 0
        return ids.take(index + 1).count(usable).coerceIn(1, total)
    }
}
// ---- 拾忆分组规则：城市（无 GPS 归「未知地点」）× 本地月份；≥3 张成组，不足归「其他回忆」 ----
object GroupingRules {
    const val UNKNOWN_CITY = "未知地点"; const val OTHER_TITLE = "其他回忆"; const val MIN_GROUP_SIZE = 3
    fun group(photos: List<GroupPhoto>, zone: ZoneId = ZoneId.systemDefault()): List<PhotoGroup> {
        if (photos.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<Pair<String, String>, MutableList<GroupPhoto>>()
        for (photo in photos) {
            val city = photo.city?.takeIf { it.isNotBlank() } ?: UNKNOWN_CITY
            buckets.getOrPut(TimeRules.monthKey(photo.takenAtMs, zone) to city) { mutableListOf() }.add(photo)
        }
        val strong = ArrayList<PhotoGroup>(buckets.size); val leftover = ArrayList<GroupPhoto>()
        for ((key, items) in buckets) {
            if (items.size >= MIN_GROUP_SIZE) {
                val sorted = items.sortedByDescending { it.takenAtMs }
                strong.add(PhotoGroup("${TimeRules.yearMonthLabel(key.first)} · ${key.second}", key.second, key.first, sorted.map { it.id }, sorted.first().takenAtMs))
            } else leftover.addAll(items)
        }
        strong.sortByDescending { it.latestAtMs }
        if (leftover.isNotEmpty()) {
            val sorted = leftover.sortedByDescending { it.takenAtMs }
            strong.add(PhotoGroup(OTHER_TITLE, "", "", sorted.map { it.id }, sorted.first().takenAtMs, isOther = true))
        }
        return strong
    }
}
data class GroupPhoto(val id: Long, val city: String?, val takenAtMs: Long)
data class PhotoGroup(val title: String, val city: String, val month: String, val photoIds: List<Long>, val latestAtMs: Long, val isOther: Boolean = false)
// ---- 拾忆浏览规则：年份分段 + 城市/年月本地搜索（纯逻辑，可单测） ----
data class YearSection(val year: Int, val groups: List<PhotoGroup>)
data class MemoryQuery(val years: Set<Int>, val months: Set<Int>, val cityTerms: List<String>)
object MemoryBrowseRules {
    private val yearMonthCn = Regex("^(\\d{4})年(\\d{1,2})月?$")
    private val yearMonthSep = Regex("^(\\d{4})[-/.](\\d{1,2})$")
    private val yearCn = Regex("^(\\d{4})年$")
    private val yearOnly = Regex("^(\\d{4})$")
    private val monthOnly = Regex("^(\\d{1,2})月$")
    /** 普通组按 month（yyyy-MM）归年；聚合组（month 为空）按最新照片所在年归组。 */
    fun yearOf(group: PhotoGroup, zone: ZoneId = ZoneId.systemDefault()): Int =
        group.month.substringBefore('-').toIntOrNull() ?: Instant.ofEpochMilli(group.latestAtMs).atZone(zone).year
    private fun monthOf(group: PhotoGroup, zone: ZoneId): Int =
        group.month.substringAfter('-', "").toIntOrNull() ?: Instant.ofEpochMilli(group.latestAtMs).atZone(zone).monthValue
    /** 年份倒序分段；同一年内保持原有组顺序（聚合组原位置保留在所属年内）。 */
    fun yearSections(groups: List<PhotoGroup>, zone: ZoneId = ZoneId.systemDefault()): List<YearSection> {
        if (groups.isEmpty()) return emptyList()
        val byYear = LinkedHashMap<Int, MutableList<PhotoGroup>>()
        for (group in groups) byYear.getOrPut(yearOf(group, zone)) { mutableListOf() }.add(group)
        return byYear.entries.sortedByDescending { it.key }.map { YearSection(it.key, it.value) }
    }
    /** 空白分词；完整命中日期格式的词归为年月约束，其余作为城市（不区分大小写包含匹配）约束，全部 AND。 */
    fun parseQuery(query: String): MemoryQuery {
        val years = LinkedHashSet<Int>(); val months = LinkedHashSet<Int>(); val terms = ArrayList<String>()
        for (token in query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val date = parseDateToken(token)
            if (date != null) { date.first?.let(years::add); date.second?.let(months::add) }
            else terms.add(token.lowercase(Locale.ROOT))
        }
        return MemoryQuery(years, months, terms)
    }
    private fun parseDateToken(token: String): Pair<Int?, Int?>? {
        yearMonthCn.matchEntire(token)?.let { return ym(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        yearMonthSep.matchEntire(token)?.let { return ym(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        yearCn.matchEntire(token)?.let { return it.groupValues[1].toInt() to null }
        yearOnly.matchEntire(token)?.let { return it.groupValues[1].toInt() to null }
        monthOnly.matchEntire(token)?.let { val m = it.groupValues[1].toInt(); return if (m in 1..12) null to m else null }
        return null
    }
    private fun ym(year: Int, month: Int): Pair<Int?, Int?>? = if (month in 1..12) year to month else null
    fun matches(group: PhotoGroup, query: MemoryQuery, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (query.years.isNotEmpty() || query.months.isNotEmpty()) {
            val year = yearOf(group, zone); val month = monthOf(group, zone)
            if (query.years.any { it != year }) return false
            if (query.months.any { it != month }) return false
        }
        if (query.cityTerms.isNotEmpty()) {
            val city = group.city.lowercase(Locale.ROOT)
            if (query.cityTerms.any { it !in city }) return false
        }
        return true
    }
    fun filter(groups: List<PhotoGroup>, query: String, zone: ZoneId = ZoneId.systemDefault()): List<PhotoGroup> {
        val parsed = parseQuery(query)
        if (parsed.years.isEmpty() && parsed.months.isEmpty() && parsed.cityTerms.isEmpty()) return groups
        return groups.filter { matches(it, parsed, zone) }
    }
}
// ---- 那年今日：本地时区同月同日、年份 < 当前年；多个历史年份取最近一年 ----
object AnniversaryRules {
    fun group(photos: List<GroupPhoto>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): PhotoGroup? {
        val matched = photos.filter { photo ->
            val date = Instant.ofEpochMilli(photo.takenAtMs).atZone(zone).toLocalDate()
            date.year < today.year && date.monthValue == today.monthValue && date.dayOfMonth == today.dayOfMonth
        }
        if (matched.isEmpty()) return null
        val year = matched.maxOf { Instant.ofEpochMilli(it.takenAtMs).atZone(zone).year }
        val selected = matched.filter { Instant.ofEpochMilli(it.takenAtMs).atZone(zone).year == year }.sortedByDescending { it.takenAtMs }
        val yearsAgo = today.year - year
        return PhotoGroup("$yearsAgo 年前的今天 · ${selected.size} 张", "", "", selected.map { it.id }, selected.first().takenAtMs)
    }
}
// ---- 放大后拖动：橡皮筋阻尼 / fling 落点 / 边界钳制（纯逻辑，可单测） ----
object ZoomPanRules {
    const val RUBBER_LIMIT_DP = 24f
    const val RUBBER_DAMP_DP = 64f
    const val FLING_MS = 250
    fun clampPan(value: Float, bound: Float): Float = value.coerceIn(-bound, bound)
    /** 越界量经橡皮筋阻尼映射到 [-limitPx, limitPx]：方向跟随越界，渐近但不超过上限。 */
    fun rubberBand(overshootPx: Float, limitPx: Float, dampPx: Float): Float {
        if (overshootPx == 0f || limitPx <= 0f || dampPx <= 0f) return 0f
        val sign = if (overshootPx > 0f) 1f else -1f
        return sign * limitPx * (1f - exp(-abs(overshootPx) / dampPx))
    }
    /** 松手轻 fling 落点：线性减速（平均速度减半），落点硬钳制在 ±bound 内，不甩出边界。 */
    fun flingTarget(start: Float, velocityPxPerSec: Float, bound: Float, durationMs: Int = FLING_MS): Float {
        val seconds = durationMs.coerceAtLeast(0) / 1000f
        return clampPan(start + velocityPxPerSec * seconds * 0.5f, bound)
    }
}
// ---- 手势规则 ----
internal enum class GestureDownAction { HANDLE, DRAIN }
internal fun gestureDownAction(isFlying: Boolean): GestureDownAction = if (isFlying) GestureDownAction.DRAIN else GestureDownAction.HANDLE
/**
 * 每次手势循环先挂起等待按下事件；若照片正在飞出，则排空到所有手指抬起并忽略本次手势。
 * 不能先同步早退：Compose 的 awaitEachGesture 在块返回后若当前事件已全部抬起会立即再次进入，造成主线程空转（ANR）。
 */
internal suspend fun AwaitPointerEventScope.awaitUsableDown(isFlying: Boolean): PointerInputChange? {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (gestureDownAction(isFlying) == GestureDownAction.HANDLE) return down
    do { val event = awaitPointerEvent() } while (event.changes.any { it.pressed })
    return null
}
// ---- 待删除区多选：选择集合 / 全选切换 / 批量移出目标与计数（纯逻辑，可单测） ----
object PendingSelectionRules {
    fun toggle(selected: Set<Long>, id: Long): Set<Long> = if (id in selected) selected - id else selected + id
    fun count(selected: Set<Long>, orderedIds: List<Long>): Int = orderedIds.count { it in selected }
    fun isAllSelected(selected: Set<Long>, orderedIds: List<Long>): Boolean = orderedIds.isNotEmpty() && orderedIds.all { it in selected }
    /** 未全选时全选当前列表；已全选时清空。 */
    fun toggleAll(selected: Set<Long>, orderedIds: List<Long>): Set<Long> = if (isAllSelected(selected, orderedIds)) emptySet() else orderedIds.toSet()
    /** 批量移出目标保持当前列表顺序，忽略列表中已不存在的选中 id。 */
    fun targets(selected: Set<Long>, orderedIds: List<Long>): List<Long> = orderedIds.filter { it in selected }
}
// ---- 待删除区大图浏览：循环切换 + 移出后的停留位置（纯逻辑，可单测） ----
object PendingViewerRules {
    fun nextIndex(current: Int, size: Int): Int = if (size <= 1) 0 else (current.coerceAtLeast(0) + 1) % size
    fun prevIndex(current: Int, size: Int): Int = if (size <= 1) 0 else (current.coerceAtLeast(0) - 1 + size) % size
    /** 移出当前张后停留位置：优先同下标的下一张，已是最后一张则回上一张；列表空返回 -1。 */
    fun indexAfterRestore(removedIndex: Int, remainingSize: Int): Int = when {
        remainingSize <= 0 -> -1
        removedIndex < 0 -> 0
        else -> removedIndex.coerceAtMost(remainingSize - 1)
    }
}
// ---- 相似照片清理（5a 规则版）：截图按路径/相册名匹配，大图按大小阈值 ≥ 5MB；确定、本地、零算法 ----
data class CleanupPhoto(val id: Long, val bucketId: String, val relativePath: String, val folder: String, val displayName: String, val sizeBytes: Long, val timeMs: Long)
enum class CleanupKind { SCREENSHOT, LARGE }
data class CleanupCategory(val kind: CleanupKind, val title: String, val ids: List<Long>) { val count: Int get() = ids.size }
object CleanupRules {
    const val LARGE_THRESHOLD_BYTES = 5L * 1024 * 1024
    /** 路径/相册名/文件名（不区分大小写）包含任一关键词即视为截图。 */
    val SCREENSHOT_KEYWORDS = listOf("screenshot", "screen_shot", "screenshots", "截屏", "截图", "屏幕截图")
    fun isScreenshot(relativePath: String, folder: String, displayName: String): Boolean {
        val haystack = "$relativePath/$folder/$displayName".lowercase(Locale.ROOT)
        return SCREENSHOT_KEYWORDS.any { haystack.contains(it) }
    }
    fun isLarge(sizeBytes: Long): Boolean = sizeBytes >= LARGE_THRESHOLD_BYTES
    /** 截图按拍摄时间倒序；大图按文件大小倒序（同大小再按时间、id 倒序）。已待删/不在当前范围的照片不进入列表。 */
    fun categorize(photos: List<CleanupPhoto>, pendingIds: Set<Long>, allScope: Boolean, buckets: Set<String>): List<CleanupCategory> {
        val usable = photos.filter { it.id !in pendingIds && (allScope || it.bucketId in buckets) }
        val shots = usable.filter { isScreenshot(it.relativePath, it.folder, it.displayName) }
            .sortedWith(compareByDescending<CleanupPhoto> { it.timeMs }.thenByDescending { it.id }).map { it.id }
        val large = usable.filter { isLarge(it.sizeBytes) }
            .sortedWith(compareByDescending<CleanupPhoto> { it.sizeBytes }.thenByDescending { it.timeMs }.thenByDescending { it.id }).map { it.id }
        return listOf(CleanupCategory(CleanupKind.SCREENSHOT, "截图", shots), CleanupCategory(CleanupKind.LARGE, "大图", large)).filter { it.ids.isNotEmpty() }
    }
}
// ---- 连拍/相似聚合（5b）：64 位 dHash + 时间邻近聚类（纯逻辑，可单测） ----
object DHashRules {
    const val WIDTH = 9; const val HEIGHT = 8; const val BITS = 64
    /** 9×8 灰度（行优先）：每行相邻左右比较，左亮于右记 1，共 8×8 = 64 位。 */
    fun hash(gray: IntArray): Long {
        require(gray.size >= WIDTH * HEIGHT) { "gray must have at least ${WIDTH * HEIGHT} values" }
        var hash = 0L; var bit = 0
        for (y in 0 until HEIGHT) {
            val row = y * WIDTH
            for (x in 0 until WIDTH - 1) {
                if (gray[row + x] > gray[row + x + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }
    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
data class SimilarPhoto(val id: Long, val bucketId: String, val width: Int, val height: Int, val sizeBytes: Long, val timeMs: Long, val dHash: Long? = null)
data class SimilarGroup(val photoIds: List<Long>, val timeMs: Long) { val count: Int get() = photoIds.size }
object SimilarRules {
    const val MAX_TIME_GAP_MS = 60_000L
    const val MAX_HAMMING_DISTANCE = 8
    const val MIN_GROUP_SIZE = 2
    /** 建议保留优先：分辨率（宽×高）高→低，其次文件大小大→小，其次时间新→旧，最后 id 升序保证确定性。 */
    fun suggestKeepOrder(photos: List<SimilarPhoto>): List<SimilarPhoto> = photos.sortedWith(
        compareByDescending<SimilarPhoto> { it.width.toLong() * it.height.toLong() }
            .thenByDescending { it.sizeBytes }.thenByDescending { it.timeMs }.thenBy { it.id }
    )
    /**
     * 时间升序贪心 + 种子锚定：以未分组照片为种子，只吸收后续 60 秒内且与种子汉明距离 ≤8 的照片。
     * 组内成员彼此与种子比较，天然限制最大时间跨度 ≤60s 且不产生链式误聚；≥2 张成组，单张不成组。
     * 过滤：待删/范围外/无 hash 不参与。返回组按最新拍摄时间倒序。
     */
    fun cluster(photos: List<SimilarPhoto>, pendingIds: Set<Long>, allScope: Boolean, buckets: Set<String>): List<SimilarGroup> {
        val usable = photos.filter { it.dHash != null && it.id !in pendingIds && (allScope || it.bucketId in buckets) }
            .sortedWith(compareBy<SimilarPhoto> { it.timeMs }.thenBy { it.id })
        val groups = ArrayList<SimilarGroup>(); val used = HashSet<Long>(usable.size)
        for (i in usable.indices) {
            val seed = usable[i]; if (seed.id in used) continue
            val seedHash = seed.dHash ?: continue
            val members = ArrayList<SimilarPhoto>(); members.add(seed)
            var j = i + 1
            while (j < usable.size) {
                val cand = usable[j]
                if (cand.timeMs - seed.timeMs > MAX_TIME_GAP_MS) break
                val candHash = cand.dHash
                if (candHash != null && cand.id !in used && DHashRules.hamming(seedHash, candHash) <= MAX_HAMMING_DISTANCE) {
                    members.add(cand); used.add(cand.id)
                }
                j++
            }
            if (members.size >= MIN_GROUP_SIZE) {
                used.add(seed.id)
                val ordered = suggestKeepOrder(members)
                groups.add(SimilarGroup(ordered.map { it.id }, members.maxOf { it.timeMs }))
            }
        }
        return groups.sortedWith(compareByDescending<SimilarGroup> { it.timeMs }.thenBy { it.photoIds.min() })
    }
}
// ---- 方案 B 扇形堆叠 + 顶部照片手势切换（v3 规格纯逻辑：槽位/姿态/阈值/状态转换） ----
enum class StackSlot { F, R, L, P, NX }
data class StackPose(
    val txDp: Float = 0f, val tyDp: Float = 0f, val rot: Float = 0f,
    val scale: Float = 1f, val alpha: Float = 1f, val dim: Float = 0f, val z: Int = 0,
)
data class StackTrack(val slot: StackSlot, val to: StackPose, val durationMs: Int)
data class SwipeSample(val xDp: Float, val tMs: Long)
object SimilarStackRules {
    const val AXIS_LOCK_DP = 8f
    const val DIST_THRESHOLD_DP = 44f
    const val VELOCITY_THRESHOLD_DP_MS = 0.45f
    const val MIN_FLICK_DIST_DP = 12f
    const val SOFT_START_DP = 72f
    const val SOFT_FACTOR = 0.35f
    const val CARD_W_DP = 143f
    const val CANCEL_MS = 220
    const val RETURN_MS = 240
    const val FRONT_MS = 180
    const val BACK_MS = 220
    const val HIDE_MS = 200
    const val VELOCITY_WINDOW_MS = 100L
    val PoseF = StackPose(txDp = 0f, tyDp = 0f, rot = 0f, scale = 1f, alpha = 1f, dim = 0f, z = 30)
    val PoseR = StackPose(rot = 8f, dim = 0.24f, z = 20)
    val PoseL = StackPose(rot = -8f, dim = 0.24f, z = 10)
    val PoseHide = StackPose(tyDp = 4f, rot = 0f, scale = 0.94f, alpha = 0f, dim = 0.24f, z = 0)
    val PoseHideL = StackPose(tyDp = 4f, rot = -8f, scale = 0.94f, alpha = 0f, dim = 0.24f, z = 0)
    fun slotsFor(n: Int): List<StackSlot> = when {
        n < SimilarRules.MIN_GROUP_SIZE -> emptyList()
        n == 2 -> listOf(StackSlot.F, StackSlot.R)
        n == 3 -> listOf(StackSlot.F, StackSlot.R, StackSlot.L)
        else -> listOf(StackSlot.F, StackSlot.R, StackSlot.L, StackSlot.P, StackSlot.NX)
    }
    fun canonicalPose(slot: StackSlot): StackPose = when (slot) {
        StackSlot.F -> PoseF
        StackSlot.R -> PoseR
        StackSlot.L -> PoseL
        StackSlot.P, StackSlot.NX -> PoseHide
    }
    /** 槽位照片在组内建议保留顺序中的循环下标：F=front, R=+1, L=+2, P=+N-1, NX=+3。 */
    fun variant(n: Int, front: Int, slot: StackSlot): Int {
        require(n >= SimilarRules.MIN_GROUP_SIZE) { "n must be >= 2" }
        val k = Math.floorMod(front, n)
        val offset = when (slot) {
            StackSlot.F -> 0
            StackSlot.R -> 1
            StackSlot.L -> 2
            StackSlot.P -> n - 1
            StackSlot.NX -> 3
        }
        return (k + offset) % n
    }
    fun progress(dxDp: Float): Float = minOf(1f, abs(dxDp) / DIST_THRESHOLD_DP)
    fun dampDx(dxDp: Float): Float {
        val a = abs(dxDp)
        if (a <= SOFT_START_DP) return dxDp
        return sign(dxDp) * (SOFT_START_DP + (a - SOFT_START_DP) * SOFT_FACTOR)
    }
    fun dragRotation(txDp: Float): Float = (txDp / CARD_W_DP * 15f).coerceIn(-9f, 9f)
    fun dragScale(dxDp: Float): Float = 1f + 0.02f * progress(dxDp)
    /** 拖动中：仅顶部 F 跟手，其余卡按方向预就位；reduced 时只保留 F 的 translationX。 */
    fun dragPoses(n: Int, dxDp: Float, reduced: Boolean): Map<StackSlot, StackPose> {
        val map = slotsFor(n).associateWith { canonicalPose(it) }.toMutableMap()
        val tx = dampDx(dxDp)
        map[StackSlot.F] = StackPose(
            txDp = tx, tyDp = 0f,
            rot = if (reduced) 0f else dragRotation(tx),
            scale = if (reduced) 1f else dragScale(dxDp),
            alpha = 1f, dim = 0f, z = PoseF.z,
        )
        if (reduced || dxDp == 0f) return map
        val p = progress(dxDp)
        val dim = PoseR.dim - 0.14f * p
        if (dxDp < 0f) {
            map[StackSlot.R] = canonicalPose(StackSlot.R).copy(rot = 8f * (1f - p), dim = dim)
        } else when {
            n == 2 -> map[StackSlot.R] = canonicalPose(StackSlot.R).copy(rot = 8f * (1f - p), dim = dim)
            n == 3 -> map[StackSlot.L] = canonicalPose(StackSlot.L).copy(rot = -8f * (1f - p), dim = dim)
            else -> map[StackSlot.P] = StackPose(
                txDp = 0f, tyDp = 4f * (1f - p), rot = 0f, scale = 0.94f + 0.06f * p,
                alpha = ((p - 0.15f) / 0.85f).coerceIn(0f, 1f), dim = dim, z = 15,
            )
        }
        return map
    }
    fun forwardFor(dxDp: Float): Boolean = dxDp < 0f
    fun shouldCommit(dxDp: Float, velocityDpPerMs: Float): Boolean =
        abs(dxDp) >= DIST_THRESHOLD_DP ||
            (abs(velocityDpPerMs) >= VELOCITY_THRESHOLD_DP_MS && abs(dxDp) >= MIN_FLICK_DIST_DP)
    fun pruneSamples(samples: MutableList<SwipeSample>, nowMs: Long) {
        while (samples.size > 2 && nowMs - samples[0].tMs > VELOCITY_WINDOW_MS) samples.removeAt(0)
    }
    fun velocityOf(samples: List<SwipeSample>): Float {
        if (samples.size < 2) return 0f
        val a = samples.first(); val b = samples.last()
        return (b.xDp - a.xDp) / maxOf(1L, b.tMs - a.tMs).toFloat()
    }
    fun nextFront(front: Int, n: Int, forward: Boolean): Int =
        if (forward) (front + 1) % n else Math.floorMod(front - 1, n)
    fun cancelTracks(n: Int): List<StackTrack> =
        slotsFor(n).map { StackTrack(it, canonicalPose(it), CANCEL_MS) }
    fun commitTracks(n: Int, forward: Boolean): List<StackTrack> {
        val out = ArrayList<StackTrack>(4)
        fun add(slot: StackSlot, to: StackPose, durationMs: Int) { out.add(StackTrack(slot, to, durationMs)) }
        if (forward) {
            add(StackSlot.F, if (n == 2) PoseR else if (n == 3) PoseL else PoseHideL, RETURN_MS)
            add(StackSlot.R, PoseF, FRONT_MS)
            if (n >= 3) add(StackSlot.L, PoseR, BACK_MS)
            if (n >= 4) add(StackSlot.NX, PoseL, BACK_MS)
        } else {
            add(StackSlot.F, PoseR, RETURN_MS)
            when {
                n == 2 -> add(StackSlot.R, PoseF, FRONT_MS)
                n == 3 -> { add(StackSlot.L, PoseF, FRONT_MS); add(StackSlot.R, PoseL, BACK_MS) }
                else -> { add(StackSlot.P, PoseF, FRONT_MS); add(StackSlot.R, PoseL, BACK_MS); add(StackSlot.L, PoseHideL, HIDE_MS) }
            }
        }
        return out
    }
    /** 旧槽位元素在切换后的新角色（与 commitTracks 的落点一致，用于无缝重绑定）。 */
    fun roleMappingAfter(n: Int, forward: Boolean): Map<StackSlot, StackSlot> = when {
        n == 2 -> mapOf(StackSlot.F to StackSlot.R, StackSlot.R to StackSlot.F)
        n == 3 && forward -> mapOf(StackSlot.F to StackSlot.L, StackSlot.R to StackSlot.F, StackSlot.L to StackSlot.R)
        n == 3 -> mapOf(StackSlot.F to StackSlot.R, StackSlot.L to StackSlot.F, StackSlot.R to StackSlot.L)
        forward -> mapOf(
            StackSlot.F to StackSlot.P, StackSlot.R to StackSlot.F, StackSlot.L to StackSlot.R,
            StackSlot.NX to StackSlot.L, StackSlot.P to StackSlot.NX,
        )
        else -> mapOf(
            StackSlot.F to StackSlot.R, StackSlot.P to StackSlot.F, StackSlot.R to StackSlot.L,
            StackSlot.L to StackSlot.NX, StackSlot.NX to StackSlot.P,
        )
    }
    fun lerpPose(a: StackPose, b: StackPose, e: Float): StackPose = StackPose(
        txDp = a.txDp + (b.txDp - a.txDp) * e,
        tyDp = a.tyDp + (b.tyDp - a.tyDp) * e,
        rot = a.rot + (b.rot - a.rot) * e,
        scale = a.scale + (b.scale - a.scale) * e,
        alpha = a.alpha + (b.alpha - a.alpha) * e,
        dim = a.dim + (b.dim - a.dim) * e,
        z = b.z,
    )
}
// ---- 清理统计（9.7）：成功回调后按本地自然月累计张数与估算字节；纯逻辑可单测 ----
data class CleanupMonthStat(val monthKey: String, val count: Int, val bytes: Long)
data class CleanupTotals(val count: Int, val bytes: Long)
object CleanupStatsRules {
    const val TABLE_NAME = "cleanup_stat"
    const val CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS `cleanup_stat` (`monthKey` TEXT NOT NULL, `count` INTEGER NOT NULL, `bytes` INTEGER NOT NULL, PRIMARY KEY(`monthKey`))"
    fun monthKey(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String = TimeRules.monthKey(nowMs, zone)
    fun yearKey(monthKey: String): String = monthKey.substringBefore('-')
    fun sum(stats: List<CleanupMonthStat>): CleanupTotals = CleanupTotals(stats.sumOf { it.count }, stats.sumOf { it.bytes })
    fun forMonth(stats: List<CleanupMonthStat>, monthKey: String): CleanupTotals = sum(stats.filter { it.monthKey == monthKey })
    fun forYear(stats: List<CleanupMonthStat>, yearKey: String): CleanupTotals = sum(stats.filter { yearKey(it.monthKey) == yearKey })
    /**
     * 一次「系统回收站删除成功」回调的写入记录：只统计数据库里仍存在的照片（按 id 去重，避免重复计数）；
     * 未知/负数 size 按 0；没有任何已知照片返回 null（不写入）。取消/失败不调用此口径。
     */
    fun record(ids: List<Long>, sizeById: Map<Long, Long>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): CleanupMonthStat? {
        val known = ids.distinct().filter { it in sizeById }
        if (known.isEmpty()) return null
        return CleanupMonthStat(monthKey(nowMs, zone), known.size, known.sumOf { (sizeById[it] ?: 0L).coerceAtLeast(0L) })
    }
    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            else -> "$b B"
        }
    }
    fun summaryLine(total: CleanupTotals): String = "已清理 ${total.count} 张 · 估算释放 ${formatBytes(total.bytes)}"
    const val CALIBER_NOTE = "已移入系统回收站 · 估算释放空间"
}
