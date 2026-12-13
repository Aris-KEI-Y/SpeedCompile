# 极速编译 SpeedCompile

一个运行在手表/手机上的小工具：读取已安装应用列表，勾选后通过 **Shizuku** 以 shell 身份执行
`pm compile -m speed <包名>`，对选中应用做 AOT 全量编译优化。

## 功能
- 读取应用列表（默认仅第三方应用，可切换显示系统应用）
- 多选 / 全选 / 清空
- 请求 Shizuku 授权，实时显示授权状态（shell / root）
- 逐个执行 `pm compile -m speed`，日志区显示每个应用的成功/失败与输出
- **停止排队**：运行中按钮变为「停止」，点击后不再派发下一个包，正在编译的那个包会编完才结束
  （`pm compile` 是经 system_server → installd 的一次不可中断调用，应用侧无法真正掐断，只能停队列）
- 圆屏自适应布局（`RoundLinearLayout` 按圆形几何为每行计算可用宽度并居中）

## Shizuku “服务未运行”的真实原因（已解决，2026-12-06）

官方 Shizuku 13.6.0.r1086 装好后本应用依然提示未运行。反编译服务端（APK 内 `classes.dex`）
定位到 `rikka.shizuku.e5.a(int uid, int userId)` 的过滤逻辑：

```java
for (String pkg : packagesForUid(uid)) {
    PackageInfo pi = getPackageInfo(pkg, GET_PERMISSIONS, userId);
    String[] req = pi.requestedPermissions;      // 清单里声明的权限
    if (req == null) continue;                   // ← 没有权限声明的包被静默跳过
    if (contains(req, "moe.shizuku.manager.permission.MANAGER")) ...;
    else if (contains(req, "moe.shizuku.manager.permission.API_V23"))
        ShizukuService.s(binder, pkg, userId, true);   // 才会真正推 binder
}
```

也就是说：**应用清单里必须声明 `moe.shizuku.manager.permission.API_V23`，服务端才会给它投递 binder。**
用 Gradle + AAR 时这条由清单合并自动加入；本项目用 aapt2 手工打包、没有清单合并，所以一直缺，
表现为“服务端日志里有 `Uid xxx starts`，但应用永远 `Initialize Sui: false`”。

另外原清单给 provider 加了 `android:permission="android.permission.INTERACT_ACROSS_USERS_FULL"`，
这会让 shell（uid 2000）调用 provider 时被拒，也一并删掉了。

修复后日志链：`BinderSender: Uid 10669 starts` → `Add 0:com.watch.speedcompile to power save temp whitelist`
→ `ShizukuProvider: binder received` → `Shizuku 已授权（shell）`。

> 排查期间踩的坑：如果用自定义 Provider 子类打日志，**不能先读 `extras.keySet()`**，
> 必须先等 `super.call()` 设好 classLoader，否则 `moe.shizuku.api.BinderContainer` 会
> `ClassNotFoundException`，服务端记 `failed send binder to user app`。

首次启动仍需在手表上点一次 Shizuku 的「允许」对话框（`RequestPermissionActivity`）。

## 历史：早期误判（Whizuku 定制服务端）
设备：OPPO Watch OW W264 / Android 11 / `Whizuku` 13.6.0.r1086（Shizuku 13.6.0 分支）。

- 设备上的 `/data/local/tmp/shizuku_server.dex` 是**被改过的服务端**，反编译可见
  `const-string "com.watch.keepalive.wear.intent.extra.BINDER"`：它把 binder 塞进
  `com.watch.keepalive` 专属的 key，只发给那个保活应用，普通应用永远收不到。
- 已用 APK 自带的 starter（`lib/armeabi-v7a/libshizuku.so`）重开官方服务端：
  `/data/local/tmp/shizuku_starter` → 正常拉起 `shizuku_server`（uid shell）。
- 但官方服务端仍不给第三方应用投递 binder：`BinderSender` 只打印
  `Uid 10669 starts`，本应用的 `ShizukuProvider.call` 一次都没被调用，也没有异常。
- 主动发 `rikka.shizuku.intent.action.REQUEST_BINDER` 请求，被手表框架拦下：
  `SelfStartController: Unable to launch app moe.shizuku.privileged.api from broadcast`。
- 设备无 root（无 `su`）。

