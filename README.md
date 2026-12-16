# 极速编译 SpeedCompile（M3E 重构版）

面向 OPPO Watch 等圆屏手表的小工具：读取本机已安装应用，勾选后调用系统 PackageManager 的编译服务
（底层是 ART 的 `dex2oat`，等价于 `cmd package compile -m speed -f <包名>`）对应用做全量 AOT 编译，
让应用冷启动更快。

- 包名：`com.watch.speedcompile`
- 版本：v2.0（M3E 重构版，versionCode 4）
- 最低系统：Android 8.0（API 26），targetSdk 29
- 主题：Jetpack Compose + Material3 Expressive（`MaterialExpressiveTheme` / `MotionScheme.expressive()`）
- 权限：Shizuku（推荐）、Root（可选）

## 功能

- **应用列表**：读取本机应用，默认只显示第三方应用，可切换显示全部；支持多选、全选、清空、按最近安装排序。
- **编译**：通过 Shizuku（shell 身份）或 Root 执行 `pm compile -m speed -f <包名>`，逐个编译并输出日志；
  运行中可停止排队（当前正在编译的应用会编完再退出）。
- **编译进度**：首次打开时的编译加载页显示持续旋转的 M3E `LoadingIndicator`，不显示百分比。
- **补编**：编译完成后若仍有未成功的应用，弹出全屏询问页，可重试「补编」或「跳过」。
- **设置**（编译完成后原「未编译，点此编译」位置变为设置入口）：
  - 编译权限：Shizuku / Root，列表全屏选择
  - 界面样式：M3E / 1.2 经典
  - 震动幅度：关闭 / 弱 / 中 / 强
  - OLED 黑色主题：开启后全部页面背景为纯黑（开关为原生 Switch）
- **交互**：
  - 列表页 ↔ 日志页切换带极轻微回弹
  - 全屏选择列表展开时设置页缩小、关闭时放大恢复，列表项按下有微小回弹
  - 全屏补编页使用对勾（补编）/ 叉（跳过）图标按钮并带缩放淡入淡出
  - 所有可点击控件带触摸反馈震动，幅度跟随系统设置并可在应用设置中调整档位
  - 设置页禁用表冠滚轮滚动（可触摸拖动），列表滚到顶/底后继续滚动不再震动

## 截图

| 应用列表 | 编译加载 | 设置 |
| --- | --- | --- |
| ![main](docs/screenshots/01-main.png) | ![compiling](docs/screenshots/02-compiling.png) | ![settings](docs/screenshots/03-settings.png) |

| 全屏选择列表 | 界面样式选择 | 1.2 经典样式 |
| --- | --- | --- |
| ![picker](docs/screenshots/04-picker-permission.png) | ![style](docs/screenshots/05-picker-style.png) | ![legacy](docs/screenshots/06-main-legacy.png) |

## 目录结构

```
.
├── app/
│   ├── AndroidManifest.xml
│   ├── r8-keep.pro
│   ├── build-m3e.ps1              # 手工构建脚本（aapt2 / kotlinc / d8 / r8 / zipalign / apksigner）
│   └── src/com/watch/speedcompile/
│       ├── MainActivity.kt        # 界面、编译流程、Shizuku/Root、设置
│       ├── Ui.kt                  # M3E 主题令牌、组件、动画与触摸反馈
│       └── LogShizukuProvider.java
├── docs/
│   ├── 自查报告-m3e.md            # M3E 规范自查报告
│   └── screenshots/
├── releases/
│   └── SpeedCompile-m3e-v2.0.apk  # 可安装包
├── CHANGELOG.md
└── README.md
```

## 安装

```bash
adb install -r releases/SpeedCompile-m3e-v2.0.apk
```

首次使用需在手表上安装并启动 Shizuku，点一次“允许”授权；若无 Shizuku 且设备有 root，可在设置中将编译权限切换为 Root。

## 构建

本项目不使用 Gradle，采用手工构建链（Windows PowerShell）：

- JDK 23、Android SDK Platform 36 `android.jar`、`aapt2`、`r8`
- Kotlin 2.3.0（`kotlin-compiler-embeddable-2.3.0.jar`）+ 配套 `kotlin-compose-compiler-plugin-embeddable-2.3.0.jar`
- Compose Runtime/UI 1.12.0、Material3 1.5.0、RecyclerView、Lifecycle、Shizuku API jar
- 依赖统一放在 `D:\android-toolchain\m3e\`（`lib/`、`res/`、`kotlin/`、`platform36/android-36/android.jar`）

```powershell
pwsh -NoProfile -File app/build-m3e.ps1
# 产物：app/SpeedCompile-m3e.apk（脚本默认输出到脚本所在目录）
```

> 构建脚本内的工具链路径为作者本机路径（`D:\android-toolchain`），迁移到其他机器时需按实际位置修改脚本顶部变量。

## License

未指定。如需开源发布，请补充 `LICENSE` 文件。