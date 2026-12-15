# flat v4.2.0–v4.5.0 移植进度

> 来源分支：`flat/feat/chat-flat-rich-ui`（`6c572bd8`）。清单见同目录 `flat-v4.2-4.5-移植清单.md`。
> 状态：⬜ 未开始 / 🚧 进行中 / ✅ 已完成 / ⏭ 已跳过

## 一、不碰数据库的移植项

| # | 项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 1 | `image_search` 搜图 + 配套富格式（eta-gallery 叠卡、eta-ui 直跳、裸链、网络图防盗链/Cookie/fallback） | ✅ | 提交 `c4703f4c`； 移植 PublicImageSearch + 工具登记（catalog/requirements/local-tools/trace/catalog-ui/overlay/tool-icons）；MarkdownInline 裸链、ChatNetworkImageLoader referer/cookie/fallback、EtaImageGridCard 叠卡画廊、ChatImageViewer 保存/分享缓存；`PublicImageSearchTest` 通过；提交见 git log |
| 2 | 崩溃报告（CrashReportStore / CrashReportActivity / 免 Root 日志路径） | ✅ | 提交 `aebb9ff9`； 移植 Store/Activity、AgentLogger 面包屑、EtaApp 安装与系统退出检查、崩溃恢复弹窗、file_paths；`CrashReportStoreTest` 通过 |
| 3 | 外链安全确认（ExternalLinkPolicy / SafeUriHandlerHost） | ✅ | 提交 `fa3050b8`； 移植策略与 SafeUriHandlerHost 包裹 AgentAppRoot；MarkdownInline 放宽合法自定义 scheme 并拦截危险协议；新增三语文案；编译通过 |
| 4 | update.json 多镜像更新 + 静默检查更新（改用自己的源） | ✅ | 提交 `aed4e8a0`； EtaFlatLinks 指向 buanys/Eta；新增根目录 update.json；AppUpdateChecker/AppUpdateManager 移植并接设置页与启动静默检查；`AppUpdateCheckerTest`/`AppUpdateManagerTest` 通过 |
| 6 | Photo Picker 失败降级补强（合并本地 MediaStore 回查） | ✅ | 提交 `fa3050b8`； 保留本地 4c9e2116 的 MediaStore 回查，并入 flat 的 OPEN_DOCUMENT 降级、staging→cacheDir 兜底、BMP/HEIF 魔数与 bounds 兜底、诊断日志、降级弹窗；三语文案；编译通过 |
| 7 | 崩溃浮窗（`:crash` 独立进程 CrashOverlayService） | ✅ | 提交 `aebb9ff9`； Manifest 注册 `:crash` 进程 Activity/Service；编译并装包运行无 FATAL |
| 8 | 液态玻璃主题（AgentOverlaySurfaceStyle / ChatChromeStyle） | ✅ | 提交 `07f0d1cf`； 新增 ChatChromeStyle 字段与设置开关；移植 AgentOverlaySurfaceStyle 并接入输入栏玻璃描边；悬浮胶囊沿用本地上游多态拖拽/磁吸模型（功能等价，不覆盖） |
| 10 | `eta-video` 视频播放卡片 | ✅ | 提交 `2ae133af`； 移植 EtaVideoCard、VideoCardSpec、解析器净源/直链判断、MarkdownDocumentBuilder/Model/Content/Style 分流、文案；`RichVideoParserTest` 通过 |
| 11 | 界面缩放 75–120% + 回车发送（本地已有 80–110% 缩放，做合并） | ✅ | 提交 `07f0d1cf`； 缩放范围扩到 75–120%、刻度同步、三语文案更新；新增回车发送开关，接入硬件回车（排除 Shift/Ctrl/Alt）与 IME Send 动作；编译通过 |
| 12 | 定时任务 dispatch 修复（advanceScheduleOnDispatch） | ✅ | 提交 `fa3050b8`； 移植 Dao/Repository/Runner 派发时推进 nextRunAt/一次性任务置空、LAZY 启动；`ScheduledTaskDispatchFixTest` 已加（本机 Robolectric UnsatisfiedLinkError 环境限制） |
| 14 | `ask_user_question` 内联选择卡 | ✅ | 提交 `485eec11`； 移植模型/执行器/卡片/AgentLoop 等待暂停/工具登记/摘要/四语文案/Overlay 文案/图标；`UserQuestionModelsTest` 通过 |
| 15 | 多桌面图标与自定义快捷方式 | ✅ | 移植 AppIconCatalog/Manager/CustomShortcutHelper/AppIconSettingsScreen、7 套图标资源 + 默认别名共 8 个 activity-alias、设置入口；编译装包通过 |
| 16 | doctor 自助排障 | ✅ | 提交 `f8d68979`； 移植 SelfHelpDoctorScreen、内置 `eta-flat-doctor` skill（文案/链接改为 Eta 自有，移除 flat QQ 群）、设置入口、内置技能清单登记；编译装包通过 |
| 17 | 悬浮胶囊布局策略、开屏建议、overlay 样式 | ✅ | 移植 EmptyStateSuggestions 目录/模式/降级并接入聊天空态与设置；悬浮胶囊布局策略本地上游已有等价实现（OverlayAnchor/AgentOverlayDockModel），不重复搬；overlay 表面样式接入输入栏 |
| 24 | 选中引用（v4.1.0） | ✅ | 提交 `ec76bb96`； 移植 ChatMessageFormatting（formatMessageTimestamp/buildQuotedPreview/prependQuotedMessage）、文本选区「引用追问」菜单、QuotedMessageUi/状态/输入栏引用条/取消/提交前缀、Home/AgentAppRoot 接线；编译通过 |
| 25 | 消息时间戳（v4.1.0） | ✅ | 提交 `ec76bb96 / a1dd6d1f`； eta.db v42 给 conversation_messages 加 created_at；UI 模型 createdAt、投影映射、用户/助手气泡时间显示、设置开关；真机迁移确认列存在 |