结论：这台表的 Shizuku 只服务 `com.watch.keepalive` 定制链路，第三方应用拿不到 binder，
**不是应用自身的问题**。因此提供电脑端兜底方案（见下）。

## 电脑端兜底方案（当前可用）
1. 手表上打开「极速编译」，勾选应用 → 点「执行编译」。
   Shizuku 不可用时，勾选结果会导出到
   `/sdcard/Android/data/com.watch.speedcompile/files/selected.txt`。
2. 电脑上执行：

       pwsh -File compile.ps1

   脚本会自动找到设备、读取该文件并逐个执行 `pm compile -m speed <包名>`。
   也可以直接指定包名：`pwsh -File compile.ps1 com.foo.bar com.baz.qux`
   只看第三方应用列表：`pwsh -File compile.ps1 -List`

3. 验证：`adb shell "dumpsys package dexopt | grep -A3 <包名>"` 看到 `arm: [status=speed]` 即成功。

## 运行前提
- 设备已安装并启动 Shizuku（v11+），本应用获得 Shizuku 授权。
- 首次启动时，OPPO/HeyTap 安全组件（`com.heytap.wearable.security`）会弹出
  「极速编译需要读取应用列表，你是否允许？」→ 选**始终允许**，列表随即加载。
- 若列表为空：点一下「共 0 个」这一行可手动重新读取。

### 关于“读取应用列表”权限（踩坑记录）
这台 OW W264 手表（ColorOS/HeyTap）对应用列表做了系统级拦截，有三个要点：
1. `android.permission.QUERY_ALL_PACKAGES` 声明了也会被忽略（`dumpsys package` 里
   `system apps queryable: false`）。
2. 它额外定义了运行时权限 `com.android.permission.GET_INSTALLED_APPS`（权限组
   `android.permission-group.READ_APPLIST`）。用 `pm grant` 授予后，HeyTap 的
   权限同步会立刻把 `grant=false` 写回并调用 `revokeRuntimePermission`，所以命令行授权无效。
3. 真正生效的是 HeyTap 自己的授权弹框（独立 Activity）。但它在应用**首次查询列表时**
   才弹出，此时查询已返回空；因此本应用在 `onWindowFocusChanged` 里补读（最多 6 次），
   弹框一关就立刻拿到完整列表（实测 308 个包 / 第三方 205 个）。
4. 因此 `targetSdkVersion` 固定为 **29**：Android 11 的包可见性过滤只对 targetSdk ≥ 30 生效，
   降一档可以避开过滤这一层。
5. 重装/升级 APK 会重置 HeyTap 的授权记录，需要重新点一次“始终允许”。

## 目录
- `AndroidManifest.xml` — 清单（含 ShizukuProvider 声明、QUERY_ALL_PACKAGES）
- `src/com/watch/speedcompile/MainActivity.java` — 主界面与编译逻辑
- `src/com/watch/speedcompile/RoundLinearLayout.java` — 圆屏自适应布局
- `build.ps1` — 无 Gradle 一键构建脚本（自动下载工具链）

## 构建
需要 JDK 11+（javac/java 在 PATH）。在本目录执行：

    pwsh -NoProfile -File build.ps1

产物：`SpeedCompile-v1.0.apk`（debug 签名，自用足够）。
工具链在 `D:\android-toolchain`（2026-12-12 从 `%LOCALAPPDATA%\speedcompile-toolchain` 迁出），并已写入用户环境变量 `ANDROID_TOOLCHAIN`；脚本优先读这个变量，读不到就用 `D:\android-toolchain`。换新项目时复制这段路径即可，不必再下载。

注意：D8 必须用 8.5+（脚本已用 r8-8.5.35）；8.2 处理 JDK21+ 编译产物会 NPE。

## 安装
    adb install -r SpeedCompile-v1.0.apk

## 已知限制
- 手表内存小，Shizuku 服务后台可能被回收，导致授权状态丢失；需重新激活 Shizuku。
- `pm compile -m speed` 会增加存储占用，应用升级后编译状态重置。
## v1.1 新增（进度显示 + 按包体排序）

