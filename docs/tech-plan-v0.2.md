# 随机照片浏览 App — 技术方案 v0.2

来源：系统架构师群内评审稿（含 owner 确认项与 HDR 专项）。与 PRD v0.4、UI 原型 v1 一致。

## 0. 已确认项

- **最低版本**：minSdk 30（Android 11），不做 Android 10 及以下的删除兜底；targetSdk 随最新稳定版（Android 17 / API 37），以 owner 的 Android 17 真机为主验证。
- **删除**：只走 `MediaStore.createTrashRequest`（移入系统回收站，系统「最近删除」内可恢复），不做永久删除入口。App 二次确认 → 系统确认框（一批一次）→ 完成。
- **选型**：原生 Android（Kotlin + Jetpack Compose）确认；`domain/` 保持无 Android 依赖，留给后续 iOS。
- 权限按 Android 13+ 路径：`READ_MEDIA_IMAGES` + `READ_MEDIA_VISUAL_USER_SELECTED`（Android 14+ 部分授权）+ `ACCESS_MEDIA_LOCATION`（申请，拒绝也可用）。
- 产品经理拍板的 3 个默认项：申请 `ACCESS_MEDIA_LOCATION`；采用离线 GeoNames 城市库（包体 +2–4MB，关于页 CC BY 4.0 署名）；v1 不申请 INTERNET 权限、不做指标上报。

## 1. 技术选型

原生 Android（Kotlin + Jetpack Compose）；数据与基础库：Room（本地库）、DataStore（设置）、Coil（图片解码/缓存）、ExifInterface（读 EXIF 定位/时间）、Coroutines。

单模块，按包分层：

```
app
├─ ui/        Compose 页面 + ViewModel（浏览卡片、回忆组、待删除区、设置）
├─ data/      MediaStore 扫描、Room、DataStore、离线城市库、图片加载
└─ domain/    纯 Kotlin：不重复队列规则、分组规则、时间回退、去留状态机
```

## 2. 相册扫描 / 索引与性能（上万张）

两段式索引，**启动即可浏览**，慢的部分后台补齐。

1. **元数据扫描（快）**：MediaStore 分页查 `_ID / BUCKET_ID / DATE_TAKEN / DATE_ADDED / DATE_MODIFIED / WIDTH / HEIGHT / MIME`，过滤 `IS_PENDING=0`、`IS_TRASHED=0`（API 30+）。1 万张约 1 秒内完成入库，然后立刻可进入混合流（此时先显示日期）。
2. **EXIF 索引（慢，后台）**：只读入库时未索引或 `DATE_MODIFIED` 变化的照片，拍摄时间已存在则只读 GPS；4–6 并发协程写入 Room，带进度。1 万张约 10–30 秒。未完成时回忆组入口显示「整理中」，完成后自动可用。
3. **增量同步**：每次回到前台（ON_RESUME）做一次比对，新拍照片自动进入候选，系统里被删的照片同步清理记录（含待删除区）。
4. **大图加载**：Coil 按屏幕尺寸采样解码 + 硬件位图 + 内存缓存；预取后 2–3 张（HDR 预取降为 1–2 张）；避免 5000 万像素原图 OOM。

**时间回退规则**：`DATE_TAKEN`（EXIF）→ 缺则 `DATE_ADDED` → 再缺 `DATE_MODIFIED`。时间按本地时区取月和日。

## 3. 「最近已看队列」存储与重置

落 Room 一张小表：

```
recent_seen(photoId INTEGER PRIMARY KEY, seq INTEGER)   -- 行数 ≤ K
K = min(300, 浏览范围内照片总数 × 80%)
```

- **抽取**：候选 = 范围内照片 − `recent_seen` − `pending_delete`（组内浏览再加分组条件）；`ORDER BY RANDOM() LIMIT n` 一次取一小批（如 5 张）做预取，展示时才标记已看。
- **标记已看**：插入 `seq` 递增；若行数 > K，删掉最旧的。
- **重置**：K < 总数时为滑动窗口，候选池不会空，不需要重置；只有候选为空时清掉该候选集合对应的 `recent_seen` 记录后重抽。
- **「换一批」**：直接清空当前队列重抽起点。
- 待删照片标记后从候选中剔除，不会出现在任何流。
- **撤销（3 秒）**：删掉 `pending_delete` 一行即可；浏览历史（下滑回上一张）只保留会话栈（最近约 50 张），与当前位置一起存 DataStore，切后台不丢。

## 4. 回忆组与地点解析：离线城市库，不联网