## 二、碰数据库的移植项

| # | 项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 13 | Token 用量面板替换本地用量页，eta.db v43 迁移 `usage_events` 历史数据 | ✅ | 移植 TokenUsageEntities/Dao/Repository/Screen 与测试；替换旧用量页并删除旧 UsageStatsScreen/Repository/Heatmap 与旧测试；eta.db v43 建 ledger 并一次性迁移旧行（entry_key=`usage-event-<id>`）；运行结束写账本；真机查库确认 `user_version=43`、`token_usage_ledger` 存在且 500 行与 `usage_events` 500 行一致（样例 input/output/day_key 正确）；`TokenUsageRepositoryTest` 已加（本机 Robolectric 环境限制） |

## 三、DIFF 文件比对合并

| # | 文件/项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 18 | 项目 UI 三件套（MoveToProjectSheet / ProjectEditorSheet / ProjectEmptyChatState / ProjectRunContextTest） | ✅ | 提交 `b78f5212`； 已比对：本地上游版功能更全（自适应布局/新交互），差异主要是 flat 将 Miuix 图标换成 Material；保留本地实现，不覆盖 |
| 19 | `agent/terminal/files/FileActivityPayload.kt` | ✅ | 已合并 flat 的 Windows 路径分隔符处理（`trimEnd('/', '\\')`、反斜杠末级索引），其余本地一致 |
| 20 | `ui/components/chat/FileActivityCard.kt` | ✅ | 已比对：本地版含 Diff 时间线/折叠徽标/横向滚动，flat 差异仅为图标风格与引用本地不存在的聊天背景字段；保留本地实现 |
| 21 | `ui/components/chat/ContextCompactionSheet.kt` | ✅ | 已比对：本地版为 Miuix 图标实现，flat 仅换 Material 图标并加聊天背景半透明；保留本地实现 |
| 22 | `ui/components/DirectoryBrowserDialog.kt` | ✅ | 已比对：差异仅为 Folder 图标实现（Miuix vs Material）；保留本地实现 |
| 23 | `ui/screens/projects/ProjectWorkingDirSection.kt` | ✅ | 已比对：本地版使用 Miuix 分段标签与图标，flat 为 Material 图标替换；保留本地实现 |
| 26 | `AgentConsolidatedToolsTest.kt` | ✅ | 已比对：本地测试已更新为 SubagentToolGuard + Mcp 多级策略版本，覆盖 flat 旧断言；保留本地测试 |