- **进度显示**：顶部计数行在运行中显示"第 n / 总数 个"，结束后恢复"共 N 个"；日志每行前面带 [n/总数]，并附该包 APK 体积，例如 [14/205] ▶ com.heytap.wearable.calculator2  829 KB。
- **编译顺序**：勾选后先读各包 ApplicationInfo.sourceDir 得到 APK 体积，按从小到大排序再逐个 pm compile。体积未知（读不到 sourceDir）的排最前。
- 保留原有"停止排队"逻辑：点停止只结束派发，不打断当前 dex2oat。
- 实测：全选 205 个开跑，35 秒内推进到第 61 个（多数包原本已是 speed，pm compile 直接返回成功），点停止后提示"已停止：成功 61，失败 2，跳过 142"。
- 注意：重装 APK 会重置 HeyTap 的读取应用列表授权，必须手动点一次「始终允许」。
## v1.2 修复（清空按钮无反应）

- 现象：点「清空」后勾选标记仍然留在屏幕上。
- 原因：ListView.clearChoices() 只清空内部的 mCheckStates，不会触发重绘；CheckedTextView 的状态要在 getView 重新绑定后才刷新。
- 修法：clearChoices() 之后补一次 dapter.notifyDataSetChanged()；顺便让「全选」也 notify 一次，保证视图与状态一致。
- 已实测：全选 → 205 行全勾；点清空 → 全部取消，计数行回到「共 205 个」。
## v1.3 新增（自适应跳过 + 表冠滚动）

### 自适应跳过
- 触发条件：勾选数量 >= 已读取应用列表总数的 1/5（实测列表 308 个，即勾选 >= 62 个）。
- 判定：用本轮已完成的包算出"每字节耗时"和平均耗时，若某包**预计耗时 > 平均 × 1.5 且 > 2 秒**，直接跳过不发 pm compile。
- 均值只统计耗时 >= 800 ms 的包。原因：手表上多数包已是 speed，pm compile 几十毫秒就返回；若把这些混进均值，平均会掉到 0.1 秒，导致 205 个里 203 个被判超时而全跳过（v1.3 第一版实测就是这个结果）。
- 实测日志示例：`[203/205] ▶ my.maya.android  161.0 MB`。

### 表冠滚动（OPPO Watch X3 Mini）
- 硬件：`/dev/input/event3` 名为 `oplus_crown`，只上报 `REL_WHEEL`；系统特性 `oplus.wear.support.crown`。OPPO 未公开表冠 SDK（官方开放平台只有 UI Kit / 公共控件包），因此走通用输入通道：
  - `RoundLinearLayout.dispatchGenericMotionEvent` 在视图树最外层截住 `ACTION_SCROLL`，读 `AXIS_VSCROLL / AXIS_SCROLL / AXIS_HSCROLL`，避免被 ListView / ScrollView 按光标位置抢走。
  - 同时兜底 `Activity.dispatchGenericMotionEvent` 与 `dispatchKeyEvent`（DPAD_UP/DOWN、PAGE_UP/DOWN）。
- 路由规则：手指最后按下的是列表 → 表冠滚列表；最后按下的是日志区 → 表冠滚日志。未触摸过时默认作用于列表。
- 每格滚动约 40dp。
- 注：adb 无法模拟表冠（`sendevent` 无权限写 /dev/input/event3，`input roll` 走 trackball 无指针位置），需手动转动验证；首次收到表冠事件会写一条 logcat `crown event received`。
## v1.4 新增（表冠降敏 + 暂缓询问 + 置顶）

### 表冠灵敏度
- 原实现 `step = v * 40dp`；表冠一次拨动会连报很多个事件，乘出来一拨到底。
- 现改为先归一化 `unit = clamp(v, -1, 1)`，再乘固定小步长 `CROWN_STEP_DP = 12f`（≈24px/事件，约半行）。要再钝/再灵敏只改这一个常量。
- 前 10 个表冠事件会把原始 `raw v` 写进 logcat（`crown event #n raw v=...`），可据此精调。

### 自适应跳过改为"暂缓 + 询问"
- 阈值由"预计 > 平均 × 1.5 且 > 2s"放宽到 **> 5s**，避免误伤正常包。
- 超标的包不再直接丢弃，而是记入 held 列表、日志标为「⏭ 暂缓」并继续编下一个。
- 全部编完后弹窗：「其余应用已编完，这 N 个因预计耗时被暂缓」+ 前 5 个包名与体积，
  - 选「重新编译」→ 立刻补编这批（此时不再做自适应跳过）。
  - 选「保持跳过」→ 把这些包加入 `pinnedTop`，列表置顶并加 `[跳过]` 前缀，直到进程退出（不清洗、不写盘）。
