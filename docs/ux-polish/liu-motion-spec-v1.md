# 「流」手感与微交互 · 动效与手感规范 v1.0

日期：2026-12-16 ｜ 作者：动画交互体验设计师 ｜ 状态：待评审（产品经理 → UI/UED → 全栈开发）
基线：PRD v0.5.3 ｜ UI v1.3 ｜ 需求 Brief v0.1 ｜ 代码 `main@ed8c204`（`ViewerScreen.kt` 已核对）
配套交付：可交互原型 [`liu-motion-v1.html`](./liu-motion-v1.html) ｜ 验收清单 [`liu-motion-acceptance-v1.md`](./liu-motion-acceptance-v1.md)

---

## 0. 阅读方式与约束

- 每条规范按 **触发 → 效果（属性 / 时长 / 缓动 / 参数）→ 结束状态** 描述，并标注 **触觉 / 降级 / Compose 实现 / 与现状差异**。
- 单位：`ms`、`dp`，`W` = 屏宽，`H` = 屏高（均指可用窗口 px，与现有代码 `width` / `height` 一致）。速度阈值沿用现有 px/ms 口径（`|delta| / elapsedMs`），**不换算**，避免改变手感。
- **不改**：横阈值 `0.22W`、纵阈值 `0.15H`、速度阈值 `0.55px/ms`、轴锁 `8dp`、边缘避让 `24dp`、双击窗 `300ms / 28dp`、双击 `2×`、捏合 `1–4×`、长按 LIVE `460ms`、撤销 `3000ms`、切组 `≤200ms`、每组张数、总结口径、所有页面结构与文案。
- **只改**：时长、缓动、位移/缩放/透明度、触觉时机、降级分支、过渡一致性。不新增可见按钮、常驻提示、装饰或新页面。
- 代码实现以现有 7 个 `.kt` 文件为基础，新增建议控制在 **一个 ~70 行的小文件 `Motion.kt` + 少量就地改动**，不引入新依赖与抽象层。

---

## 1. 动效原则（本轮落地口径）

1. **跟手层与响应层分离**
   - 跟手层（手指按住期间）：位移/缩放/平移 **1:1** 跟手，**不加缓动、不平滑、不延迟**。
   - 响应层（松手、点击、状态切换后）：由系统补完动作，短促、无过冲，且 **不阻塞下一次操作**。
2. **无弹跳**：除"边界橡皮筋"（仅拖动过程中，松手即回位，且无过冲）外，所有曲线不允许 overshoot。不做数字滚动/count-up、不做缩放强调、不做弹性弹层。
3. **安静克制**：只能量状态与因果。大多数动效 `120–260ms`；宁少勿多——滑动切换、缩放、显示 LIVE 都不加触觉，不加进度条/骨架屏/微光。
4. **一致**：同类语义同一组参数——"进场/回位"用 `EaseOut`，"显隐/淡入/交叉淡化"用 `EaseInOut`，"飞出/退场"用 `EaseFly / EaseIn`。按压反馈全应用同一套。
5. **可打断、不阻塞**：所有动画从当前视觉值接管（取消旧动画、从当前值继续）；入场动画期间可立即开始下一次手势；只有"待删除飞出 `220ms`"与"缩放重置 `200ms`"短暂屏蔽照片层新手势（现有 `isFlying` / `ignoreUntilUp` 语义）。
6. **静默降级**：系统关闭触感 → 无震动；开启"移除动画/动画时长缩放 0" → 位移、旋转、缩放动画取消，只保留 ≤120ms 淡入淡出，功能、阈值与时长不变。
7. **性能红线**：动画帧只改 `graphicsLayer` 的 `translationX/Y、scaleX/Y、rotationZ、alpha` 或 `Modifier.alpha`；不在动画/手势路径做解码、数据库、列表重建；`requestLayout` / 重组不进入每帧。

---

## 2. 设计 Token

### 2.1 缓动曲线

| Token | cubic-bezier | Compose（`CubicBezierEasing`） | 用途 |
|---|---|---|---|
| `EaseOut` | `(0.2, 0.72, 0.25, 1)` | `CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)`（现有 `EaseOut`） | 回位、吸附、双击缩放、入场、LIVE 淡入、按压抬起、页面/弹层进入 |
| `EaseInOut` | `(0.4, 0, 0.2, 1)` | `CubicBezierEasing(0.4f, 0f, 0.2f, 1f)`（新增 `EaseInOut`） | 控件显隐、总结淡入、tab 内容交叉淡化、颜色/胶囊选中态、LIVE 淡出 |
| `EaseFly` | `(0.22, 0.56, 0.35, 1)` | `CubicBezierEasing(0.22f, 0.56f, 0.35f, 1f)`（现有 `EaseFly`） | 待删除飞出 |
| `EaseIn` | `(0.4, 0, 1, 1)` | `CubicBezierEasing(0.4f, 0f, 1f, 1f)`（新增 `EaseIn`） | 退场淡出（toast 退出、弹层退出、飞出透明度、页面退出） |

> 不再引入 Spring（除现有 `Animatable` 不需要）；"回弹"一律是 `EaseOut` 无损回位。UI v1.3 规格表中的 "滑动吸附 260ms `cubic-bezier(.2,.72,.25,1)`、删除飞出 220ms、按压 90–120ms 缩放 0.94–0.97、减少动态效果 120ms 淡入淡出" 全部沿用并在此细化。

### 2.2 时长

| Token | ms | 用途 |
|---|---|---|
| `PRESS_IN` / `PRESS_OUT` | `90` / `140` | 全部按压缩放与底色（按下快、抬起慢） |
| `FAST` | `120` | 颜色/胶囊选中态、微交互、LIVE 进出淡入淡出（进 120 / 出 100） |
| `TAB` | `140` | tab 选中态颜色、页面/tab 内容交叉淡化（150） |
| `CHROME_IN` / `CHROME_OUT` | `160` / `140` | 单击显隐控件（显示 160 `EaseOut` / 隐藏 140 `EaseInOut`） |
| `TOAST_IN` / `TOAST_OUT` | `180` / `140` | toast 进/出 |
| `FLY` | `220` | 待删除飞出 |
| `ZOOM` | `220` | 双击 1× ↔ 2× |
| `REBOUND` | `200` | 捏合释放回 1×、纵向边界回位、撤销恢复（`RESTORE` 200） |
| `SNAP` | `260` | 横/纵向未过阈值回位；上下张入场（`ENTER` 260） |
| `SUMMARY_IN` | `220` | 总结页内容淡入（整屏底色 `#000` 无动画） |
| `NEXT_GROUP_IN` | `180` | 下一组 / 「流」换组首图入场（点击到首帧 ≤200ms） |
| `LIVE_IN` / `LIVE_OUT` | `120` / `100` | 长按 LIVE 原图矩形淡入 / 松手淡出 |
| `SHEET_IN` / `SHEET_OUT` | `260` / `180` | 底部弹层（信息蒙层/确认）位移；遮罩淡入 200 / 淡出 180 |
| `PAGE_IN` / `PAGE_OUT` | `180` / `120` | 全屏页面（设置/拾忆组/待删除区） |
| `GUIDE_IN` / `GUIDE_OUT` | `200` / `160` | 引导蒙层 |
| `IMG_IN` | `160` | 图片首次解码/降级 SDR 就绪后的淡入（缓存命中不淡入） |

### 2.3 位移、缩放、透明度