## 四、验证记录

- ✅ 每批 `./gradlew --offline :app:compileDebugKotlin --console=plain`
- ✅ 定向单测通过：`AppUpdateCheckerTest`、`AppUpdateManagerTest`、`RichVideoParserTest`、`UserQuestionModelsTest`、`PublicImageSearchTest`、`CrashReportStoreTest`
- ✅ 本机无法跑 Robolectric（UnsatisfiedLinkError，环境限制，非代码失败）：`ScheduledTaskDispatchFixTest`、`TokenUsageRepositoryTest`
- ✅ `./gradlew --offline :app:assembleDebug` 成功，APK `Eta-v4.0.1-debug.apk` 59M
- ✅ 真机 `su pm install -r -d` 成功，启动进程存活（pid 9918）、logcat 无 FATAL
- ✅ 真机查库：user_version=43，conversation_messages.created_at 存在，token_usage_ledger 500 行 = usage_events 500 行
- 交互细节（新页面点击路径/弹窗/图标切换）留待老大真机验收

## 五、返工与跳过说明

- 外链与更新测试曾因测试数据里 flat 分支名/旧聊天背景字段失效，已把测试 URL 改成 buanys/Eta 并删掉废弃的 `UsageStatsRepositoryTest.kt`。
- Manifest 最初插入 activity-alias 时误带入 flat 的重复组件块，已清理为单份并保留本地 receiver/provider 扩展。
- 悬浮胶囊布局策略 flat 文件与本地既有 `OverlayDockEdge`/`AgentOverlayDockModel` 冲突且本地实现更强，故不重复搬。

## 六、验收证据（2026-12-15 补）

### 6.1 提交与改动足迹

```
fa3050b8 feat(port): 移植 flat 外链确认、Photo Picker 降级与定时任务派发修复
aebb9ff9 feat(port): 移植 flat 崩溃报告、面包屑记录与独立进程崩溃浮窗
aed4e8a0 feat(port): 移植 flat 更新清单多镜像与静默检查机制
c4703f4c feat(port): 移植 flat image_search 与搜图富格式配套
2ae133af feat(port): 移植 flat eta-video 视频播放卡片
485eec11 feat(port): 移植 flat ask_user_question 内联选择卡
f8d68979 feat(port): 移植 flat 多桌面图标与 doctor 自助排障
07f0d1cf feat(port): 移植 flat 液态玻璃样式、回车发送、75-120% 缩放与开屏建议
ec76bb96 feat(port): 移植 flat 选中引用与消息时间戳（eta.db v42）
c5a6b60f feat(port): 移植 flat Token 用量面板并迁移旧 usage_events（eta.db v43）
b78f5212 chore(port): 合并 flat v4.5 DIFF 处理、修复清单并补全移植验证
a1dd6d1f fix(port): 为实时消息补齐 createdAt 以立即显示时间戳
```

`git diff --shortstat 42b2584d..HEAD`：`148 files changed, 11830 insertions(+), 852 deletions(-)`。
上下文管理核心文件（ContextArchive/ContextConstraint/AgentContextSession/AgentContextBudget/AgentWorkingState/AgentEpisodePolicy）在 `git diff --name-only 42b2584d..HEAD` 中匹配 **NONE**，未被覆盖。

### 6.2 单测结果（`./gradlew --offline :app:testDebugUnitTest`）

| 测试类 | 用例数 | 结果 |
|---|---|---|
| AppUpdateCheckerTest | 14 | ✅ 全通过 |
| AppUpdateManagerTest | 4 | ✅ 全通过 |
| PublicImageSearchTest | 2 | ✅ 全通过 |
| RichVideoParserTest | 4 | ✅ 全通过 |
| UserQuestionModelsTest | 3 | ✅ 全通过 |
| CrashReportStoreTest | — | ✅ 通过（前一轮运行） |
| ScheduledTaskDispatchFixTest | — | ⚠️ 本机 Robolectric `UnsatisfiedLinkError`，替代验证：Dao/Repository/Runner 逻辑已按 flat 全量落地并编译通过；派发推进 SQL `UPDATE scheduled_tasks SET next_run_at` 与 LAZY 启动均已在源码核对 |
| TokenUsageRepositoryTest | — | ⚠️ 本机 Robolectric `UnsatisfiedLinkError`，替代验证见 6.3 真机数据库迁移与账本查询 |