- 停止（用户点「停止」）时不会弹这个窗，避免打断。

### 已知限制
- 仍无法中断已在跑的 dex2oat（shell 无 CAP_KILL，`CapEff=0`；`deviceidle tempwhitelist` 需 DUMP 权限，实测被拒）。
## v1.5 修正（实测后两处改动）

- **均值样本改为"所有真干了活的包"**：v1.4 把"比平均慢 1.5 倍"的包排除在样本外，导致样本长期凑不满 2 个、自适应等于没开（实测全选跑完 205 个，抖音 161MB 照旧被硬编 20 分钟）。现在只要单包耗时 ≥800ms 就计入样本，且门槛降为 1 个样本即可开始预测。
- **询问弹窗改成圆屏能放下的版本**：v1.4 把前 5 个包名塞进 message，466×466 圆屏下按钮被挤出屏幕，且 setCancelable(false) 导致应用卡死。现在弹窗只放「共 N 个 / 最大 xxx（体积）/ 合计体积」，完整清单写进日志区与 logcat，按钮简化为「补编」「跳过」。

实测（205 个全选）：成功 184，失败 3，暂缓 18；弹窗正常显示，点「跳过」后 18 个包被置顶且带 `[跳过]` 前缀，重开应用后恢复原顺序。
## v1.6

- 表冠步长 `CROWN_STEP_DP` 12f → **6f**（≈12px/事件，约 1/4 行）。仍嫌快就继续往 4f/3f 调，嫌慢就往 8f 调。
## v1.7 自适应跳过改为「先判断、再决定」

原来的判定要等"本轮已编过至少 1 个 ≥800ms 的包"才有基准，机器上多数包已是 speed 时一个样本都产生不了，自适应等于没开。现在改成开跑前先做预检：

1. **一次性读状态**：`dumpsys package dexopt` 拿全设备 `包 -> speed/speed-profile/verify/quicken`（301 条，约 4s），已是 speed / speed-profile 的包直接标"已优化，跳过"，不再参与预估，也不会因为体积大被误判。
2. **调试版直接排除**：`ApplicationInfo.FLAG_DEBUGGABLE` 的包 ART 会强制 quicken，标「调试版，无法优化，跳过」（本机 9 个）。
3. **体积预估**：`est = 800ms + 每MB耗时 × 体积`。有样本用本轮实测的字节耗时，没样本用机型基准 **0.13 秒/MB**（4×A55 1.71GHz 实测 45MB≈5.4s、96MB≈15.8s 拟合）。
4. **阈值固定 10 秒**：`est > 10000ms` 的直接 **不调用 pm compile**，压进暂缓列表，全部走完后弹窗询问（补编 / 跳过→置顶）。

实测（205 个全选，先把 96MB 的哔哩哔哩和 45MB 的讯飞降回 verify 做样本）：

- 读状态 301 条、全程 10 秒左右跑完
- 讯飞 45MB：预估 6.6s → 真编，2.3s 完成，状态变 speed
- 哔哩哔哩 96.2MB：预估 13.3s → 暂缓，**未编译**，跑完仍是 verify（证明确实一次命令都没发）
- 抖音 161MB：预估 21.8s → 暂缓，不再出现 20 分钟死等
- 9 个调试版包全部标「调试版，无法优化」跳过
- 结果：成功 2、失败 3、暂缓 2；弹窗「补编这 2 个包？」正常显示，点「跳过」后两个包置顶并带 `[跳过]` 前缀

注：v1.6 的「点停止立即中止当前包」那次改动**没有并入**本版，停止仍是"当前包编完才停"。
## v1.8 表冠触感