| 场景 | 位移 | 缩放 | 透明度 |
|---|---|---|---|
| 控件显隐（顶栏 / 左下信息 / 信息按钮） | 顶栏 `y: -8dp ↔ 0`；底部 `y: +8dp ↔ 0` | 无 | `1 ↔ 0` |
| toast | 进入 `y: 8dp→0`；退出 `y: 0→6dp` | 无 | `0 ↔ 1` |
| 总结内容（三列数字 + 按钮） | `y: 6dp→0` | 无 | `0→1` |
| 下一组 / 「流」换组首图 | `y: 6%H→0` | 无 | `0→1` |
| 上下张入场（enter-next / enter-prev） | 下一张 `+14%H→0`；上一张 `-14%H→0` | 无 | `0.72→1` |
| 撤销恢复（restore-in） | 无 | `0.97→1` | `0.5→1` |
| 待删除拖动 | `x: dx`（1:1）；`rotationZ: clamp(dx/W × 6°, ±8°)` | 无 | 拖动中保持 `1` |
| 待删除飞出 | `x → dir × 1.15W`；`rotationZ → dir × 8°` | 无 | `1→0.15`（`EaseIn`） |
| 上下拖动 | `y: dy`（1:1）；组首越界：`y = 24dp × (1 − e^(−|dy| / 64dp))` | 无 | `1 − |y|/H × 1.1`，下限 `0.48` |
| 捏合/放大 | 平移 1:1，硬限制在 `±maxPan(zoom)` | `zoom ∈ [1, 4]` | 无 |
| 双击放大 | 以点按位置为焦点（现有公式），硬限制在 `maxPan(2)` | `1→2` / `当前→1` | 无 |
| 底部弹层 | `y: 100%H→0`（进入）/ `→100%H`（退出） | 无 | 遮罩 `0→0.66` |
| 全屏页面 | `y: 8dp→0`（进入）；退出无位移 | 无 | `0→1` / `1→0` |
| 按压缩放 | — | `RoundIconButton` / tab / 「流」 / toast 撤销 `0.94`；`PrimaryButton` `0.97`；组卡片 / 待删除缩略图 `0.985`；设置行仅底色 `#19191B` | — |
| 栏位/胶囊选中 | 无滑动指示条；只变色 | 无 | — |

### 2.4 触觉（Haptic）

实现：`LocalView.current.performHapticFeedback(constant)`（**不带** `FLAG_IGNORE_GLOBAL_SETTING`，自动跟随系统"触感反馈"开关；`minSdk 30` 可直接用 `CONFIRM`）。**禁止** `Vibrator` / `VibrationEffect` / 自定义波形 / 长震。

| 事件 | 触发时机 | 常量（`android.view.HapticFeedbackConstants`） | 体感 | 说明 |
|---|---|---|---|---|
| 标记待删除 | 松手判定通过（或速度甩出）那一帧，与飞出动画同帧启动 | `CONFIRM` | 极轻"嗒" | 先触觉后视觉；未过阈值回位不震 |
| 撤销 | 点中「撤销」并成功恢复后一帧 | `CLOCK_TICK` | 更轻 | 与标记区分但不抢 |
| 确认删除 | 在 App 二次确认弹层点确认按钮（`MediaStore.createTrashRequest` 调起前） | `CONFIRM` | 极轻 | 系统确认框自带的触觉不动 |
| 完成一组 | 进入总结页首帧（上滑过尾 / 标记最后一张飞出完成） | `CLOCK_TICK` | 极轻 | 只一次；「下一组」按钮不震 |
| **不加触觉**：滑动阈值跨过过程、上下切换照片、双击/捏合缩放、长按 LIVE 开始或停止、单击显隐、tab 切换、「流」换组、toast 出现本身、信息蒙层/页面切换 | — | — | — | 避免连续浏览时持续震手；阈值状态由徽标满透明度 + 拖动距离表达 |

> 关闭方式：系统设置"触感反馈"或省电/勿扰策略（由 `performHapticFeedback` 自动遵守）。**本轮不加 App 内触感开关**（会新增设置项与界面，超出范围）；如 PM 需要，另立需求。原型中触觉以手机内浮层标注模拟，方便评审。

### 2.5 减少动态效果（Reduce Motion）降级

检测：读取 `Settings.Global.ANIMATOR_DURATION_SCALE`（为 `0f` 视为开启；Android 无障碍"移除动画"及开发者选项"动画时长缩放 0"）。Compose 自带动画会跟随系统缩放归零，但 `pointerInput` 里手写的 `animate()` 与自绘 transform 不一定，**必须显式分支**。提供 `val reducedMotion = rememberReducedMotion()` 并在各个自绘动画处传入。

| 交互 | 正常 | 减少动态效果 |
|---|---|---|
| 左右滑跟手 | 1:1 + 倾斜 | 保留 1:1 位置跟手（用户直接控制，不做自动倾斜视觉可保留或置 0；建议偏移保留、旋转置 0），**取消飞出位移/旋转**：判定通过 → 卡片 100ms 淡出 → 提交 + 下一张 120ms 淡入 |
| 未过阈值回位 | 260ms `EaseOut` | 立即复位（0ms），徽标 100ms 淡出 |
| 上下张入场 / 回位 | 14%H 位移 + 淡入 260ms / 回位 260ms | 无位移：仅 120ms 淡入；回位立即复位 |
| 总结页出现 | 200/220ms 淡入 + 6dp 位移 | 120ms 纯淡入，无位移 |
| 下一组切换 | 180ms 位移 + 淡入 | 120ms 纯淡入（仍 ≤200ms） |
| 撤销恢复 | 200ms `scale .97→1` + 淡入 | 120ms 纯淡入 |
| toast | 180/140ms 位移 + 淡入淡出 | 100ms 纯淡入淡出，时长仍 3000ms |
| 控件显隐 | 140/160ms 位移 + 淡入淡出 | 120ms 纯淡入淡出，无位移 |
| 双击缩放 | 220ms 动画 | 立即跳到目标 2× / 1×（捏合与放大拖动仍是 1:1 直接操作） |
| 捏合释放回 1× | 200ms `EaseOut` | 立即复位 |
| LIVE 原位播放 | 120ms 淡入 / 100ms 淡出 | 80ms 淡入 / 80ms 淡出（不移位、不缩放；LIVE 本身是用户主动播放的内容，不取消） |
| 按压反馈 | 90/140ms 缩放 | 保留（小范围按压不属于位移运动；如系统缩放归零可保持 90ms 或缩短至 60ms，不阻塞点击） |
| 页面/弹层/tab 内容 | 位移 + 淡入淡出 | 仅 120ms 淡入淡出 |
| 触觉、阈值、超时、焦点 | — | 完全不变 |

> 原则：减少动态效果 ≠ 减少功能或反馈。所有状态变化仍由静态线索表达（徽标、计数、文案、toast）。

---

## 3. 逐项规范（对应 Brief §4 清单）

### 3.1 左右滑 · 标记待删除（清单 #1）

**触发**：单指在中间区域按下（起点距左右边缘 ≥ `24dp`，否则不进入手势、不消费事件）；移动 > `8dp` 轴锁判定 `|dx| > |dy|`。

