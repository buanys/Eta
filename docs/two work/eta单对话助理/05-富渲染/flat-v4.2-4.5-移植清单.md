# flat v4.2.0–v4.5.0 移植清单（待老大确认）

> 来源：`w3139808284-sys/eta-flat` 分支 `feat/chat-flat-rich-ui`，最新 `6c572bd8`（v4.5.0）。
> 本地基线：main `42b2584d`（eta.db v41）。
> 本文只列清单，确认后再动手。写这份文档时尚未移植任何一项。

## 一、要移植（老大已表态）

### v4.2.0（`3b378f33`）

| # | 功能 | flat 文件 | 本地现状 | 备注 |
|---|---|---|---|---|
| 1 | `image_search` 搜图 | `agent/web/PublicImageSearch.kt` + `PublicImageSearchTest` | 无 | 还要接 tool catalog / requirements / trace formatter |
| 2 | 崩溃报告 | `core/CrashReportStore.kt` + `ui/screens/crash/CrashReportActivity.kt` + `CrashReportStoreTest` | 无 | 免 Root 可读路径 |
| 3 | 外链安全确认 | `data/model/ExternalLinkPolicy.kt` + `ui/components/SafeUriHandlerHost.kt` | 无同名，只有零星拦截 | 需要接 UI 入口 |
| 4 | update.json 多镜像更新 | `data/update/EtaFlatLinks.kt`、根目录 `update.json` | 无 | **链接是 flat 自己的云盘/仓库，要改成我自己的源**，否则会更新到 flat 包 |

### v4.2.1（`747e6fe8`）

| # | 功能 | flat 文件 | 本地现状 | 备注 |
|---|---|---|---|---|
| 6 | 系统 Photo Picker 失败降级 | `PhotoPickerFallback` 相关改动 + `PhotoPickerFallbackTest` | 本地 12-14 自己提过 `4c9e2116`（按 id 回查 MediaStore） | 两套并存需要定：合并还是取一 |
| 7 | 崩溃浮窗（`:crash` 独立进程） | `ui/screens/crash/CrashOverlayService.kt` | 无 | 依赖 #2 |

### v4.3.0（`fffb5239`）

| # | 功能 | flat 文件 | 本地现状 | 备注 |
|---|---|---|---|---|
| 8 | 液态玻璃主题 | `agent/overlay/ui/AgentOverlaySurfaceStyle.kt`、`ChatChromeStyle` 相关、`OverlayChromeStyleTest` | 无 | 会改外观，涉及多个界面文件 |
| 9 | 静默检查更新 | `data/update/AppUpdateManager.kt` + `AppUpdateManagerTest` | 无 | 依赖 #4 的 update.json |
| 10 | `eta-video` 视频播放卡片 | `ui/markdown/rich/EtaVideoCard.kt` + `RichVideoParserTest` | 无 | 富渲染块，需要解析器 + 渲染 + 富块分流 |
| 11 | 界面缩放 75–120%、回车发送 | `InterfaceScaleTest` 及 UI 改动 | 无 | 两项独立，实际是同一版 |
| 12 | 定时任务 dispatch 修复 | `ScheduledTaskDispatchFixTest` | 无 | 小修补，先看修的是什么再定 |

### v4.4.0（`00bf7c68`）

| # | 功能 | flat 文件 | 本地现状 | 备注 |
|---|---|---|---|---|
| 13 | Token 用量面板（**替换本地用量页**） | `data/db/TokenUsageEntities.kt`、`TokenUsageDao.kt`、`data/repository/TokenUsageRepository.kt`、`ui/screens/settings/TokenUsageScreen.kt` 及迁移 | 本地有 `usage_events` 另一套 | **要改库**：flat 是 v32→v34；本地已在 v41，新开 v42 迁移；**已定：现有用量数据迁过来**（把 `usage_events` 的历史行映射进新表） |
| 14 | `ask_user_question` 内联选择卡 | `agent/question/AgentUserQuestionToolCatalog.kt`、`UserQuestionModels.kt`、`UserQuestionToolExecutor.kt`、`ui/components/chat/UserQuestionMessageCard.kt`、`UserQuestionModelsTest` | 无 | 新工具，要登记 requirements / trace / local tools |
| 15 | 多桌面图标 | `ui/icon/AppIconCatalog.kt`、`AppIconManager.kt`、`CustomShortcutHelper.kt`、`ui/screens/settings/AppIconSettingsScreen.kt`、7 套 `ic_launcher_*` 资源 | 无 | 资源最多的一项 |
| 16 | doctor 自助排障 | `assets/builtin_skills/eta-flat-doctor/`（SKILL.md + troubleshooting-matrix）、`ui/screens/settings/SelfHelpDoctorScreen.kt` | 无 | 排障文案要改成我们自己的口径 |
| 17 | 悬浮胶囊布局策略、开屏建议、overlay 样式 | `agent/overlay/OverlayCapsuleLayoutPolicy.kt` + 测试、`ui/components/chat/EmptyStateSuggestions.kt`、v4.4 的 overlay 改动 | 无 | 看 #8 液态玻璃是否一起做 |
| 18 | 项目 UI 三件套（DIFF） | `ui/screens/projects/MoveToProjectSheet.kt`、`ProjectEditorSheet.kt`、`ProjectEmptyChatState.kt`、`ProjectRunContextTest` | 本地有上游版，实现不同 | 先比较再定要不要换成 flat 版 |