- 走最省事的路径：`listView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)`，**不需要 VIBRATE 权限**，跟随系统「触感反馈」开关（本机 `haptic_feedback_enabled=1`）。
- 不是每个表冠事件都振，而是**累计滚过约一行（66px）才"咔哒"一次**，另有 45ms 最小间隔节流，避免连发改成"嗡嗡"。
- 只有控制**应用列表**时才振；滚日志区不振（日志内容是阅读，不需要棘轮感）。
- 手感调整点：`CROWN_HAPTIC_PX`（越大越稀）、`CROWN_STEP_DP`（决定滚多快）。想换个力度可以改成 `TEXT_HANDLE_MOVE`（更轻）或换 Vibrator one-shot（需加 VIBRATE 权限）。
## v1.9 表冠触感改轻（换成 Vibrator 自己定幅度）

`performHapticFeedback` 那条路只能换"类别"，力度是 OPPO 固件写死的（`dumpsys vibrator` 里是 `OppoVoltageNativeOneShot mEffectStrength=2`），实测 `CLOCK_TICK` 偏重、改类别也没法真正调轻。于是按"最可控的方法"改：

- 清单加 `android.permission.VIBRATE`（普通权限，装机即授予，实测 `granted=true`）
- 列表滚过约一行（66px）、且距上次 ≥45ms 时，调 `VibrationEffect.createOneShot(CROWN_HAPTIC_MS, CROWN_HAPTIC_AMP)`
- 当前参数：**10ms / 幅度 45（0-255）**，比原来的触感类别明显轻
- 仍尊重系统「触感反馈」开关：读 `Settings.System.HAPTIC_FEEDBACK_ENABLED`，关掉就不振
- 调手感只需改两个常量：`CROWN_HAPTIC_MS`（时长）、`CROWN_HAPTIC_AMP`（幅度）；嫌轻往 60~80 加，嫌重往 25~30 减
- 滚日志区不振
## v2.0

- 表冠滚动步长 `CROWN_STEP_DP` 6f → **9f**（≈18px/事件，约 1/4~1/3 行），比"一拨到底"的早期版本慢得多，但比 6f 明显跟手。
- 触感阈值不变（每 66px 一次）；这里要跟着变的话把 `CROWN_HAPTIC_PX` 一起调。
## v2.1 表冠惯性

- 转表冠时仍然逐事件跟随（9dp/事件），**松手后再滑一段**：停止转动 90ms 后按当前速度起飞，每 16ms 衰减一次（`CROWN_FLING_DECAY=0.88`），速度 <1px 收住。
- 惯性速度 = 逐事件速度换算到每 16ms，上限为单步的 6 倍，防止甩飞。
- 手指一按屏幕（任何视图）立刻 `stopCrownFling()`，不会刹不住。
- 触感跟着惯性一起响：滑过行距照样"咔哒"。
- 调手感：`CROWN_FLING_DECAY` 调到 0.92 会滑更远，0.80 更短；想彻底关掉就把 `scheduleCrownFling` 里的 90ms 那一行去掉。
## v2.2 speed-profile 不再被跳过 + 预估模型修正

用户反馈：状态是 `speed-profile` 的应用被当成"已优化"直接跳过，但实际体验并没有变流畅（speed-profile 只是按 profile 预编译热路径，冷路径仍是解释执行）。

- **预检条件收紧**：只有 `status=speed` 才跳过；`speed-profile` / `verify` / `quicken` / 未知全部进入正常 speed 编译流程。
- **预估模型修正**：以前把整段耗时都算进"每字节成本"，小包的 800ms 固定开销会把成本抬到 0.8 s/MB，导致中号包（40~50MB）被误判超时。现在样本只累计 `cost - 800ms` 的边际耗时，并夹在 0.08~0.35 s/MB 之间。
- 阈值仍是固定 10s，超了不编、进最后的弹窗。

实测（本机 269 个包，第三方 166 个）：

- 修复前设备上 `speed-profile` 95 个、`speed` 148 个
- 跑两轮后 `speed-profile` 剩 22 个（都是系统包）、`speed` 涨到 226 个
- 日志里能看到 3.3MB / 12.7MB / 28.9MB / 30.9MB 这类包从"跳过"变成真的执行 `▶ pm compile`
- 仍被暂缓 3 个：weibo 45.1MB（预估 16.6s）、高德 84.2MB（30.3s）、抖音 161MB（57.1s），可在弹窗里选"补编"
- 有 2 个包（`com.heytap.wearable.todo`、`com.heytap.wearable.watchface.chaojibiaopan71`）真编也返回 Failure，是包自身没有可编译 dex，不是逻辑问题
## v2.3 列表可按"最近更改"排序