**效果**
| 阶段 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| 跟手 | `translationX = dx`（1:1，不阻尼）；`rotationZ = clamp(dx / W × 6°, ±8°)`；`translationY = 0`；`alpha = 1`（不淡化） | 无（直接跟手） | 照片随手指水平移动，带轻微倾斜（过阈值 22%W 时倾斜约 1.3°，克制） |
| 意图徽标 | 轴锁后出现：46dp 圆，top center（顶栏下，约 `top 104dp`），方向箭头，颜色 `#FF625B`；`alpha = clamp(0.55 + 0.45 × p, 0.55, 1)`，`p = |dx| / (0.22W)`；出现 `scale 0.86→1` | 透明度随拖动即时；出现 `100ms EaseOut` | `p ≥ 1` 时透明度为 1（不脉冲、不变色、不震动） |
| 松手判定 | `|dx| ≥ 0.22W` 或 `|vx| ≥ 0.55 px/ms`（`|dx| / elapsedMs`，沿用现有"整段平均速度"口径）→ 提交（方向取 `dx` 符号）；否则取消 | — | 二选一 |
| 提交飞出 | `translationX → dir × 1.15W`，`rotationZ → dir × 8°`（从当前值连续出发）；`alpha → 0.15` | `220ms`；位移/旋转 `EaseFly`；透明度 `EaseIn` | 飞出期间 `isFlying = true`：照片层新手势被丢弃（不排队、不强触下一张）；顶栏/撤销仍可点 |
| 提交落地 | 动画结束（220ms）调用 `vm.markPending(photoId)`；下一张按 **3.2 入场** 呈现（enter-next） | — | 当前张移入待删除、计数角标 +1、toast 进（见 3.4）；若为组内最后一张则进总结页（见 3.3） |
| 取消回位 | `translationX → 0`，`rotationZ → 0` | `260ms EaseOut`，无过冲 | 干净回到原位；新拖拽可立即打断并从当前值继续 |
| 异常兜底 | `markPending` 未接受/协程取消：`isFlying=false`、偏移/旋转清零、清徽标 | 即时 | 画面不锁死 |

**触觉**：提交那一帧 `CONFIRM`（先触觉后视觉，同帧启动飞出）。取消回位无触觉。

**降级**：不飞出；判定通过后卡片 `100ms` 淡出（`alpha→0`，`EaseInOut`）→ 调用 `markPending`、下一张 `120ms` 淡入；期间 `isFlying` 维持同样输入屏蔽（100ms）。取消回位即时复位；跟手位移保留、旋转置 0（可接受）。

**Compose 实现**
- 现有 `pointerInput` 已具备 `dragOffset` / `rotation` / `axis` / `isFlying` / `awaitUsableDown`；只需把 `ui.rotation = delta.x / width * 2.2f` 改为 `ui.rotation = (delta.x / width * 6f).coerceIn(-8f, 8f)`，并在提交分支加 `alpha` 动画与触觉。
- 用现有 `animate(0f, 1f, tween(220, easing = EaseFly))` 驱动 `dragOffset.x` 与 `rotation`；透明度用同循环 `alpha = 1f - 0.85f * EaseIn.transform(t)` 或独立 `alpha` 状态。
- 触觉：`val haptic = LocalView.current`；提交分支首行 `haptic.performHapticFeedback(HapticFeedbackConstants.CONFIRM)`。
- 手势启动（轴锁那一帧）若回位动画仍在进行：先取消动画协程并以当前 `dragOffset/rotation` 为起点继续（避免跳变）。用一个 `Job?` 记录当前 settle/fly 动画并在新 down 时 `cancel()`。
- `motionAlpha`：`if (reducedMotion) tween(100, EaseInOut)` 分支；`isFlying` 期间若 reduced 则 100ms 后提交。

**与现状差异**：倾斜系数 2.2→6 °/W（阈值处 1.3° 轻微物理感），飞出终角 12°→8°、透明度→0.15、结束调用不变；新增触觉与降级分支；阈值与 `isFlying` 语义不变。

---

### 3.2 上下滑 · 切换照片（清单 #2）

**触发**：轴锁判定 `|dy| ≥ |dx|`。组内固定顺序（上滑下一张、下滑上一张，位置不重排）。

**效果**
| 阶段 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| 跟手（组内普通） | `translationY = dy`（1:1）；`alpha = clamp(1 − |dy| / H × 1.1, 0.48, 1)`；`rotationZ = 0`、`scale = 1`；不缩放 | 无 | 照片 1:1 跟随手指上下移动并渐隐 |
| 跟手（组首下滑，无上一张） | 橡皮筋阻尼：`translationY = +24dp × (1 − e^(−|dy| / 64dp))`（渐近 24dp，不硬撞墙）；`alpha = 1 − |y|/H × 1.1`；徽标：向下箭头、`alpha 0.5`（不发红，提示到头了） | 无 | 下拉最多 ~24dp 弹性阻力 |
| 意图徽标 | 轴锁后出现：46dp 圆、白色箭头（上/下）；`p = |dy| / (0.15H)`；`alpha = clamp(0.55 + 0.45p, 0.55, 1)`；`scale 0.86→1` | 即时透明度 / 出现 `100ms EaseOut` | `p ≥ 1` 时 alpha=1 |
| 松手（组首下滑） | `translationY → 0`、`alpha → 1` | `200ms EaseOut` | 停在第一张；无触觉、无 toast |
| 松手判定（组内） | `|dy| ≥ 0.15H` 或 `|vy| ≥ 0.55 px/ms` → 切换（`dy < 0` 下一张 / `dy > 0` 上一张）；否则回位 | — | — |
| 取消回位 | `translationY → 0`、`alpha → 1` | `260ms EaseOut` | 回到当前张原位，无过冲 |
| 提交切换（下一张 / 上一张） | 旧张本帧移除；新张入场：`translationY` 从 `±14%H`（下一张从下 +，上一张从上 −）→ `0`；`alpha 0.72 → 1` | `260ms EaseOut`（沿用 UI v1.3 `enter-next/enter-prev`） | 新张就位；**入场动画不拦截指针**，下一次按下/拖动立即生效 |
| 组尾上滑（漫游） | 跟手/判定同上；提交后不切照片，进入总结页（3.3） | — | 见 3.3 |
| 拾忆组内 | 组内顺序固定；首/尾按现有（首张下滑为边界；组尾若无下一张同走边界回位；若有循环则沿用循环入场），不改行为 | 同组内 | 不变 |

**快速连滑**：新张入场动画进行中按下并移动超过 `8dp` → 取消入场动画，从**当前视觉位移/透明度**作为基准继续 1:1 拖动（不跳、不卡）；不排队、不丢弃。每次提交状态同步切换（`goNext/goPrev` 为 O(1) 现有逻辑）。

**触觉**：切换与边界回位均**不触发**（避免连续浏览持续震动）；进入总结页见 3.3。

**降级**：不位移；入场 `opacity 0→1` `120ms EaseInOut`；回位/边界回位立即复位（0ms）；跟手仍 1:1（用户直接控制）。

**Compose 实现**
- 现有纵向分支已有 `dragOffset.y` 与 `alpha`（`1 - |y|/H*1.1`，下限 0.48）；只改：下发前检查"是否有上一张/下一张"（从 VM 暴露 `canGoPrev` / `isLastInRoving` 或回调），决定是否使用阻尼公式与边界徽标透明度。
- 入场动画：在 `ViewerContent` 的 `remember(photo.id)` 之外保留 `var navDir by remember { mutableStateOf(0) }`，每次 `goNext/goPrev/goNextGroup/skip` 成功后置方向；进入 `ViewerContent` 后 `LaunchedEffect(photo.id)` 启动 `Animatable(1f)` → `animateTo(0f, tween(260, EaseOut))`，在 `graphicsLayer` 中叠加 `translationY += navDir * 0.14f * height * anim.value`、`alpha *= 0.72f + 0.28f * (1 - anim.value)`。拖动轴锁时 `animJob?.cancel()` 并 `snapTo(0f)`（并把当前叠加量并入拖动基准，简化写法可接受 1 帧内接管，实测不跳即可）。
- 阻尼公式以 px 计算：`limitPx = 24.dp.toPx()`、`y = sign * limitPx * (1 - exp(-abs(dy) / (64.dp.toPx())))`。
- 阈值、速度判定保持现有数值。

**与现状差异**：现状成功切换是瞬时换图、无入场动画；本规范统一为 UI v1.3 的 260ms 入场（`EaseOut`），并补齐组首橡皮筋、快速连滑打断规则、降级分支。**不采纳** UI v1.3 原型 JS 里 `dy * 0.82` 的阻尼——它让跟手变成 0.82:1，与"1:1 跟手"原则冲突，统一改为 1:1。

---

### 3.3 组尾 → 总结页 → 下一组（清单 #3）

