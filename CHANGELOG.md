# Changelog

## v2.0 — M3E 重构版 (2026-12)

- 以 1.2-boot-v2 为底重构 UI，接入 Jetpack Compose 1.12 + Material3 1.5.0 的 Material Expressive：
  - `MaterialExpressiveTheme`、`MotionScheme.expressive()`、8 档 Shapes 与 typography 令牌映射
  - 原生 `LoadingIndicator` 编译加载动画（无百分比、持续旋转）
  - 全屏 M3E `ListItem` 选择列表（编译权限 / 界面样式 / 震动幅度）
- 保留 1.2-boot-v2 全部功能：应用列表、多选/全选/清空、第三方筛选、Shizuku/Root 编译、日志、停止排队、补编。
- 设置入口：编译完成后原「未编译，点此编译」位置变为设置入口；可切换 Shizuku/Root 优先级、M3E/1.2 经典界面、震动幅度。
- 触摸反馈：所有可点击控件带震动，幅度跟随系统设置，应用内提供关闭/弱/中/强四档。
- 动画：
  - 列表页 ↔ 日志页切换带轻微回弹
  - 设置列表展开时设置页内缩、关闭时外放恢复
  - 列表项按下微小回弹
  - 全屏补编页（对勾 = 补编，叉 = 跳过）缩放淡入淡出
- 设置页禁用表冠滚轮，列表滚到边界后继续滚动不再震动；设置页支持触摸滑动。
- 新增 OLED 黑色主题开关（原生 M3E `Switch`），开启后全局纯黑背景。
- 修复第三方筛选 chip、全选按钮与编译按钮过大导致未编译列表被遮挡，以及全选文案显示不全的问题。