- 计数行右侧新增可点的排序标记：`排序：名称 ▾` ⇄ `排序：最近 ▾`，点一下切换，立即重排（勾选会被清掉，因为顺序变了）。
- "最近"用的是 `PackageInfo.lastUpdateTime` 与 `firstInstallTime` 的较大值：覆盖安装算更新时间，首次安装算安装时间，两者都算"最近更改"。
- "最近"模式下每行第一行末尾显示日期（如 `OtterLife 12-09`），方便对照。
- 被"保持跳过"置顶的包仍然固定在顶部，不受排序方式影响。
- 注意：系统应用的 `lastUpdateTime` 常是 1970（出厂镜像时间），按"最近"排序时会沉到最底，属正常现象。

实测：顶部依次为 `OtterLife 12-09`（12-09 12:51）、`Wraive+ 12-09`（12-09 01:29）、`WearQQ 12-08`（12-08 22:49），与 `dumpsys package` 里的 lastUpdateTime 完全对应。

---

# 1.2（Jetpack Compose 重写）

上面 v1.0~v2.3 是旧 Java 实现（已移到 `legacy/`）的开发迭代记录；从 `versionName=1.2 / versionCode=2` 起，界面与业务整体换成 Kotlin + Jetpack Compose，功能与旧版一一对应。

## 界面
- 不再有 ListView / RoundLinearLayout，改为 Compose 自绘：`Box + Canvas + BasicText`，色彩令牌 `Wc`、形状令牌 `Ws` 手写 Material 3 Expressive 规格（按下 0.955 缩放、选中描边、自绘勾选圆圈、1.3 倍行高）。
- **圆屏适配**：`WatchColumn` 按每个子项覆盖的竖向区间求离圆心最远距离 d，再用弦半宽 `sqrt(r²-d²)` 收窄宽度并居中，彻底消除四角被圆弧切掉的问题；列表用上一帧实测高度收敛，第二帧起稳定。
- **日志改为左滑页**：主页面只留应用列表，左滑进日志页、右滑回列表（`translationX` + 弹簧 380/0.8）；开始编译自动滑到日志页。
- 执行/停止按钮改为纯图标 tonal 胶囊（40×34dp），执行态是播放三角、运行态是停止方块。

## 表冠
- 步长 `CROWN_STEP_DP` 9f → **6f**；惯性上限 `abs(step)*6` → **4.5**；衰减 `0.88` → **0.85**（单格更慢、松手停得更早）。
- 表冠按当前页路由：日志页滚日志、主页面滚列表；触感只在列表页响。

## 构建（无 Gradle）
```powershell
pwsh -NoProfile -File build-compose-r8.ps1
```
aapt2 → javac → kotlinc(+ Compose 编译器插件) → jar → **R8（收缩+优化+混淆）** → 注入 dex 与服务描述文件 → uber-apk-signer。产物 `SpeedCompile-compose-r8.apk`，改名即 `成品\SpeedCompile-v1.2.apk`。

体积：未收缩 4.46 MB → 收缩后 **1.33 MB**（dex 12.07 MB → 2.77 MB）。

## 这一版踩的坑
1. **`Dispatchers.Main` 崩溃**（`Module with the Main dispatcher is missing`）：协程靠 `META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory` 反射加载，手工链只搬 dex 不合并 jar 资源，脚本已补上 services 文件的打包。
2. **弹窗关闭闪退**（`NoClassDefFoundError: androidx.core.view.ViewKt`）：`ViewKt` 全是 inline 扩展，被内联后 R8 判定无用而删除，但 `AndroidComposeView` 在 View 分离时仍会调用它。已补 `androidx.core:core-ktx:1.12.0` 依赖，并在 `r8-keep.pro` 里 keep `androidx.core.view/**`。
3. 混淆后的崩溃栈用 `成品\mapping-v1.2.txt` 配合 retrace 还原。

## 注意
- 每次重装 APK，ART 编译状态会掉回 `speed-profile`，需要重新执行：
  `adb shell cmd package compile -m speed -f com.watch.speedcompile`
- 应用自身被 `loadApps()` 主动排除（避免自我编译导致进程被冻结），所以列表里看不到「极速编译」自己。