**触发**：① 漫游组内最后一张上滑松手过阈值；② 最后一张标记待删飞出完成（220ms 后）；③ 调试/直接进入（不属产品路径）。

**效果**
| 阶段 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| 总结页出现 | 整屏 `#000` 直接呈现（不做整屏位移/缩放）；三列统计（`本组 / 已看 / 待删除` 数字与标签）与「下一组」按钮：`alpha 0→1`、`translationY 6dp→0` | `220ms EaseOut`（`SummaryStat` 与按钮同组，不设 stagger） | 数字为最终值直接显示；**不做 count-up / 滚动 / 弹跳 / 缩放强调** |
| 数字变化（撤销） | 「待删除」直接更新为最新值；无数字动画 | 即时 | 与 toast 同步；不做过渡，避免跳动 |
| 点「下一组」 | 按下缩放 0.97（90ms）；抬起触发 `vm.nextGroupFromSummary()`；总结页本帧移除；下一组首图入场：`alpha 0→1`、`translationY 6%H→0` | `180ms EaseOut` | 点击到下一组首图首帧 **≤200ms**（状态同步切换 + 首图已预取，无 loading / 无转圈 / 无白屏） |
| 连点保护 | 点击后 `summary` 状态立即置空；后续点击丢弃；一次点击只前进一组 | 即时 | 不跳组 |
| 总结页撤销 toast | 位于底部按钮上方（`bottom 92dp`）；撤销后总结页立即切回浏览，被恢复照片以 restore-in 200ms 出现 | 见 3.4 | 待删数 -1、回到原张 |
| 空组/单张 | 统计口径不变（`本组 / 已看 / 待删除`，现有 VM 逻辑） | — | 不新增空态动画 |

**触觉**：进入总结页首帧 `CLOCK_TICK` 一次；「下一组」按钮无触觉。

**降级**：总结内容 120ms 纯淡入无位移；下一组首图 120ms 纯淡入（仍 ≤200ms）；其余不变。

**Compose 实现**
- `SummaryScreen` 进入时用 `animateFloatAsState` / `Animatable` 驱动内容 `alpha` 与 `translationY`（`6.dp`），一次 220ms；按钮同组淡入。不做 `AnimatedContent` 包整屏（避免转场延迟叠加到 200ms 预算）。
- 下一组首图入场复用 3.2 的 `enter` 机制，新增方向 `NEXT_GROUP`：`alpha 0→1`、位移 `6%H→0`、`tween(180, EaseOut)`。
- 性能可沿用现有 `Log.i("FlowPerf", "first_frame_next_group")`（`ViewerScreen.kt:100`）实测点击→首帧；验收口径 ≤200ms。
- 连点保护：`nextGroupFromSummary()` 已有 `if (!inSummary) return`，保持同步置位即可。

**与现状差异**：现状总结页无进场动画、下一组首图无入场（瞬时换）；新增淡入与 180ms 入场、进入总结页触觉。功能与口径不变。

---

### 3.4 3 秒撤销（清单 #4）

**触发**：任意标记待删除成功（飞出结束/降级淡出后）。

**效果**
| 阶段 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| toast 进入（无 toast 在场） | `alpha 0→1`、`translationY 8dp→0`（锚定底部 22dp / 总结页 92dp；左右 16dp；圆角 8；底色 `#242426`） | `180ms EaseOut` | 文案「已移到待删除」+ 计数 + 48dp「撤销」 |
| 停留 | 3000ms 自每次标记成功起算（含 180ms 进场）；**不加进度条**（与 App 现状和 UI v1.3 移动端一致） | — | — |
| 连续标记（toast 已在场） | 文案/计数原地更新，**不重播进场、不位移、不闪烁**；3s 计时重置；撤销目标始终为最近一次标记 | 原地更新（可选 100ms 内透明度保持 1） | 不跳、不叠加多条 toast |
| 撤销点击 | 点击「撤销」→ `vm.undoLastMark()` 成功：toast `alpha→0`、`translationY 0→6dp`；被恢复照片回到原位置（组内索引不变），以 restore-in 出现：`scale 0.97→1`、`alpha 0.5→1` | toast 出 `140ms EaseIn`；恢复 `200ms EaseOut` | 撤销目标待删标记移除、计数角标 -1；若在总结页：同帧切回浏览并显示恢复张；若当前已是别的照片：切到恢复张并恢复原位置 |
| 撤销超时 / 无操作 | 3000ms 到：清除 `undo` 状态；toast 退场 `alpha→0`、`translationY 0→6dp` | `140ms EaseIn` | 不可再撤销；退场结束后移出组合 |
| 其他 toast（「已移到系统最近删除」2200ms、「无法打开」1600ms） | 同一套进出场，无 action 按钮 | 同进/出 | 不抢焦点、不阻塞手势 |

**触觉**：标记成功 `CONFIRM`（见 3.1）；点击撤销成功 `CLOCK_TICK`；toast 出现/消失本身不震。

**降级**：进退场仅 100ms 淡入淡出，无位移；restore-in 改为 120ms 纯淡入；时长与目标逻辑不变。

**Compose 实现**
- 现有 `ToastBar` 是无动画 `Row`；在调用处包 `AnimatedVisibility(visible = toast != null)` 或给 `ToastBar` 内部加 `AnimatedContent`？推荐：在 `ViewerScreen` / `SummaryScreen` / 列表中统一用一个 `AnimatedVisibility` + `fadeIn(tween(180, EaseOut)) + slideInVertically(tween(180, EaseOut)) { it / 7 }`（≈8dp，`it/7` 对 56dp 高度近似；更精确用 px 常量）与 `fadeOut(tween(140, EaseIn)) + slideOutVertically(tween(140, EaseIn)) { it / 9 }`。
- 连续标记不重播：`toast` 非空期间内容随 `ToastState` 重组、`AnimatedVisibility` 保持 `visible=true` 即可天然原地更新；不要用 `key(toast)` 触发重建。
- 撤销点击处 `LocalView.current.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)`。
- 恢复入场复用 3.2 `restore-in`（`scale .97→1`、`alpha .5→1`、200ms `EaseOut`）。

**与现状差异**：新增 toast 进出场与恢复入场动画（UI v1.3 原型的 `restore-in` 在 App 中尚未实现）；连续标记原地更新为新增明确口径；时长/目标逻辑不变。

---

### 3.5 单击隐藏 / 显示控件与信息（清单 #5）

**触发**：单击（位移 < `8dp` 且未触发其他手势），在 `300ms` 双击判定窗内无第二次点击后执行；与现有 `handleTap` 一致。放大/缩小（双击）时自动隐藏控件的逻辑保持不变。

**效果**
| 状态 | 元素 | 属性与参数 | 时长 / 缓动 |
|---|---|---|---|
| 隐藏（visible→hidden） | 顶栏（流 / 漫游｜拾忆 / 齿轮 / 待删除区） | `alpha 1→0`、`translationY 0→-8dp`；结束后不可点/移出组合 | `140ms EaseInOut` |
| | 左下时间+地址两行、右下信息按钮 | `alpha 1→0`、`translationY 0→+8dp` | `140ms EaseInOut` |
| | LIVE 小标 | 仅 `alpha 1→0`（不位移） | `140ms EaseInOut` |
| 显示（hidden→visible） | 同上全部 | `alpha 0→1`、位移 `±8dp→0` | `160ms EaseOut` |
| 隐藏状态下 | 照片手势层 | 完全不受影响：上下切、左右删、双击/捏合、长按 LIVE 照常；再次单击恢复全部控件 | — |

- 控件显隐不影响手势徽标、toast、待删除飞出的可见性。
- 单击延迟 `300ms` 为双击让路，保持现状（不以动画缩短判定窗）。
- 不新增"点按遮罩"或"轻触高光"反馈。

