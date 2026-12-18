# 「连拍·相似」堆叠效果方案 v2 · 5 种“凸显相似”对比

日期：2026-12-18 ｜ 作者：动画交互体验设计师 ｜ 状态：供 owner 选型 → 定稿交开发
Demo：`liu-similar-stacks-v2.html`（自包含单文件，浏览器直接打开；顶部标签切换 5 种方案）
测试：`test-liu-stacks-v2.mjs`（13 项方案/交互检查全过）
基线：Release 1.13（列表/组内卡片流/待删/撤销/返回恢复沿用原 Demo 与现有实现）

## 0. 一句话结论

- 老板要的是「**凸显相似**」：现在的纯色叠边只说明“一摞”，看不出里面是同一场景的连拍。
- 新出 4 种方案，都在列表里把**真实照片边缘/画面**露出来：
  - **A 真图叠层**（最稳、改动最小）：同款一摞轮廓，后两层换成真实照片边缘（压暗）。
  - **B 扇形摊开**（最像“一摞连拍照片”）：2–3 张真图像手里一摞牌微微扇开，露出左右两张真实画面。
  - **C 双联拼贴**（“相似”冲击力最强）：一格内并排/一大两小直接同时看到 2–3 张几乎相同的照片；代价是弱化“堆叠”形态。
  - **D 按住摊开**（可选增强）：静态像照片小叠，按住约 180ms 把后两张扇开露出，松手收回；点按仍直接进组内流。
- **我的建议**：优先 **A 或 B**（都保住 2 列网格与堆叠隐喻，只是把纯色叠边换成真实照片）；若想一眼对比多张选 **C**；**D 作为 A/B 的可选增强**（单独用有隐藏手势学习成本）。

## 1. 五种方案对比

| 方案 | 一眼看到什么 | 凸显相似的方式 | 堆叠隐喻 | 优点 | 代价/注意 |
|---|---|---|---|---|---|
| 基准（v1） | 正面封面 + 下方 2 条纯色叠边 + 张数 | 仅靠“叠边 + 张数”暗示一摞 | 强 | 最克制、每摞仅 1 张封面解码 | 看不出照片相似，像普通封面卡 |
| **A 真图叠层** | 正面 + 下方 2 条真实照片边缘（同场景颜色/光线） | 露出的边就是相邻连拍，静止即可感知同场景 | 强 | 改动最小；保持 175 正面与日期/张数位置 | 每摞多加载 1–2 张小缩略图；相似感比 B/C 含蓄 |
| **B 扇形摊开** | 3 张真图叠成小扇，左右后卡露出真实画面 | 旋转 + 露真图，直接看到“同场景多张” | 强 | 最有“一摞连拍牌”的画面感；2 列密度不变 | 正面封面约 143dp；每摞 2–3 张小图；旋转外缘需允许 overflow |
| **C 双联拼贴** | 一眼同时看到 2–3 张几乎一样的照片（并排/一大两小） | 不是暗示，是同时呈现多张原图直接对比 | 弱（非叠放） | 相似最直观、不依赖角标/隐藏交互；2 张时是双联对比 | 偏离“一摞卡片”；每格 2–3 张小图；封面变小 |
| **D 按住摊开** | 静态像照片小叠；按住约 180ms 后两张后层扇开露出 | 按住时才摊开对比 3 张同场景照片 | 中→强 | 静态最简洁；可按需对比；可叠加在 A/B 上 | 隐藏手势不易发现；需处理滚动误触；减少动态效果即时切换 |

## 2. 各方案视觉与动效参数

公共：2 列网格，左右边距 16dp，列距 12dp，行距 14dp；卡片圆角 8dp；1px 内描边 `rgba(255,255,255,.10)`；日期左下、张数胶囊右下（高 24dp、底色 `rgba(0,0,0,.72)`、12/650 等宽；B/D 卡片较窄时为 22dp / 11sp）；底部渐变遮罩 `rgba(0,0,0,.80) → .26@32% → 0@58%`；无外阴影/模糊。

| 方案 | 结构与几何 | 额外图片 | 动效 |
|---|---|---|---|
| A 真图叠层 | 正面 175×175（1:1）；容器高 189（下露 14）；第 2 层同宽内缩左右 4dp、下露 7dp（高 182，压暗 32%）；第 3 层内缩 8dp、下露 7dp（高 189，压暗 52%）；后层有图才放图，2 张组第 3 层为空底色 | 后层 1–2 张（建议 240×240） | 按压缩 0.985（90/140ms）；页面进入/返回沿用现有 180/120ms |
| B 扇形摊开 | 容器 175×180；每张卡宽 82%（约 143dp）、1:1、圆角 8dp、`transform-origin: 50% 84%`，top 8%；后左 `rotate(-8deg)`、后右 `rotate(8deg)`、正面 0°；2 张组只出后右一张；后层压暗 24% | 2–3 张（建议 240×240） | 静态无动效；按压缩 0.985；页面过渡同上 |
| C 双联拼贴 | 整格 175×175 圆角 8dp、`overflow:hidden`；≥3 张：左 56% 大图 + 右 44% 上下两张（2dp 黑缝）；2 张：左右各 50%（2dp 黑缝）；日期/张数叠在全格底部渐变上 | 2–3 张（建议 240×240） | 压 0.985；无其它动效 |
| D 按住摊开 | 同 B 的卡片几何与容器 175×180；默认后右 `translate(3px,7px) scale(.96)`、后左 `translate(-3px,12px) scale(.92)`（露出照片叠边）；`.peeking`：后右 `rotate(8deg)`、后左 `rotate(-8deg)` 复原 scale | 2–3 张（建议 240×240） | 按住 180ms → 摊开 170ms `EaseOut`；松手收回 150ms；位移 >8dp 取消；按住后松手不触发进入；点按直接进入；减少动态效果下切换为即时（1ms） |