### v4.5.0（`6c572bd8`）— 本地已有等价实现，只有 5 个文件是 DIFF

| # | 文件 | 本地 | 处置 |
|---|---|---|---|
| 19 | `agent/terminal/files/FileActivityPayload.kt` | DIFF | 先比较哪套合适 |
| 20 | `ui/components/chat/FileActivityCard.kt` | DIFF | 同上 |
| 21 | `ui/components/chat/ContextCompactionSheet.kt` | DIFF | 同上；flat 版有压缩摘要抽屉 |
| 22 | `ui/components/DirectoryBrowserDialog.kt` | DIFF | 同上 |
| 23 | `ui/screens/projects/ProjectWorkingDirSection.kt` | DIFF | 同上 |
| 24 | `AgentConsolidatedToolsTest.kt` | DIFF | 跟 #18/#19 一起看 |

其余 v4.5.0 新增文件（`AgentConsolidatedTools.kt`、`FileActivityDiff.kt`、`FileActivityPresentation.kt`、`TerminalDirectoryBrowser.kt`、`TerminalPathMapping.kt`、`VirtualDisplayTaskMover.kt`、`ExecutionNotificationContent.kt`、`TerminalProjectTarget.kt`）与本地**字节一致**，不用搬。

## 二、不要（老大已明确）

- 思考深度选择器（flat `ef875f29`，本地没有，不搬）。
- 捐款二维码 `ic_donate_qr.jpg`（flat 专属）。

## 三、v4.1.0 补漏（老大已确认要）

| # | 功能 | flat 位置（`201f4f04`） | 本地现状 | 备注 |
|---|---|---|---|---|
| 24 | 选中引用 | `ui/components/chat/ChatMessageFormatting.kt`（新）、`ChatMessageActionSheet.kt`（新）、`AgentChatInputBar.kt` / `AgentChatBody.kt` / `ChatMessageItem.kt` / `AgentChatUiState.kt` 等引用态改动 | 两个新文件 MISSING，其余 DIFF | 引用块格式与相关 UI 改动要合并进本地实现，不是整文件覆盖 |
| 25 | 消息时间戳 | `ChatMessageItem.kt`、`ChatMessageFormatting.kt`、`AppearanceSettings.kt`（显示开关）、`AppearanceSettingsScreen.kt` | 无本地对应 | 与 #24 同文件，可一起做 |

## 四、插件运行时（已核对，无需再动）

2026-12-15 比对 flat 最新 `6c572bd8` 的插件相关全部文件（33 个：`agent/plugin/**`、`ui/.../plugin/**`、`ui/screens/plugins/**`、`AgentPluginsStore`、`assets/builtin_skills/plugin-builder`、jniLibs `libeta_quickjs.so`、`scripts/native/quickjs`、测试）：**全部与本地字节一致**。
flat v4.2.0 改过一批 plugin 文件（connectors、PluginAuthStore 等），这些改动已经包含在本地当前版本里，不用再搬。
- 移植顺序建议：先做不碰数据库的（#1/#2/#3/#6/#7/#10/#11/#14/#15/#16），再做碰库的 #13，最后做 DIFF 比较类的 #18–#24。

## 五、重叠核对（2026-12-15 逐项对照本地 main）

flat 的 6 个功能提交里，有相当一部分本地已经通过上游合并或本地自提交做过了，不是全空白：

### 已经做了（同功能，不用重做或只需比对）