**触觉**：无。

**降级**：仅 `120ms` 透明度渐变，无位移。

**Compose 实现**：将现有 `TopFade` / `BottomFade`（`160ms` + `slideInVertically { -it/3 }` 约 16dp）统一为：显示 `fadeIn(tween(160, EaseOut)) + slideInVertically(tween(160, EaseOut)) { -offsetPx }`，隐藏 `fadeOut(tween(140, EaseInOut)) + slideOutVertically(tween(140, EaseInOut)) { -offsetPx }`（底部取 `+offsetPx`，`offsetPx = 8.dp.roundToPx()`）。LIVE 标只用 `fadeIn/fadeOut(tween(160/140))`。`reducedMotion` 时仅保留透明度 120ms。状态栏为系统栏，不强行隐藏（现状如此）。

**与现状差异**：统一时长/位移（现状 160ms 入场约 16dp 位移，无区分进出）；其余不变。

---

### 3.6 双击 2× / 双指 1–4× / 放大后拖动（清单 #6）

**触发**：双击（间隔 ≤ `300ms`、距离 ≤ `28dp`）；双指按下（第二指落下即进入捏合，忽略剩余指针直到全部抬起）；`zoom > 1.01` 时的单指拖动。

**效果**
| 动作 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| 双击放大（当前 1×） | 以点按位置为焦点：`targetZoom = 2`，`targetPan = clamp((W/2 − x, H/2 − y), ±maxPan(2))`（沿用现有公式）；从当前 zoom/pan 连续动画到目标；同时隐藏控件（`chromeVisible=false`，140ms 过渡） | `220ms EaseOut`，无过冲 | 点按处内容仍在指下（受边界钳制）；`zoom=2`、`pan` 为钳制后的目标值 |
| 双击还原（当前 >1.01） | `zoom → 1`、`pan → 0` | `220ms EaseOut` | 精确回到 `zoom=1f, pan=Offset.Zero`（不强制恢复控件，保持现状） |
| 双指捏合 | 直接跟手：`zoom = clamp(startZoom × dist / startDist, 1, 4)`；以起始中点内容点为锚：`origin = (startMid − center − startPan) / startZoom`，`pan = mid − center − zoom × origin`，实时钳制到 `±maxPan(zoom)`；不旋转、不淡入淡出；进入捏合即隐藏控件 | 无（直接跟手）；控件隐藏 140ms | `1×–4×` 平滑连续，不跳 |
| 捏合结束 | 若 `zoom ≤ 1.02`：`zoom → 1`、`pan → 0`；否则保持当前缩放与位置。若仍有一指留在屏上：该指忽略直到全部抬起（现有 `ignoreUntilUp`） | 回 1×：`200ms EaseOut`（现状为瞬时归位，改为补间） | 回到精确 1× 或保持放大；松手不抖（全程 Float 值，无取整跳变） |
| 放大后单指拖动 | `pan = clamp(panAtDown + delta, ±maxPan(zoom))`（1:1 跟手，边界处硬限制、不做橡皮筋）；不触发切换/删除/徽标；拖动松手无回弹动画 | 无 | 图片停在边界内，不误触导航 |
| 放大后单击 | 与普通单击一致：切换控件显隐（300ms 判定） | 见 3.5 | 不清除缩放 |
| 缩放边界回弹 | 仅当因边界重算导致 pan 越界，或捏合释放回 1× 时补间回合法值 | `180–200ms EaseOut` | 无过冲 |
| 打断 | 缩放动画（220ms）期间新手势按下：取消动画，以当前 zoom/pan 为起点接管（捏合/双击/拖动均从当前值连续） | — | 不跳回起点 |

**触觉**：无（缩放是连续操作，震动会干扰）。

**降级**：双击缩放直接跳到目标值（无 220ms）；捏合/放大拖动保持 1:1；捏合释放回 1× 立即复位；其余不变。

**Compose 实现**
- 现有 `toggleZoom()` 的 `animate(0f, 1f, tween(220, easing = EaseOut))` 保持；把 `scope.launch { animate ... }` 的 `Job` 保存下来，在 `pointerInput` 的 down / 双指落下时 `cancel()`，并以当前 `ui.zoom/ui.pan` 作为新动画起点（现有 pinch 已用当前值）。
- 捏合结束分支（现有 `if (ui.zoom <= 1.02f) { ui.zoom = 1f; ui.pan = Offset.Zero; ui.chromeVisible = true }`）改为启动 200ms `EaseOut` 动画（`reducedMotion` 时直接赋值），动画完成（或被新手势打断）后再恢复单指手势；`ignoreUntilUp` 逻辑保持。
- 双击缩放中心与 `maxPan` 公式保持不动（用户故事与单测依赖）。
- 缩放态下 `intent` 清空、不进入 `axis==1/2` 分支（现有已处理）。

**与现状差异**：新增捏合归位 200ms 补间（现状瞬跳）、缩放动画可被新手势从当前值接管、显式降级。阈值、缩放范围、边界公式不变。

---

### 3.7 长按 LIVE 原地播放（清单 #7）

**触发**：单指按住 **LIVE（Motion Photo）** 照片 `460ms`（现有口径，从按下起算），期间未移动 > `8dp`、无第二指、未放大（`zoom ≤ 1.01`）。非 LIVE 照片长按无任何反馈。

**效果**
| 阶段 | 属性与参数 | 时长 / 缓动 | 结束状态 |
|---|---|---|---|
| 等待 | 无任何视觉变化、无进度环、无提示、无触觉（LIVE 小标保持现有显示规则） | `460ms` | 计时结束开始准备播放 |
| 进入播放 | 静态图保持原位可见；后台 `MotionPhotoExtractor.extractVideo` + `VideoView prepare`；第一帧就绪后在**与静态图完全相同的 fit 矩形、同一 `graphicsLayer` 变换层**内显示视频层，`alpha 0→1` | `120ms EaseInOut`（就绪后起算） | 视频层覆盖静态层、同位置同尺寸，无黑帧、无位移、无缩放闪跳；未就绪前松手/取消：直接释放，无任何过渡 |
| 播放中 | 原位同尺寸循环播放（现有 `VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING` + 同一 fit 矩形）；控件保持当前显隐状态；不接管/不遮挡其他 UI；松手即停 | — | 连续播放直到松手或失败 |
| 松手 / 取消 | 视频层 `alpha 1→0`；随后停止并释放（`stopPlayback` / 移出组合）；静态图始终在下层未移动 | `100ms EaseInOut` | 回到静态图，无跳变；不触发切换/删除/单击（本次手势被长按消费） |
| 失败/不可用 | 保持静态图，无 toast、无错误图标、不崩溃 | — | 与原状一致 |

**触觉**：无（不加，避免多一种未知反馈；如需可后续评估）。

**降级**：淡入淡出改为 `80ms`（或不淡入直接切换），仍同框同尺寸；不取消播放（用户主动触发的动态内容）。

**Compose 实现**
- 现有 `tracker.begin(scope, 460L) { if (ui.zoom <= 1.01f) ui.livePlaying = true }` 与 `LivePhotoPlayback` 组合位置（`ViewerScreen.kt:325–333` 同一 `graphicsLayer` 内）已满足"同位置同尺寸"，不要挪出该层。
- 给 `LivePhotoPlayback` 外层加 `var shown by remember(photo.id) { mutableStateOf(false) }`，`LaunchedEffect(Unit) { withFrameNanos { }; shown = true }`（或在 `onPrepared` 首帧）驱动 `Modifier.graphicsLayer { alpha = animate ... }`（`Animatable` 0→1 `120ms`）；松手时先动画到 0 再 `ui.livePlaying=false`（用 `try/finally` 保证释放）。注意现有 `DisposableEffect` 在 dispose 时停止播放，可将"淡出后置 false"放在协程中完成。
- 移动取消阈值与双指取消保持现有逻辑（`tracker.cancel()`）。

