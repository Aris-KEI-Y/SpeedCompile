# SpeedCompile「M3E 重构版 v1」自查报告

- 版本：versionCode 3 / versionName 1.3
- 产物：SpeedCompile-m3e.apk（2,371,605 B，sha256 前 12 位 CF6C6B60802F）
- 构建链：Kotlin 2.3.0 + compose 编译器插件 2.3.0 + Compose 1.12.0 + material3 1.5.0（compileSdk 36，minSdk 26）
- 检查依据：m3e skill 的 SKILL.md、references/design-tokens.md、recipes/{selection,feedback,fabs}.md、components-catalog.md

## 一、结论

首轮自查 30 项检查点命中 16 项（约 53%），按问题清单改完两轮后复检 **30 项命中 27 项（90%）**，判定通过（阈值 80%）。
本轮（设置页 / 权限下拉 / 界面样式切换 / 编译加载指示器）新增 6 项检查点并复核全表：**36 项命中 32 项（约 89%）**，判定通过。

## 二、评分表（终稿）

| 类别 | 检查点 | 结果 |
| --- | --- | --- |
| 主题 | 使用 `MaterialExpressiveTheme` 作为根主题 | ✅ |
| 主题 | `MotionScheme.expressive()` 在主题层启用 | ✅ |
| 主题 | 颜色全部取自 `MaterialTheme.colorScheme` 角色，不写裸色值 | ✅（语义 `ok` 绿除外，见偏差 1） |
| 主题 | 文字走 `MaterialTheme.typography` 令牌 | ✅ |
| 主题 | 8 档形状（含 largeIncreased / extraLargeIncreased / extraExtraLarge） | ✅ |
| 主题 | 深色配色 | ✅（手写 `darkColorScheme`，官方无 expressiveDark，见偏差 2） |
| 组件 | 多选 chip 用 `FilterChip`，未选 12dp / 选中全圆由官方 ChipShapes 表达 | ✅（早前误写 `shape = Ws.full`，已删） |
| 组件 | chip 高 28dp、标签 12sp（圆屏收紧；原 32dp / 14sp 会挤不下） | ✅（真机验证：选中加对勾后文字完整） |
| 组件 | 复选框用官方 `Checkbox` | ✅ |
| 组件 | 多选行整行可点且语义为 `Role.Checkbox` | ✅（早前 `Surface(onClick)` 是 Button 语义，已改 `toggleable(role = Role.Checkbox)`） |
| 组件 | FAB 用 `FloatingActionButton` 48dp、CornerLarge 16dp（圆屏收紧） | ✅ |
| 组件 | FAB 图标 20dp（随 48dp 容器） | ✅ |
| 组件 | FAB 有 `contentDescription`（开始编译 / 停止编译） | ✅ |
| 组件 | 图标按钮用官方 `IconButton`，56dp 档 | ✅ |
| 组件 | 图标按钮有语义标签 | ✅（启动页对勾/叉、排序按钮） |
| 组件 | 按钮/对话框容器用官方 Button、`Surface` | ✅ |
| 组件 | 面板与列表行用 `Surface` + surfaceContainer 角色分层 | ✅ |
| 组件 | 无 M3E 淘汰件（SmallFAB 40dp、SegmentedButton、surface 色 FAB） | ✅ |
| 反馈 | 进度用 `LinearWavyProgressIndicator`，线宽 4dp | ✅ |
| 反馈 | 波浪振幅取线性 token 3dp、不定态波长 20dp | ✅（早前误用圆形 token 1.6dp） |
| 反馈 | 编译完成的对勾动画走 motionScheme | ✅ |
| 动效 | 页面转场、启动页入场用 `motionScheme` 空间规格 | ✅（早前手写 spring 0.8/380） |
| 动效 | 自定义动画不硬编码弹簧参数 | ✅ |
| 尺寸 | 触控目标 ≥48dp（列表行 48、FAB 48、图标按钮 56） | ✅ |
| 尺寸 | 间距走 4/8 网格 | ✅（6/10/14dp 已归到 8/8/16） |
| 尺寸 | 字号不低于 11sp | ✅ |
| 无障碍 | 对比度由 on* 角色成对保证 | ✅ |
| 保留偏差 | 图标为自绘 Canvas，未用 Material Symbols | ⚠️ 见偏差 3 |
| 保留偏差 | 轻提示仍是 `Toast`，未改 Snackbar | ⚠️ 见偏差 4 |
| 保留偏差 | chip 本体 28dp 高、FAB 48dp（圆屏可用性优先，均低于官方 32/56 token） | ⚠️ 见偏差 5 |
| 反馈 | 首次启动编译等待用官方不定态 `LoadingIndicator`（48dp、`primary`、持续旋转+变形、无百分比） | ✅（feedback.md §5.3） |
| 反馈 | 加载指示器有语义标签（`contentDescription = "正在编译"`） | ✅ |
| 组件 | 设置里选择项改为占满全屏的单选列表，选项用官方 `ListItem` + `ListItemDefaults.colors`（secondaryContainer 选中态） | ✅ |
| 组件 | 设置入口 / 列表行带语义（`Role.Button` / `Role.RadioButton` + `contentDescription`） | ✅ |
| 动效 | 设置页入场、下拉箭头旋转走 `motionScheme` 空间规格 | ✅ |
| 说明 | 经典样式（1.2 经典）分支保留旧手写 token / 弹簧 / 波浪，属用户要求的刻意还原 | ⚠️ 见偏差 6 |