- 不使用 Android 系统 Geocoder；随包内置离线城市库（GeoNames cities15000，约 2–4MB，CC BY 4.0 需在关于页署名），构建时生成网格/距离索引，运行时取最近城市。
- 额外权限 `ACCESS_MEDIA_LOCATION`（Android 10+）读取未打码的照片 GPS；用户拒绝也能用，只是全部归入「未知地点」。
- 分组键 = `city（或未知地点） + yyyy-MM`；组名「2023年8月 · 杭州」；≥3 张单独成组，不足归「其他回忆」；列表按月份倒序。
- v1 不申请 `INTERNET` 权限。
- 权衡：包体 +2–4MB；只有城市级；GeoNames 中文地名用 alternateNames 中文名，缺失回退英文名。
- 若回忆组排期紧，可先做纯按月分组，结构不变。

## 5. Android 权限与系统删除流程

| 版本 | 读取权限 | 删除路径 | 系统「最近删除」 |
|---|---|---|---|
| Android 11–12 (30–32) | READ_EXTERNAL_STORAGE | `MediaStore.createTrashRequest`，一次系统确认框覆盖整批 | 支持 |
| Android 13 (33) | READ_MEDIA_IMAGES | 同上 | 支持 |
| Android 14+ (34+) | READ_MEDIA_IMAGES + READ_MEDIA_VISUAL_USER_SELECTED（部分授权） | 同上 | 支持 |

- 删除优先 `createTrashRequest`；`createDeleteRequest` 为永久删除，**本产品不使用**。
- 两者都返回 `PendingIntent`，通过 `ActivityResultContracts.StartIntentSenderForResult` 启动，一批 URI 只弹一次系统确认框；单次请求 URI 数有上限（AOSP 约 2000），按批 ≤500 提交。
- Android 14+「部分照片」：用户只选了几张时 `READ_MEDIA_IMAGES` 被拒、只能看到已选照片；页面提示可重新申请「允许全部照片」，否则只在已选范围内浏览。
- 流程：App 内标记 → 待删除区 → App 二次确认（张数 + 提示系统最近删除可恢复）→ 系统确认框 → 成功后删记录、刷新列表。

## 6. 本地存储结构

```
Room:
  photo(id PK, bucketId, folder, takenAt, dateAdded, modifiedAt,
        width, height, mime, lat, lng, city, indexed)
  recent_seen(photoId PK, seq)
  pending_delete(photoId PK, markedAt)

DataStore（Preferences）:
  文件夹浏览范围（bucketId 集合）、上次模式、会话位置（当前照片 id + 历史栈）、图片信息五项开关
```

- `pending_delete` 退出后保留；启动同步时自动清理系统里已不存在的照片记录。
- 不存服务器、不建账号、无同步。

## 7. HDR 支持（v0.2 重点）

**决策**：HDR 只影响「图片解码 + 全屏渲染」一层，不影响扫描、队列、分组、删除等模块；做成可替换的解码/渲染组件，对页面透明。

1. **格式范围**
   - **Ultra HDR JPEG**（带 Gainmap，Android 14+ 系统标准）：完整支持。基础图是普通 SDR JPEG，向后兼容。
   - **10-bit HEIC（HLG/PQ 等）**：系统 `ImageDecoder` 能解码并保留色域时尽量按 HDR 显示，否则自动降级 SDR。
   - **带 Gainmap 的 HDR HEIC（Apple 风格）**：v1 不承诺 HDR，先按 SDR 显示，真机再确认系统支持度。
2. **解码**：用 Android 14+ 的 `ImageDecoder` + `Gainmap` API，硬件位图、保留宽色域与 Gainmap，不主动转 SDR。
3. **显示**：HDR 可用时走支持 HDR 的渲染表面输出到 HDR 屏；不可用或失败一律自动降级为 SDR 基础图。
   - 风险点：Compose 绘制路径对 HDR/Gainmap 的支持取决于系统版本与 HWUI 行为。若验证不通，只把全屏照片卡片的渲染换成 `SurfaceView` + 平台位图绘制（AndroidView 承载），其余 Compose 页面不动。
   - Coil 默认解码路径可能丢弃 Gainmap，必要时在图片层加自定义 HDR 解码器替换其默认 `ImageDecoder` 调用。
4. **内存与性能**：HDR 解码结果内存约为 SDR 的 2 倍以上；预取降为 1–2 张；仍按屏幕尺寸采样解码，不常驻全分辨率原图。
5. **必须真机验证的三件事**（用样张，在 Android 17 上）：
   - Ultra HDR JPEG 在浏览页确实显示 HDR 亮度、不发灰；
   - 10-bit HEIC 显示正常；
   - 强制降级路径正常（不崩溃、不黑屏）。

## 8. 其他约定

- 动图/格式：v1 用系统解码静态展示 GIF/HEIC/WEBP 首帧，RAW 不承诺支持。
- 无拍摄时间回退：`DATE_TAKEN → DATE_ADDED → DATE_MODIFIED`。
- 真机需验证：HDR 三项、系统回收站行为、权限（含 Android 14+ 部分授权）。
