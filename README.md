# 流

> 把手机相册变成一盒随机照片组：像刷短视频一样一张张看，顺手清掉废片，也能回到过去某段回忆。

**流** 是一款原生 Android 应用（Kotlin + Jetpack Compose）：每次打开随机进入一组照片（默认 10 张），上下滑浏览、左右滑标记待删除；看完一组只告诉你「清理了多少张」，随后自然进入下一组。另有「拾忆」按城市 × 月份重看旧照片。全程本地处理，**不申请网络权限、无账号、不上传**。

[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.0-7F52FF?logo=kotlin&logoColor=white)](#技术栈)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.12.01-4285F4?logo=jetpackcompose&logoColor=white)](#技术栈)
[![Android](https://img.shields.io/badge/Android-11%2B%20(minSdk%2030)-3DDC84?logo=android&logoColor=white)](#技术栈)
[![Version](https://img.shields.io/badge/release-1.15-111111)](docs/CHANGELOG.md)

## 目录

- [产品理念](#产品理念)
- [功能特性](#功能特性)
- [技术栈与架构](#技术栈与架构)
- [隐私声明](#隐私声明)
- [构建与安装](#构建与安装)
- [项目结构](#项目结构)
- [文档索引](#文档索引)
- [版本里程碑](#版本里程碑)
- [已知限制与后续规划](#已知限制与后续规划)
- [数据来源与致谢](#数据来源与致谢)

## 产品理念

人们相册里全是随手拍，不爱整理：想清理懒得一张张翻，想回忆也找不到入口。
「流」把相册变成随机抽取的「照片组」：**主动刷**（不是被动推送）、**只有一个动作**（待删除；不操作即保留）、**纯本地**（无网络）、**克制极简**（全黑沉浸、照片是唯一主角）。

## 功能特性

### 漫游（默认模式）

- **随机分组**：每组 10 / 30 / 50 / 100 张（默认 10，设置可改，从下一组生效）；后台洗牌成固定牌堆并按组切片；一轮内不重复，跨轮允许随机重复并避免连续同图；候选池 = 当前文件夹范围 − 待删除区。
- **组内固定顺序**：上滑下一张、下滑上一张，来回始终同一张（双向双卡跟手）。
- **结果页**：组尾上滑或最后一张标待删后进入；只展示大数字 Y +「张照片已清理」+「下一组」；下一组在后台提前切好并预解码，点击 ≤200ms 无 loading。
- **点顶栏「流」**：漫游下立即换到下一组（无总结页、无 loading）；拾忆下随机进入一组回忆。
- **持久化**：退出/杀进程恢复未完成组与位置；停在结果页重进直接进入下一组，不重播旧结果。

### 拾忆（回忆模式）

- **城市 × 月份分组**：离线 GeoNames 城市库（城市级）；无 GPS 归「未知地点」，不足 3 张归「其他回忆」；组名如「2023年8月 · 杭州」。
- **列表体验**：按年份吸顶分段；顶部一行轻搜索（城市 / 年月，含「未知地点」），返回保持搜索词与滚动位置；「那年今日」卡片（同月同日有历史照片才出现）；时间倒序。
- 组内浏览复用同一套卡片 / 手势 / 待删除，无结果页；不套用每周组张数。

### 手势与查看

- 上下滑切换照片；左右滑标记待删除（左右边缘 24dp 留给系统返回；横 22%W、纵 15%H、轴锁 8dp；3 秒撤销；仅左右滑时显示圆形删除提示，静止不残留）。
- 双击 2×（以点按位置为中心）、双指 1–4× 捏合、放大后单指拖动（250ms 轻惯性 + 边界硬钳制 / ≤24dp 软回弹）、单击显隐控件与信息、长按 LIVE 460ms 原地同尺寸播放（松手停止）。
- **HDR**：Ultra HDR JPEG 完整支持，10-bit HEIC 尽力，失败自动降级 SDR，不提示、不崩溃。
- **图片显示**：等比 `contain` 完整显示不裁剪。
- **图片信息**：左下角默认仅时间（`yyyy-MM-DD`）+ 地址（无标签）；右下信息图标 → 底部蒙层展示五项（时间、地址、文件信息、拍摄参数、文件路径）；点击路径直接拉起系统相册并定位当前照片。
- **待删除大图**：支持上下滑切换与缩放/拖动。

### 待删除与清理

- **待删除区**：网格缩略图、大图查看、单张恢复；长按缩略图进入选择态（已选 N / 全选 / 取消），底部「移出待删除 N」批量恢复；系统返回先退选择态。
- **统一确认**：App 二次确认 → 系统确认（`MediaStore.createTrashRequest`，移入系统回收站 30 天可恢复；单批 ≤500，一批一次系统确认）；不提供永久删除入口。
- **清理统计**：系统删除成功回调后本地记录张数与估算字节，按自然月聚合；关于页展示累计与今年/本月数量（无独立月报页、无推送、无上报）。

### 相似照片 / 连拍聚合清理

- 入口：设置 →「相似照片」；清理页分三行（0 张不显示）：**截图**、**大图**、**连拍·相似**。
  - 截图：按路径/相册/文件名匹配截屏关键词，按时间倒序。
  - 大图：文件大小 ≥ 5MB，按大小倒序。
  - 连拍·相似：后台低优先级分批计算本地 64 位 dHash；拍摄时间 ≤60s 且汉明距离 ≤8/64 聚类（≥2 张成组、不链式扩大）；组内按分辨率 → 文件大小 → 时间“建议保留优先”排序。
- **扇形真图堆叠列表（方案 B）**：2 列网格；每摞露出后左 −8°、后右 +8° 的真实照片边（后层压暗 24%，2 张组只叠后右），日期与张数固定在底部叠层；仅加载可见项缩略图。
- **顶部照片左右滑切换**（v3 规格）：左拖下一张 / 右拖上一张成组循环；44dp 位移阈值或快扫 0.45dp/ms（≥12dp）；预就位卡随进度转正提亮，松手取消 220ms 回位 / 过阈值 ≤240ms EaseOut 收口；减少动态效果即时收口。
- 点一摞直接进入组内卡片流（从当前正面开始），只做逐张左右滑待删除；**不自动删、无并排对比页、无一键全删**。

### 设置

- 每组张数：10 / 30 / 50 / 100（默认 10，下一组生效）
- 文件夹：浏览范围多选（默认全部；改范围立即作废旧牌堆并从新范围第 1 组重开）
- 手势说明：6 条「图标 + 一句话」
- 隐私说明、关于（版本读取包信息 + 清理统计 + GeoNames 署名）

### 无障碍与降级

- TalkBack 自定义操作：「标记待删除」「下一张 / 上一张」（LIVE 额外「播放 LIVE」）；toast `Polite`；信息蒙层与路径按钮可操作。
- **减少动态效果**：系统动画缩放为 0 时，自绘动画降级为淡入淡出或直接就位；阈值、时长与功能不变。
- 触觉仅四类：标记待删除（`CONFIRM`）、撤销（`CLOCK_TICK`）、确认删除（`CONFIRM`）、完成一组（`CLOCK_TICK`）；只跟随系统触感开关，无 App 内开关。

## 技术栈与架构

| 维度 | 选型 |
|---|---|
| 语言 / UI | Kotlin 2.3.0、Jetpack Compose（BOM 2024.12.01）、Material 3 |
| 架构 | 单 module，`data/` `domain/` `ui/`；`AppViewModel` + 不可变状态；纯逻辑抽进 `domain/Rules.kt`（可单测） |
| 存储 | Room 2.7.2（当前 v4，迁移保留数据）、DataStore Preferences 1.1.7、ExifInterface 1.3.7 |
| 图片 | Coil 2.7.0（按屏采样解码 + 预取）；HDR `ImageDecoder` + Gainmap；Motion Photo 解包 |
| 相册索引 | MediaStore 两段式：元数据快扫 → 后台 EXIF 并发索引；增量同步 |
| 城市 | 内置 GeoNames `cities15000`（约 915KB，CC BY 4.0，关于页署名） |
| 构建 | AGP 8.13.2、KSP 2.3.4、JDK 17；minSdk 30 / compileSdk & targetSdk 37；R8 + 资源压缩 |
| 测试 | 116 项 JVM 单元测试（牌堆/分组/聚类统计/动效与边界） |

**关键设计**

- **随机分组**：IO 线程每轮一次 Fisher–Yates 洗牌写入 Room `deck` 表；每组是牌堆连续 N 张切片；组会话状态持久化（DataStore），组内滑动只移动下标（O(1)，不查全表、不重随机）。
- **下一组预计算**：进入本组即切好下一组切片；末组后台立即重洗下一轮；组尾/结果页预解码下一组首图。
- **相似聚类**：后台单线程分批算 64 位 dHash 存库，不阻塞浏览；聚类纯内存 O(n)。
- **共用图片舞台**：浏览 / 待删除大图 / 清理分类组共用 `PhotoStage`（手势、缩放、双卡跟手、降级）。

## 隐私声明

- **不申请 `INTERNET` 权限**：从系统层面保证照片与坐标不可能被上传；无账号、无云同步、无统计上报、无广告 SDK。
- 权限仅：`READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED`（Android 14+ 部分授权）、`READ_EXTERNAL_STORAGE`（≤ Android 12）、`ACCESS_MEDIA_LOCATION`（读照片 GPS 用于显示城市；拒绝仍可用，地点归「未知地点」）。
- 删除只走 `MediaStore.createTrashRequest` 移入系统回收站，30 天内可由系统「最近删除」恢复。
- 所有数据（牌堆、待删除区、设置、清理统计）仅存本机。

## 构建与安装

**环境**：JDK 17、Android SDK（compileSdk 37）、Android 11+（API 30）设备。

```bash
git clone https://github.com/xiong34664/liu.git
cd liu
# 如未设置 ANDROID_HOME，在根目录创建 local.properties（不入库）：
# sdk.dir=/path/to/Android/sdk

./gradlew testDebugUnitTest        # 运行单元测试
./gradlew assembleDebug            # 调试包：app/build/outputs/apk/debug/app-debug.apk
```

**Release 构建（可选）**：正式发版签名配置放在根目录 `local.properties`（不入库），字段：
`releaseStoreFile`（keystore 绝对路径）、`releaseStorePassword`、`releaseKeyAlias`、`releaseKeyPassword`。
未配置时 release 构建自动回退为 debug 签名，仅用于本地验证。仓库不包含任何签名文件或密码。

```bash
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk（R8 + 资源压缩，约 3.5 MB）
```

## 项目结构

```
.
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/cities15000.tsv            # 离线 GeoNames 城市库
│       ├── java/com/randomphoto/app/
│       │   ├── MainActivity.kt
│       │   ├── data/Data.kt                  # Room / DataStore / 相册索引 / 城市库 / 图片解码
│       │   ├── domain/
│       │   │   ├── Rules.kt                  # 牌堆、分组、聚类、统计等纯逻辑
│       │   │   └── DualCardMotion.kt         # 双卡跟手运动规则
│       │   └── ui/
│       │       ├── AppViewModel.kt
│       │       ├── ViewerScreen.kt           # 浏览页 / 结果页 / 共用顶栏
│       │       ├── Screens.kt                # 拾忆 / 待删除 / 设置 / 隐私等
│       │       ├── PhotoStage.kt             # 共用图片舞台（手势/缩放/降级）
│       │       ├── Base.kt                   # 基础组件 / 图片加载 / 路径打开相册
│       │       └── Motion.kt                 # 动效常量 / 触觉 / 减少动态效果
│       └── res/...
├── docs/                                     # PRD、技术方案、UI 原型、动效与交互规范
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
└── gradlew / gradlew.bat
```

## 文档索引

| 文档 | 路径 |
|---|---|
| 产品需求文档（最新 v0.6） | [docs/PRD-v0.6.md](docs/PRD-v0.6.md)（历史版本：v0.4 ~ v0.5.4 同目录） |
| 技术方案 v0.3 | [docs/tech-plan-v0.3.md](docs/tech-plan-v0.3.md) |
| UI 交互原型 v1.3 | [docs/UI-v1.3-final.html](docs/UI-v1.3-final.html) |
| 动效与手感规范 + 验收清单 | [docs/ux-polish/liu-motion-spec-v1.md](docs/ux-polish/liu-motion-spec-v1.md) · [liu-motion-acceptance-v1.md](docs/ux-polish/liu-motion-acceptance-v1.md) · [可交互原型](docs/ux-polish/liu-motion-v1.html) |
| 相似/连拍堆叠设计（方案 B） | [docs/ux-polish/liu-similar-stacks-v2-notes.md](docs/ux-polish/liu-similar-stacks-v2-notes.md) · [Demo](docs/ux-polish/liu-similar-stacks-v2.html) |
| 顶部照片切换动画规格 v3 | [docs/ux-polish/liu-similar-stack-swipe-v3-spec.md](docs/ux-polish/liu-similar-stack-swipe-v3-spec.md) · [Demo](docs/ux-polish/liu-similar-stack-swipe-v3.html) |
| 更新日志 | [docs/CHANGELOG.md](docs/CHANGELOG.md) |

## 版本里程碑

当前 `main` 最新：**1.15**（versionCode 18）。完整记录见 [docs/CHANGELOG.md](docs/CHANGELOG.md)。

- **1.1**：首个 Release——随机分组、拾忆、待删除区 + 系统回收站、图片信息与路径直开相册、LIVE/HDR、手势与隐私。
- **1.2 – 1.3**：手感与微交互打磨（跟手 / 过渡 / 触觉 / 减少动态效果）；删除滑动提示修复（仅左右滑显示圆形删除指引，静止不残留）。
- **1.4 – 1.5**：结果页精简为只展示「清理了多少张」；时间格式精简为 `yyyy-MM-DD`。
- **1.6**：小修包（TalkBack 下一张/上一张、版本号读包信息、手势说明 6 条、漫游首屏「整理中」、随机拾忆）+ 放大后拖动惯性/软回弹。
- **1.7 – 1.9**：那年今日；拾忆年份分段 + 城市/年月搜索；待删除区多选批量恢复。
- **1.10 – 1.11**：「相似照片」入口 + 截图/大图 + 连拍·相似 dHash 聚类。
- **1.12 – 1.13**：清理统计；上下滑双卡跟手（通过真机帧耗时/内存门槛）。
- **1.14 – 1.15**：修复待删除大图手势/组内序号/待删角标；相似/连拍列表改为 B 方案扇形真图堆叠 + 顶部照片左右滑切换。

## 已知限制与后续规划

**当前限制**

- 仅 Android（iOS 规划中，`domain/` 层不含 Android 依赖）。
- 图片范围不含视频（GIF/HEIC/WEBP 按静态首帧展示；RAW 不承诺）；视频纳入浏览与清理单独立项。
- 部分真机项待补测：TalkBack 实际语音动作、HDR 混刷与 10-bit HEIC 实图、1 万张相册 dHash 真机耗时/发热、相似聚类阈值实拍复核、N≥4 堆叠真机走查。
- 应用图标为极简占位矢量图标，尚未品牌化。

**后续规划（尚未排期）**

- 视频纳入浏览与清理；App 锁 + 私密照片不进流；桌面/锁屏照片小组件；模糊照片识别；iOS 版。

## 数据来源与致谢

- 城市数据：[GeoNames](https://www.geonames.org/) `cities15000`（CC BY 4.0），已内置于 `app/src/main/assets/cities15000.tsv`，关于页署名。
- 本项目由产品经理、UI/UED 设计师、系统架构师、动画交互体验设计师、全栈项目开发工程师在 Orca 多智能体协作下完成。

## License

本仓库暂未声明开源许可证（默认保留所有权利）。如需开源分发，请补充 `LICENSE` 文件（如 MIT / Apache-2.0）。