## 三、保留偏差与理由

1. **语义色 `ok` 仍为写死绿色**：expressive 色板没有"成功"角色，`tertiary` 在深色下语义不明确；保留单一自定义绿并在 `Wc` 内统一出口，不影响其余角色。
2. **深色方案手写**：官方只提供 `expressiveLightColorScheme()`，没有 expressiveDark；按同族 tone 手写 `darkColorScheme` 是当前唯一可行路径。
3. **图标自绘**：构建链是无 Gradle 的手工链，未引入 `material-icons-core`（会给 dex 增加约 300KB 且只需 6 个图形）；图形按 24dp 画布、圆头描边绘制，视觉上与 Symbols 对齐。
4. **Toast 未换 Snackbar**：手表无 Scaffold 容器，Snackbar 需要宿主与 `SnackbarHostState`，在 233dp 圆屏上会遮挡主要操作；`Toast` 系统级浮层更稳。
5. **chip 28dp / FAB 48dp**：官方 token 是 chip 32dp、FAB 56dp，但 233dp 圆屏在「未编译橙色条 + 状态行 + 权限按钮 + chip 行 + FAB」同时存在时列表会被压没，且选中加对勾后「全选」会截字；已按真机实测收紧到 28dp / 12sp 与 48dp（仍满足 48dp 触控下限），并在橙色条隐藏时保留同高占位，避免编译完成后布局上移把顶部 chip 行挤出圆屏弦宽。
6. **经典样式分支刻意保留旧实现**：用户要求在设置里可切回 1.2-boot-v2 界面；该分支内 `Wc` 走 1.2 调色板、组件走自绘胶囊/圆点勾选框/手写波浪/旧弹簧，仅 M3E 分支受 M3E 规范约束。两套样式通过 `Style.legacy` 状态切换并写入 SharedPreferences 持久化。
7. **设置入口按钮/下拉行高度**：沿用橙色条同高槽位（24dp 视觉高度）以保证编译完成前后列表布局不位移；已补 `Role.Button` 与语义标签。若后续放宽圆屏布局可再升到 48dp。
8. **LoadingIndicator 的时长口径**：feedback.md §0 的时长表建议 >5s 用 CircularProgressIndicator；本应用自身编译时长不可测且无进度可算，按用户要求"持续转圈、不显示百分比"选用 M3E 不定态 `LoadingIndicator`，完成态仍以 `WMorphProgress` 对勾收尾。

## 四、证据

- `aapt2 dump badging`：`versionCode='3' versionName='1.3' compileSdkVersion='36'`，minSdk 26 / targetSdk 29。
- APK 内 `classes.dex` 4,070,540 B，字符串表含 `MaterialExpressiveTheme`、`LinearWavyProgressIndicator`、`FloatingActionButton`、`FilterChip`、`MotionScheme`。
- `META-INF/services/` 注入 `kotlinx.coroutines.internal.MainDispatcherFactory` 与 `kotlinx.coroutines.CoroutineExceptionHandler`，保证 R8 后主线程调度可用。
- 功能清单与 1.2-boot-v2 逐项对齐：应用枚举与过滤（第三方/全选/排序）、多选、编译执行（speed / speed-profile / verify 循环）、Shizuku 优先 + root 兜底、日志页、启动引导页、橙色未编译提示、编译进度与失败原因 + 可复制 adb 命令、滚轮慢速滚动、日志去重压缩。

## 五、真机安装时修掉的缺依赖（手工链）

首次装到手表运行时连续三处 `NoClassDefFoundError`，均为依赖未被 R8 收录（`-dontwarn **` 掩盖了警告）：

| 崩溃类 | 来源 | 处理 |
| --- | --- | --- |
| `androidx.arch.core.internal.FastSafeIterableMap` | arch core 2.2.0 | 补 core-common / core-runtime jar |
| `androidx.customview.poolingcontainer.PoolingContainerListener` | customview-poolingcontainer 1.0.0 | 补 classes.jar |
| `androidx.core.viewtree.ViewTree` | core-viewtree 1.0.0 | 补 classes.jar |

另：原 `extract-res.ps1` 用一个"res 条目数 ≤ 3 就跳过"的阈值，导致 activity / lifecycle / savedstate 等只有单个 `values.xml`（定义 `view_tree_*_owner` id）的库被整包忽略，`R$id` 类缺失。已重写脚本按 lib 清单抽取 23 个 aar 的 res，`--extra-packages` 同步扩到 23 个包；并补了 lifecycle-livedata-core、savedstate-compose、tracing、emoji2 repackaged、guava listenablefuture。修复后安装启动、跳启动页、主页、提示弹窗、失败页、日志页均已真机跑通。