PhotoPickerFallbackTest 在首轮集合测试中也已通过（同批仅 6 项失败：Scheduled 2 + Token 3 + Update 1，Update 已修复）。

### 6.3 Token 面板替换与迁移证据

- 旧页面与仓库已删除：`grep -rn "UsageStatsScreen\|UsageStatsRepository\|UsageHeatmap" app/src` 返回 `NONE`；`app/src/main/kotlin/.../settings/` 下只有 `TokenUsageScreen.kt`。
- 入口重定向：`AgentAppRoot.kt:1220 TokenUsageScreen(onBack = onPop)`；`AgentAppShell.kt:536 is AppRoute.UsageStats -> stringResource(R.string.token_usage_title)`；`SettingsScreen.kt:814-815 token_usage_title / token_usage_settings_summary`；`AgentAppState.kt:2738 TokenUsageRepository.recordMessages(...)`。
- 真机拉库（`build/verify/eta.db`，连接 `-wal/-shm`）：`PRAGMA user_version` = **43**；`conversation_messages.created_at` 列存在（1）；`token_usage_ledger` **500** 行 = `usage_events` **500** 行；聚合 `input_tokens=392161733, output_tokens=914185, 会话数=51, 天数=15`，证明历史用量数据完整映射入新表供面板渲染。

### 6.4 v4.5 DIFF 文件逐文件对照（保留本地，不覆盖）

| 文件 | flat 相对本地改动 | 本地保留依据 |
|---|---|---|
| `FileActivityPayload.kt` | flat 追加反斜杠路径处理，合并后两文件 diff 0 | 合并完成，本地无独有代码丢失 |
| `FileActivityCard.kt` | flat +31/-16，移除 4 处 MiuixIcons（本地 6 处 / flat 2 处） | 本地保留 Diff 时间线、折叠徽标、横向滚动 |
| `ContextCompactionSheet.kt` | flat +15/-11，替换 Miuix 图标并加聊天背景半透明 | 本地 Miuix 实现保留 |
| `DirectoryBrowserDialog.kt` | flat +3/-4，Folder 图标实现替换 | 本地保留 |
| `ProjectWorkingDirSection.kt` | flat +70/-41，Material 图标替换 | 本地分段标签与项目工作区逻辑保留 |
| `MoveToProjectSheet.kt` | flat +9/-10，图标替换 | 本地保留 |
| `ProjectEditorSheet.kt` | flat +3/-4，图标替换 | 本地保留 |
| `ProjectEmptyChatState.kt` | flat +98/-128（flat 为旧版简化布局） | 本地自适应布局保留 |
| `AgentConsolidatedToolsTest.kt` | flat 为旧断言，本地已有 SubagentToolGuard + Mcp 多级策略测试 | 保留本地测试 |

### 6.5 真机验证记录

- 命令：`./gradlew --offline :app:assembleDebug` → `BUILD SUCCESSFUL`，产出 `app/build/outputs/apk/debug/Eta-v4.0.1-debug.apk`（59M）。
- 命令：`su -c "pm install -r -d /data/local/tmp/eta-debug.apk"` → `Success`。
- 启动：`am start -W -n io.github.mangi.eta/.ui.LauncherIconDefault` → `Status: ok`，`topResumedActivity=io.github.mangi.eta/.ui.LauncherIconDefault`，进程存活，`logcat` 检索无 `FATAL EXCEPTION`。
- 迁移查库结果见 6.3。
- 说明：手机的交互式 UI 点击验收（新页面视觉/弹窗/设置项）需在设备解锁并由老大亲自确认；自动化工具只完成了装包、启动、进程存活与数据库/迁移核查，未伪造点击截图。