公共交互不变：点一摞**直接进入组内卡片流**（不先展开）；返回按锚点恢复滚动位置；组内待删后返回，堆叠按剩余照片更新（张数角标、封面/后层取剩余前几张），剩余 <2 张的组消失；整理中/空态沿用现有。

## 3. 性能与降级

- 基准：每摞只解码 1 张封面（400×400）。
- A/B/C/D：每摞需 2–3 张缩略图；建议后层/拼贴按 **240×240** 解码（`PhotoThumbnail` 同款 Coil 内存缓存、`crossfade(false)`），**只对可见项加载**（`LazyVerticalGrid` + 视口 ±200dp）。Demo 实测：60 组初始只加载视口内约 10 组（基准 10 / 60 张；A/B/C/D 约 28 / 165 张），滚动才继续加载。
- 叠层不画外阴影/模糊/滚动视差；封面与后层图片不做每帧动画（D 只对 `rotationZ` 运动，合成层即可）。
- 若真机性能敏感：可把 A/B 的后层改成「复用当前封面同一张缩略图」（省解码但露边不是真实相邻张）；建议先用真实小图，真机实测后定。
- 减少动态效果：页面过渡 120ms 纯淡入淡出；D 摊开/收回即时切换（无过渡）；滑动/待删降级沿用现有规范。

## 4. Compose 落地建议

- 列表：沿用 `LazyVerticalGrid(columns = GridCells.Fixed(2), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 26.dp), horizontalArrangement = spacedBy(12.dp), verticalArrangement = spacedBy(14.dp), key = { it.photoIds.first() })`。
- 每项（`SimilarStackItem`）：
  - **A**：`Box(Modifier.fillMaxWidth().aspectRatio(175f / 189f))`；后层 `Box` 用 `Modifier.align(BottomCenter).fillMaxWidth().padding(horizontal = 4.dp / 8.dp).aspectRatio(...)` 或 `drawBehind` 画底色 + 圆角裁切；每层叠 `PhotoThumbnail(size 240)` + 半透明黑遮罩 + 1dp 内描边；前层 `Box` 1:1 封面 + 渐变 + 日期/张数。
  - **B**：`Box(Modifier.fillMaxWidth().aspectRatio(175f / 180f))` 内三张 `Box(Modifier.fillMaxWidth(0.82f).aspectRatio(1f).align(TopCenter).graphicsLayer { transformOrigin = TransformOrigin(0.5f, 0.84f); rotationZ = -8f / 0f / 8f })`（外层包 `padding(top)` 或用 `offset` 定 top 8%）；后层加 `Color.Black.copy(alpha = .24f)` 遮罩。
  - **C**：`Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)))`；内 `if (count >= 3) Row(horizontalArrangement = spacedBy(2.dp)) { Box(Modifier.weight(.56f).fillMaxHeight()); Column(Modifier.weight(.44f), verticalArrangement = spacedBy(2.dp)) { ...weight(1f)... } }` 底色 `#0A0A0B`；2 张时 `Row` 两个 `weight(1f)`。
  - **D**：同 B 的几何；默认/摊开两套 `rotationZ`、`translationX/Y`、`scale` 用 `animateFloatAsState` / `Animatable` 过渡（展开 170ms `EaseOut`，收回 150ms），`reducedMotion` 时用 `snapTo`；手势用 `pointerInput` 自定义：`awaitFirstDown` 起 180ms 计时、位移 >8dp 或抬起取消/关闭，`held` 状态下松手不触发点击；点按逻辑与 A/B 相同（`clickable` 或统一在 self 手势里处理，注意与列表滚动协作）。
  - 整项 `pressScale(interaction, 0.985f)`（`peeking` 时不缩放），`semantics { contentDescription = "${date}，${count} 张相似照片" }`，`Role.Button`；C 内各图 `contentDescription = null`（装饰），语义由整项承担。
- TalkBack：D 的按住预览不属于必需操作，读屏用户点入组内即可逐张查看；无需为其加自定义操作。
- 不改 `SimilarRules`（dHash、≤60s、≤8/64、建议保留排序）、`SimilarGroupsScreen` 数据来源与组内浏览/顶栏逻辑。

## 5. 待 owner 拍板

1. 五选一（或组合：例如 **A + D 按住摊开** / **B + D**）；备选 C 作为单独方案。
2. 后层真实小图（建议 240×240）是否接受每摞多 1–2 张缩略图解码（可见项才加载）；若性能敏感可退回复用封面。
3. D 是否保留（隐藏手势需要接受“用户可能不发现”；不发现也不影响点入组内逐张看）。