**与现状差异**：现状一旦 `livePlaying=true` 立即插入 `AndroidView`（prepare 期间可能黑帧/突然出现）；新增"就绪后 120ms 淡入、松手 100ms 淡出"，其余（460ms、同矩形、释放）不变。

---

### 3.8 图片加载与切换（清单 #8）

**触发**：首次显示照片、切换照片（上下滑/待删除后下一张/下一组/撤销）、HDR 解码失败降级。

**效果**
- **底色恒黑**：所有图片容器背景 `#000`；任何时刻不出现白屏、灰底、默认占位图、错误图标。
- **缓存命中 / 预取命中**：首帧即可用 → **直接以 `alpha = 1` 呈现，不做淡入**（避免快速连滑反复闪黑）。预取策略沿用现状（后续最多 3 张，HDR 限 1–2 张）。
- **首次加载 / 未命中**：保持黑底；解码就绪后 `alpha 0→1`，`160ms EaseOut`（无缩放、无模糊、无 shimmer）。入场位移由 3.2 的 260ms 入场独立负责，两者可叠加（先到位/透明随解码完成补齐）。
- **快速切换**：解码结果按 `photo.id` 键控，过期任务丢弃（现有 Coil 请求与 `remember(photo.id)` 已做到）；上一张未完成解码时直接取消/忽略，不闪回旧图。
- **HDR**：正常路径直接渲染（现有 `PhotoHdrDecoder`）；解码失败 → 切换 Coil SDR，保持黑底，SDR 就绪后 `160ms` 淡入；不提示、不崩溃、不黑屏卡死。SDR 未就绪期间保持黑底（不显示半张旧图）。
- **待删除后下一张 / 撤销恢复**：分别走 enter-next（260ms）与 restore-in（200ms），图片就绪即叠加透明度规则。

**触觉**：无。

**降级**：淡入改 `120ms` 或直接就位（透明度类动效无位移，保留 120ms 淡入可接受）。

**Compose 实现**（`Base.kt: PhotoImageView`）
- `AsyncImage` 设 `crossfade(false)`；用 `onState` 记录 `Loading→Success` 时触发一次 `160ms` 淡入；若进入组合时已是 `Success`（内存缓存命中，或 `remember` 后立即成功），直接 `alpha=1`。可简单实现为：`var appeared by remember(photo.id) { mutableStateOf(false) }`、`var alpha by animateFloatAsState(if (appeared || cached) 1f else 0f, tween(160, EaseOut))`——注意别在每次重组都重放；以 `photo.id` 为 key。
- HDR 分支：`Image(bitmap, modifier.alpha(...))` 同理；`hdrFailed` 置位切 Coil 时不要重置可见性导致二次淡入闪动（保持黑底直到 SDR 成功，再走一次 160ms）。
- 不新增依赖（Coil 已在用）。

**与现状差异**：现状 `AsyncImage` 默认无淡入（首帧就绪即显示）；新增"未命中淡入 160ms、命中不淡入"的规则，并明确不显示任何占位/错误态。

---

### 3.9 触觉反馈（清单 #9）

见 **§2.4 触觉表**（标记待删 / 撤销 / 确认删除 / 完成一组；其余不加）。实现要点：
- `val view = LocalView.current` 在 `ViewerContent` / 按钮回调处获取，`runCatching { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }`。`minSdk 30`，`CONFIRM`、`CLOCK_TICK` 均可用。
- 在 `pointerInput` 协程闭包内使用：先 `val hapticView = LocalView.current` 再进入 `pointerInput`（Compose 闭包中直接读也可以，但提前捕获更稳妥）。
- 标记触觉与飞出动画同一帧（`haptic.performHapticFeedback` 后立即启动动画/提交，不等到 220ms 结束）。
- 确认删除：在二次确认弹层确认按钮 `onClick` 里、调 `createTrashRequest` 前触发一次；系统确认框的触觉由系统负责，不重复。
- 兼容：不带 `FLAG_IGNORE_GLOBAL_SETTING`；不直接调 `Vibrator`；若设备无触觉马达 → 静默无效果。

---

### 3.10 其他基础微交互（清单 #10）

| 交互 | 触发 | 效果 | 时长 / 缓动 | 结束状态 / 备注 |
|---|---|---|---|---|
| 按压反馈（全局） | 按下可点控件（`:active`/`pressed` 状态） | 图标按钮（48dp）/ tab / 「流」/ toast 撤销：`scale 1→0.94`；主按钮（下一组/确认）：`scale 1→0.97`；组卡片/待删除缩略图：`scale 1→0.985`；设置/文件夹行：底色 `#111→#19191B`；不使用 Material ripple 水波纹 | 按下 `90ms EaseOut`；抬起 `140ms EaseOut` | 点击触发时机不变（抬起时）；不改变布局尺寸 |
| 「流」换组（仅漫游） | 点击顶栏「流」（48dp 命中区，现有 `onRefreshRoving`） | 按下同图标按钮按压态；点击同步执行 `vm.skipToNextGroup()`；无总结页、无 loading、无旋转/闪白；新组首图按 `NEXT_GROUP_IN` 淡入上浮 | 入场 `180ms EaseOut` | 拾忆模式下「流」不可点，无按压态；连续点击按现有 VM 语义（异步推进下一组），不加动画锁 |
| 漫游｜拾忆 tab | 点击 tab | 顶栏位置/尺寸/元素完全不动（居中误差 ≤1px，PRD US6c）；仅选中胶囊底色 `#111 ↔ #FFF` 与文字色 `#B8B8BD ↔ #090909` 过渡（`animateColorAsState`），**不做滑动指示块、不缩放顶栏**；下方内容区交叉淡化：旧内容本帧移出，新内容 `alpha 0→1` | 颜色 `140ms EaseOut`；内容 `150ms EaseInOut` | 漫游照片状态/拾忆滚动位置保持（现有逻辑）；无位移、无横向滑动 |
| 设置 / 拾忆组 / 待删除区 等全屏页面 | 进入 / 返回 | 进入：`alpha 0→1`、`translationY 8dp→0`；返回：`alpha 1→0`（无位移） | 进入 `180ms EaseOut`；返回 `120ms EaseIn` | 不采用整页横滑/共享元素；系统返回手势不拦截（拾忆页返回桌面行为不变） |
| 信息蒙层 / 二次确认弹层 | 打开 / 关闭 | 遮罩 `alpha 0→0.66`；面板从底部整体上移 `100%H→0`（自身高度） | 进：遮罩 200ms `EaseOut`，面板 260ms `EaseOut`；出：180ms `EaseIn` 反向 | 无弹性、无过冲；`Back`/点遮罩正常关闭；系统确认框交系统 |
| 引导蒙层 | 首次/设置重播出现；点击或 3s 自动收起 | 仅 `alpha 0→1 / 1→0`，无缩放/位移 | 进 200ms `EaseOut`；出 160ms `EaseIn` | 3s 自动收起时长不变 |
| 分组卡片进入拾忆组 | 点击组卡片 | 同全屏页面进入（可复用） | 180ms | 顶栏保持共用，组内返回同一顶栏（现有） |
| 列表项（拾忆组卡片）点击 | 点击 | 仅按压缩放 0.985；进入组时按页面过渡 | 90/140ms | 不加封面缩放 hover（移动端无 hover） |
| 不引入 | — | 不做：骨架屏/微光、下拉刷新、数字滚动、页面横滑、共享元素转场、更多震动反馈、任何常驻提示 | — | 保持极简黑底 |

**触觉**：除 3.9 四类外均无。

**降级**：所有页面/弹层/tab 内容过渡改为 120ms 纯淡入淡出；按压缩放保留；顶栏固定逻辑不变。

---