- v4.2.1 Photo Picker 故障：本地 `4c9e2116` 已修 ColorOS picker URI（按 id 回查 MediaStore）；flat `747e6fe8` 是另一套（识别系统 picker URI → 降级 `ACTION_OPEN_DOCUMENT`、暂存目录自愈回退 cacheDir、BMP/HEIF 魔数与 `ImageDecoder` 兜底、诊断日志）。同一问题两种方案，本地能读图，但缺降级逃生舱和编码兜底。
- v4.3 界面缩放：本地 `49200eec` 已有 80–110% `densityScale`（实时预览）；flat 是 75–120% `interfaceScale` + 快捷档位/重置。范围与命名不同。回车发送本地没有。
- v4.3 稳定性里的前台服务 `lastStartId`、并发状态等：本地 `da635d42` 等已有。但定时任务 5 秒告警风暴修复（`advanceScheduleOnDispatch`）本地没有。
- v4.4 侧边栏项目分组与项目能力：本地已有 `Project` 模型/仓库、`ProjectRunContext`、`MoveToProjectSheet`、`ProjectEditorSheet`、`ProjectEmptyChatState`、`ProjectWorkingDirSection`（上游版/`b8711143`），四个 UI 文件与 flat 是 DIFF，不是缺失；flat 多出的多选批量管理需比对。
- v4.4 冷启动会话策略：本地 `aecd04df` 已有"新建/上次会话"配置；开屏建议（`EmptyStateSuggestions`）本地没有。
- v4.4 浮窗/虚拟屏拖拽与贴边：本地 `6a34fdcd` 已有运行态浮窗多态拖拽变形、侧边磁吸、贴边半隐；`bb9e8fe6` 已有虚拟屏释放隔离与主屏移交。flat 4.3/4.4 的 overlay 样式统一、`OverlayCapsuleLayoutPolicy` 是另一版，需要比对而不是新做。
- v4.5 76→10 工具收口：本地 `7c0bad68` 已有，`AgentConsolidatedTools.kt` 与 flat 字节一致。
- v4.5 文件操作摘要卡与 Diff 面板：本地 `31a046e4` 已有时间线可视化；`FileActivityDiff.kt`、`FileActivityPresentation.kt` 与 flat 字节一致；`FileActivityPayload.kt`、`FileActivityCard.kt`、`ContextCompactionSheet.kt`、`DirectoryBrowserDialog.kt`、`ProjectWorkingDirSection.kt` 为 DIFF。
- v4.5 上下文压缩摘要面板：本地 `f6f7c9e7` 已有点击压缩胶囊在 `GlassBottomSheet` 查看并复制摘要；flat 版为 DIFF。
- v4.5 统一工作区/项目目录映射：本地 `b8711143` 已有；`TerminalPathMapping.kt`、`TerminalDirectoryBrowser.kt` 与 flat 字节一致，两个 UI 文件 DIFF。
- v4.5 长按重发与 8 次退避重试：本地 `55ed2e28` 已有。
- v4.5 虚拟屏应用隔离、浮窗与实时通知互斥、后台终端通知：本地 `bb9e8fe6`、`79daf2da`、`c7b2835f` 已有；`VirtualDisplayTaskMover.kt`、`ExecutionNotificationContent.kt`、`TerminalProjectTarget.kt` 与 flat 字节一致。
- Token 用量：本地已有 `usage_events` + `UsageStatsScreen`/`UsageStatsRepository` 旧用量页；flat 是全新 `TokenUsage*` 面板。属于"替换本地页并迁移历史数据"，已按老大决定执行。
- 更新检查：本地已有 `AppUpdateChecker`（GitHub Release）；flat 的 `update.json` 多镜像、静默检查、版本角标是新增机制，只有外壳重叠。

### 本地没有（真正要移植的）

- 网页 `image_search` 搜图（`PublicImageSearch` + 工具登记），本地 `ChatImageSearchTools` 只是 QQ/微信聊天图片缓存搜索，不相干。
- v4.2.0 搜图配套富格式：`eta-gallery` 叠卡搜图画廊（本地只有普通 2×2 网格，无 `stack` 布局/来源作者遮罩）、`eta-ui` 链接直跳、`MarkdownInline` 裸链可点、`ChatNetworkImageLoader` 防盗链 Referer 推断/Cookie 复用/fallback 降级。本地有这些富块的基础实现，增量能力没有。
- 崩溃报告（`CrashReportStore`/`CrashReportActivity`）和 `:crash` 崩溃浮窗。
- 外链安全确认（`ExternalLinkPolicy`/`SafeUriHandlerHost`）。
- 液态玻璃主题（`AgentOverlaySurfaceStyle`、`ChatChromeStyle`）。
- `eta-video` 视频播放卡片。
- 回车键发送消息开关（界面缩放已重叠，范围差异见上）。
- 定时任务 dispatch 时立即推进 `nextRunAt` 的修复（`advanceScheduleOnDispatch` 本地无）。
- `ask_user_question` 内联选择卡。
- 多桌面图标与自定义快捷方式。
- 自助排障医生（`eta-flat-doctor`/`SelfHelpDoctorScreen`）。
- 开屏建议（`EmptyStateSuggestions`）。
- v4.1.0 选中引用（`ChatMessageFormatting`/`ChatMessageActionSheet`）与消息时间戳（`showMessageTimestamp` 本地无）。

### 口径提醒

`git` 文件级 DIFF 里很多只是上游分叉后的正常演进（文件被双方改过），不代表功能缺失。判断移植时必须看功能，不能按 DIFF 文件全搬：优先比对本地已有的同类实现，取长补短，避免覆盖掉本地上下文管理、假流或项目改造。
