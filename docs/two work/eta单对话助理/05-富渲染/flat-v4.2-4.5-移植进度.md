# flat v4.2.0–v4.5.0 移植进度

> 来源分支：`flat/feat/chat-flat-rich-ui`（`6c572bd8`）。清单见同目录 `flat-v4.2-4.5-移植清单.md`。
> 记录时间：2026-12-15 起。
> 状态：⬜ 未开始 / 🚧 进行中 / ✅ 已完成 / ⏭ 已跳过

## 一、不碰数据库的移植项

| # | 项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 1 | `image_search` 搜图 + 配套富格式（eta-gallery 叠卡、eta-ui 直跳、裸链、网络图防盗链/Cookie/fallback） | 🚧 | 已移植并编译通过（PublicImageSearch + 工具四处登记 + 画面/预览器透传 referer/fallback + MarkdownInline/ChatNetworkImageLoader/EtaImageGridCard 更新）；待单测与真机验证 |
| 2 | 崩溃报告（CrashReportStore / CrashReportActivity / 免 Root 日志路径） | 🚧 | 已移植并编译通过（2026-12-15），含 EtaApp 安装、日志面包屑、resume 弹窗；待真机验证 |
| 3 | 外链安全确认（ExternalLinkPolicy / SafeUriHandlerHost） | 🚧 | 已移植并编译通过（2026-12-15 `:app:compileDebugKotlin`），待真机验证 |
| 4 | update.json 多镜像更新 + 静默检查更新（改用自己的源） | 🚧 | 已移植并编译通过；源改为 buanys/Eta，新增根目录 update.json，静默检查接入 AgentAppRoot 与设置页；待真机验证 |
| 6 | Photo Picker 失败降级补强（合并本地 MediaStore 回查） | 🚧 | 已合并 flat 降级/缓存兜底/编码兜底并保留本地 MediaStore 回查，编译通过；待真机验证 |
| 7 | 崩溃浮窗（`:crash` 独立进程 CrashOverlayService） | 🚧 | 已移植并编译通过；待真机验证 |
| 8 | 液态玻璃主题（AgentOverlaySurfaceStyle / ChatChromeStyle） | 🚧 | 已移植 ChatChromeStyle + AgentOverlaySurfaceStyle 并接入输入栏玻璃描边与设置开关；编译通过；悬浮胶囊沿用本地上游多态拖拽模型；待真机验证 |
| 10 | `eta-video` 视频播放卡片 | 🚧 | 已移植 EtaVideoCard/解析器/文档块/样式/字符串/测试并编译通过；待单测与真机验证 |
| 11 | 界面缩放 75–120% + 回车发送（本地已有 80–110% 缩放，做合并） | 🚧 | 缩放范围扩到 75–120%、关键刻度同步；回车发送开关与硬件键/IME 处理已接入输入栏；编译通过；待单测与真机验证 |
| 12 | 定时任务 dispatch 修复（advanceScheduleOnDispatch） | 🚧 | 已合入 Dao/Repository/Runner 与 flat 单测，编译通过；待真机验证 |
| 14 | `ask_user_question` 内联选择卡 | 🚧 | 已移植模型/执行器/卡片/AgentLoop 暂停/工具登记/摘要/字符串/测试并编译通过；待单测与真机验证 |
| 15 | 多桌面图标与自定义快捷方式 | 🚧 | 已移植 8 套图标资源、manifest 8 个 activity-alias、AppIconManager/Catalog/CustomShortcutHelper、设置页入口并编译通过；待真机验证 |
| 16 | doctor 自助排障 | 🚧 | 已移植 SelfHelpDoctorScreen、内置 eta-flat-doctor skill（文案/链接改为 Eta 自有）、设置页入口并编译通过；待真机验证 |
| 17 | 悬浮胶囊布局策略、开屏建议、overlay 样式 | 🚧 | 空屏建议目录/模式/隐藏问候已移植并接入聊天空态与设置页；悬浮胶囊布局策略本地上游已有等价多态拖拽/磁吸模型故不重复搬；overlay 液态玻璃表面样式已接输入栏；待真机验证 |
| 24 | 选中引用（v4.1.0） | 🚧 | 已移植 ChatMessageFormatting 与文本选区「引用追问」菜单、QuotedMessageUi/状态/输入栏引用条/提交前缀、HomeScreen/AgentAppRoot 接线；编译通过；待单测与真机验证 |
| 25 | 消息时间戳（v4.1.0） | 🚧 | 已加 created_at 列迁移（eta.db v42）、UI 模型 createdAt、气泡时间显示与设置开关；编译通过；待真机迁移验证 |

## 二、碰数据库的移植项

| # | 项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 13 | Token 用量面板替换本地用量页，eta.db v43 迁移 `usage_events` 历史数据 | 🚧 | 已移植 TokenUsageEntities/Dao/Repository/Screen 与测试，替换旧用量页并删除旧 UsageStatsScreen/Repository/Heatmap；eta.db v43 建表并一次性迁移 usage_events 历史行（entry_key=usage-event-<id>），运行结束写账本；编译通过；待单测与真机验证 |

## 三、DIFF 文件比对合并

| # | 文件/项目 | 状态 | 证据 / 备注 |
|---|---|---|---|
| 18 | 项目 UI 三件套（MoveToProjectSheet / ProjectEditorSheet / ProjectEmptyChatState / ProjectRunContextTest） | ⬜ | |
| 19 | `agent/terminal/files/FileActivityPayload.kt` | ⬜ | |
| 20 | `ui/components/chat/FileActivityCard.kt` | ⬜ | |
| 21 | `ui/components/chat/ContextCompactionSheet.kt` | ⬜ | |
| 22 | `ui/components/DirectoryBrowserDialog.kt` | ⬜ | |
| 23 | `ui/screens/projects/ProjectWorkingDirSection.kt` | ⬜ | |
| 26 | `AgentConsolidatedToolsTest.kt` | ⬜ | |

## 四、验证记录

- [ ] 每批 `./gradlew --offline :app:compileDebugKotlin`
- [ ] 相关单测
- [ ] 关键路径真机装包验证
- [ ] 最终汇总提交

## 五、返工与跳过说明

（暂无）