### 3.11 无障碍与降级（清单 #11）

1. **减少动态效果**：按 §2.5 全表显式分支；`Motion.kt` 提供 `rememberReducedMotion()` 与 `motionSpec(normal, reduced)` 辅助；阈值、3000ms 撤销、460ms 长按、300ms 双击窗、24dp 边缘避让全部不变。
2. **触觉可关**：依赖系统触感开关（`performHapticFeedback` 默认行为）；开启"减少动态效果"不影响触觉（两者独立）。用户若关闭系统触感则全部静默，无功能损失。
3. **TalkBack / 焦点**
   - 不把动画作为唯一反馈：标记后 toast 有文本、角标计数变化有 `contentDescription = "待删除区，N 张"`（现有）、总结页数字为静态文本。
   - toast 增加 `Modifier.semantics { liveRegion = LiveRegionMode.Polite }`（现有 `ToastBar` 无 liveRegion，补上）；`撤销` 按钮保持 48dp 可达、可聚焦。
   - 单击隐藏控件后，控件经 `AnimatedVisibility` 移出语义树；若焦点原本在其中，需要把焦点交还照片区域（照片根节点保持 `focusable` 或 `semantics` 描述存在，现有根 `Box` 已有 `contentDescription` 与自定义操作）。隐藏状态下 TalkBack 仍能读到照片描述并执行"标记待删除"。
   - 照片切换/删除飞出后，根节点 `contentDescription` 随 `photo.id` 更新，TalkBack 焦点保持在照片区域；不因入场动画延迟可聚焦。
   - 信息蒙层、路径按钮、设置等不改造语义；弹层打开后焦点进入弹层、关闭后回到触发按钮（Material `ModalBottomSheet`/自定义 `Dialog` 或无焦点劫持时手动 `focusRequester` 按需处理，视当前实现）。
   - 所有点击区 ≥ 48dp 保持不变；按压态只是视觉增强，不替代可点击语义。
4. **可点性**：动画不阻塞点击（入场中可点、连续滑可用）；飞出 220ms 屏蔽是既有的防误触语义，不改变可点区域。

---

## 4. 状态机边界与手势竞争（实现核对表）

| 条件 | 行为 | 来源/备注 |
|---|---|---|
| 起点在左右 `24dp` 边缘内 | 不进入任何浏览手势、不消费事件（留给系统返回） | 现有逻辑，保持 |
| 位移 ≤ `8dp` | 不锁定轴、不进入拖动；移动 >8dp 取消长按计时 | 现有，保持 |
| 两指及以上 | 立即取消拖动/长按/单击判定，进入捏合；抬起至 <2 指后忽略剩余单指直到全部抬起 | 现有，保持（捏合归位改 200ms 补间） |
| `zoom > 1.01` 时单指按下 | 只平移；单击显隐；双击还原；不进入切换/删除；不显示方向徽标 | 现有，保持 |
| LIVE 长按触发后 | 本次手势被消费直到松手；松手只结束播放，不触发单击/切换/删除 | 现有，保持（加淡出） |
| `isFlying = true`（飞出 220ms / 降级 100ms） | 照片层新手势被 drain（丢弃），顶栏与撤销可点；结束或异常后立即恢复 | 现有 `awaitUsableDown`，保持 |
| 正在回位/入场/缩放补间动画 | 新手势可立即打断：取消动画、从当前视觉值接管（不排队） | 本规范新增（现状：回位动画无取消、捏合瞬跳） |
| 总结页展示中 | 仅「下一组」、撤销 toast 可点；底层浏览手势不可用；一次点击只切一组 | 现有，保持 |
| 信息蒙层/引导/确认弹层打开 | 底层手势不可用；仅弹层与关闭操作 | 现有，保持 |
| 待删除区/设置/拾忆组内 | 同一套卡片手势与待删除规则；非漫游不触发总结、「流」不换组；系统返回按现有行为 | PRD 3.6，保持 |
| 组内首/尾边界 | 组首下滑：橡皮筋 24dp + 回位；漫游组尾上滑：总结页；拾忆无下一张：边界回位（有循环则沿用循环） | 本规范明确 |

---

## 5. 开发交接

### 5.1 建议新增 `Motion.kt`（单文件，约 60–70 行，无新依赖）

```kotlin
package com.randomphoto.app.ui
import android.content.ContentResolver
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

object Motion {
    val EaseOut = CubicBezierEasing(0.2f, 0.72f, 0.25f, 1f)
    val EaseInOut = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    val EaseFly = CubicBezierEasing(0.22f, 0.56f, 0.35f, 1f)
    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    const val PRESS_IN = 90; const val PRESS_OUT = 140
    const val FLY = 220; const val ZOOM = 220; const val SNAP = 260
    const val REBOUND = 200; const val ENTER = 260; const val RESTORE = 200
    const val TOAST_IN = 180; const val TOAST_OUT = 140
    const val CHROME_IN = 160; const val CHROME_OUT = 140
    const val NEXT_GROUP_IN = 180; const val LIVE_IN = 120; const val LIVE_OUT = 100
}

/** 读取系统"移除动画"/动画时长缩放 0；为 true 时自绘动画只保留淡入淡出或直接就位。 */
@Composable fun rememberReducedMotion(): Boolean {
    val cr = LocalContext.current.contentResolver
    return remember(cr) { runCatching { Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
}

/** 与现有代码一致的触觉入口：不带 FLAG_IGNORE_GLOBAL_SETTING，跟随系统触感开关。 */
fun View.tick(constant: Int) { runCatching { performHapticFeedback(constant) } }
fun View.confirmTick() = tick(HapticFeedbackConstants.CONFIRM)
fun View.lightTick() = tick(HapticFeedbackConstants.CLOCK_TICK)

/** 统一按压态：按下 90ms 缩到 pressedScale，抬起 140ms 回 1；不改布局尺寸。 */
fun Modifier.pressScale(source: InteractionSource, pressedScale: Float = 0.94f): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, tween(if (pressed) Motion.PRESS_IN else Motion.PRESS_OUT, easing = Motion.EaseOut), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}
```

接入方式（就地小改，不重构）：
- `RoundIconButton` / `PrimaryButton` / `SecondaryButton`：内部建 `MutableInteractionSource`，`clickable(interactionSource = interaction, indication = null, onClick = onClick)`，外层 `.pressScale(interaction, 0.94f / 0.97f)`。设置行/组卡片用背景色 press 或 `pressScale(..., 0.985f)`。
- `ViewerScreen.kt` 顶部现有 `EaseOut` / `EaseFly` 可指向 `Motion.EaseOut` / `Motion.EaseFly`（或保留，只要值一致）。
- `ViewerContent` 取 `val view = LocalView.current`、`val reduced = rememberReducedMotion()`，传入各手势分支。
- 所有 `tween(...)` 的 easing 按 §2 表格替换。

### 5.2 建议实施顺序（低风险先行，每步可独立回归）

| 批次 | 内容 | 文件 | 风险 |
|---|---|---|---|
| P0-1 | 按压态（`pressScale`）接入全部按钮/卡片/行；禁用 ripple 保持干净 | `Motion.kt`（新）、`Base.kt`、`ViewerScreen.kt`、`Screens.kt` | 低 |
| P0-2 | 触觉四事件（标记 / 撤销 / 确认删除 / 完成一组） | `ViewerScreen.kt`、`Screens.kt`、`AppViewModel` 不改 | 低 |
| P0-3 | toast 进出场 + 连续标记原地更新 + 撤销 restore-in 200ms | `Base.kt`、`ViewerScreen.kt` | 低 |
| P0-4 | 总结页淡入 + 下一组首图 180ms 入场（≤200ms 复测） | `ViewerScreen.kt` | 低 |
| P0-5 | 控件显隐统一 140/160ms + 8dp；LIVE 标仅淡入淡出 | `ViewerScreen.kt` | 低 |
| P0-6 | 捏合归位 200ms；缩放动画可打断；图片未命中淡入 160ms / 命中不淡入；HDR 降级淡入 | `ViewerScreen.kt`、`Base.kt` | 中 |
| P0-7 | LIVE 就绪后 120ms 淡入 / 松手 100ms 淡出（先淡出再释放） | `Base.kt`、`ViewerScreen.kt` | 中 |
| P1-1 | 横向：倾斜 6°/W（≤8°）、飞出 8°/0.15 alpha、回位可打断 | `ViewerScreen.kt` | 中 |
| P1-2 | 纵向：入场 enter-next/prev 260ms、组首橡皮筋 24dp、快速连滑打断 | `ViewerScreen.kt`、`AppViewModel.kt`（仅暴露边界只读状态） | 中 |
| P1-3 | 全局 `reducedMotion` 分支（按 §2.5 表逐项核对） | 全部 UI 文件 | 中 |
| P1-4 | tab「漫游｜拾忆」颜色过渡 140ms + 内容交叉淡化 150ms；页面 180/120ms 淡入；弹层 260/180ms；「流」换组入场 180ms | `Screens.kt`、`ViewerScreen.kt`、`Base.kt` | 中 |

> 每批完成后跑 `./gradlew testDebugUnitTest assembleDebug`，44 项单测不得回归；纯参数/动画改动不新增单测，用真机走查验收（见 §5.4）。

### 5.3 需保持的现有单测/逻辑边界

- `Rules.kt` / `AppViewModel.kt` 的阈值、速度判定、撤销目标替换、总结统计口径、下一组预计算、`isFlying` 守卫（`gestureDownAction` / `awaitUsableDown`）不改。
- `AppViewModel` 仅在 P1-2 需要读"是否有上一张/是否组尾"时可加只读 State（或在 `ViewerContent` 用 `upcoming` / 现有 group 信息推导），不要把阻尼/动画状态放进 VM。
- 不把动画状态存进 DataStore，不影响进程恢复与组会话持久化。

### 5.4 真机走查建议（Android 17 设备）

**准备**
- 开发者选项：动画时长缩放先在 `1x` 走查主路径，再切 `0x`（等价"移除动画"）逐项对照 §2.5 降级表；再试 `0.5x` 观察是否仍协调。
- 系统设置：触感反馈开/关各走一遍 §2.4 四事件；开启 TalkBack 走一遍主流程。
- 录屏：`adb shell screenrecord --bit-rate 8000000 --time-limit 60 /sdcard/motion.mp4`（或 120/240fps 慢动作拍摄），逐帧看飞出/入场/缩放曲线是否过冲。
- 性能：`adb shell dumpsys gfxinfo com.randomphoto.app framestats`，确认 jank 帧未回归（基线：现代 jank 0%）；切组时间可看 logcat `FlowPerf`（`summary_click` → `first_frame_next_group`，既有日志）。
- 准备：≥10 张一组（含 1 张 LIVE、1 张 HDR、横竖图混合、含 1 张超长图可选）、1 万张相册抽样。

**走查场景（每条对验收清单勾选）**
1. 左右慢拖 10% / 20% / 22%+ 松手：跟手、倾斜、徽标透明度、过阈值飞出、未过回弹；从 24dp 边缘起手不触发；飞出 220ms 内连点不误触下一张。
2. 快速轻甩（位移 <22% 但速度快）：确认仍按既有 0.55 px/ms 语义提交。
3. 上下快滑 5 连：固定顺序、无粘滞、入场期间下一滑立即响应；首张下滑橡皮筋与回位；末张上滑进总结。
4. 总结页出现节奏（无弹跳/无数字滚动）；点「下一组」秒表/日志 ≤200ms、无 loading；连点只进一组。
5. 连续标记 2–3 张：toast 不重播、计数/撤销目标正确；撤销恢复回原位；最后一张标记进总结后撤销回原张；3s 超时后不可撤销。
6. 单击隐藏/显示控件；隐藏下完成上下切、左右删、双击缩放、长按 LIVE；双击放大控件自动隐藏。
7. 双击以点按处为中心 2×；双指 1–4×、边缘拖动钳制；捏合到 1× 松手 200ms 归位；放大后单指拖动不触发切换/删除；快速连点双击不抖。
8. LIVE 长按 460ms 原位同尺寸播放、无黑帧/跳动；松手 100ms 回静态；非 LIVE 长按无反应；移动 8dp/第二指取消计时。
9. 快速连滑 20 张（跨组）：无白闪、无闪黑回退；HDR 照片与其他照片混刷不崩不闪。
10. 顶栏 tab 漫游↔拾忆：顶栏 bounds 不变（uiautomator 比对可复用上次脚本），内容交叉淡化，无横向滑动；「流」换组无 loading；各按钮按压态与触感；弹层/页面过渡统一。
11. 减少动态效果 + 触感关闭：全流程功能可完成，无位移飞行动画、无震动；TalkBack 全流程焦点不丢、撤销可操作、状态可朗读。

---

## 6. 可交互原型说明（`liu-motion-v1.html`）

- 自包含单文件，无外部资源；视觉沿用 UI v1.3（纯黑底 `#000`、`#111` 控件、`#FF625B` 删除信号、居中「漫游｜拾忆」共用顶栏、48dp 点击区）。
- 覆盖核心项 **1 / 2 / 3 / 4 / 6 / 7 / 9**，并演示 5（单击显隐）、10（顶栏固定、tab 内容交叉淡化、「流」换组、按压态）、11（减少动态效果与触觉开关）。
- 右侧面板：开关（减少动态效果 / 触觉反馈）、重置、跳到总结页、覆盖项参数速查、实时读数（拖动位移、进度 p、阈值、缩放）与事件日志（含触觉模拟标注）。
- 操作：手机舞台内左右拖 / 上下拖 / 单击 / 双击 / 双指捏合（触摸屏；桌面可按住 `⌘`/`Ctrl` 滚轮缩放替代）/ 长按 LIVE 照片 460ms / 点「撤销」/ 点「下一组」/ 点「流」/ 切换 tab。
- 与真机差异：触觉为界面标注 + `navigator.vibrate`（若支持）模拟；LIVE 用同矩形内轻动效模拟视频层；图片为程序生成的示意画面；相册/数据库/真实解码不模拟。

---

## 7. 待确认项（请 PM / UI 评审回复）

1. **触感"可关"口径**：本轮按"跟随系统触感开关"实现，不加 App 内设置项（避免新增设置行与界面）。若要求在设置里加独立开关，请确认——那属于新增设置项，需要 UI/PRD 同步。
2. **上下张入场沿用 UI v1.3 的 `14%H / 260ms`**；横向拖拽倾斜从现有 `2.2°/W` 调为 `6°/W`（阈值处约 1.3°，飞出终角 8°）。视觉幅度请 UI 确认；如需更克制可整体降为 `4°/W`、终角 6°，其余不变。
3. **不加触觉的场合**：上下切换、缩放、阈值跨过、长按 LIVE、tab 切换、完成后的「下一组」均不震；仅"标记待删 / 撤销 / 确认删除 / 完成一组"四类。是否符合"克制 + 避免过度震动"的产品判断？
4. **总结数字不做滚动/弹跳**，撤销后「待删除」直接更新。符合"轻淡入不弹跳"。
5. **减少动态效果下的手势**：手指直接控制的跟手位移/缩放保留 1:1，只取消松手后的自动飞出/入场/吸附位移并缩短为淡入淡出。若希望更严格（连拖动跟手也降为透明度反馈），请告知。
6. **信息蒙层/确认弹层/全屏页面过渡** 目前为建议统一方案（260/180ms 弹层、180/120ms 页面），如 UI 已有既定过渡请以 UI 为准并回填本表。
