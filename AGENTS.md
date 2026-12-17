# Eta 项目指南

> 给接手这个仓库的 agent 看。用户是逻辑型思维，下面「工作方式」那一节比技术细节更重要。
>
> 先读项目文档目录的 `ETA总模型.md` 建立全局印象，再回来看这份规则。

---

## 一、工作方式（最重要）

**做功能块，先搭模型，再按模型实现。不许跳过。**

具体要求：

1. **先出模型**：数据结构、状态机、读写流程、边界与失败路径。写到文档里，不要只在对话里说。
2. **用户审过再动手**。模型没定就写代码，等于替用户做决定，他看不懂也改不动。
3. **实现要能对回模型**。代码里哪一段对应模型第几节，自己心里要有数；对不上就是模型没想清楚。
4. **模型放在项目文档目录**，不要散在对话里。当前的设计文档在 `/storage/emulated/0/eta/eta单对话助理/`，按板块分子目录，`README.md` 是索引。
5. **每个功能块配一份进度文档**。模型写完就建，不要等做到一半才补。
   放在同一板块目录里，文件名 `<功能块>-进度.md`。
6. **遇到不对的现象，先取证，不许猜。**

   - 界面 / 渲染问题：先装**可见探针**，把尺寸、状态、错误直接打在屏幕上，拿到真实数字再改。一次只改一个变量，改完要能说清哪个数字变了。
   - 逻辑问题：先加日志或写复现用例，看到失败再动手。
   - 外部行为不确定（WebView 设置、系统 API、第三方库）：先查官方文档或源码，不凭印象。
   - 猜着改的代价是来回几轮，每次都要用户装包截图；取证一次就够。
   - 每次使用探针或者以某种方式取证之后，获得了可靠证据，修复问题之后必须清楚干净探针相关代码，以保证项目的干净
7. **进度文档的规矩**：
   - 任务拆到可验收的粒度，一条能说清「做完了长什么样」
   - 状态只有四种：`⬜ 未开始`、`🚧 进行中`、`✅ 已完成`、`⏭ 已跳过`
   - 标 ✅ 必须同时给证据：commit 号、编译结果、测试名、截图、数据库查询
   - **编译通过不算完成**，真机行为才算
   - 明确不做的标 `⏭ 已跳过` 并写原因，不要留成 `⬜` 假装还有计划
   - 返工了保留原记录，追加一行原因

一句话：**先让用户看懂，再让代码跑起来。**

---

## 二、项目结构

```
app/src/main/kotlin/io/github/mangi/eta/
├── agent/              业务能力，按领域分
│   ├── accessibility/  无障碍服务
│   ├── browser/        浏览器控制
│   ├── device/         设备控制
│   ├── memory/         记忆上下文
│   ├── model/          模型层、上下文、工具目录
│   │   ├── catalog/    各组工具的 schema
│   │   └── provider/   各家 provider 适配
│   ├── roleplay/       角色扮演
│   ├── runtime/        执行编排 + ipc
│   ├── scheduler/      定时任务
│   ├── skill/          技能
│   ├── subagent/       子 agent
│   ├── terminal/       终端
│   └── voice/          语音助手（浮层、ASR、TTS）
├── config/             偏好与配置
├── core/               基础设施（trace、日志）
├── data/
│   ├── db/             Entity + Dao
│   ├── repository/     仓库
│   └── trace/          轨迹存储
├── hook/               系统 hook，按平台分（hyperos / system / colordirect / aimemory / google / support）
└── ui/                 界面
```

---

## 三、运行时骨架

三个入口共用一条执行路径，分叉只有一个点：

```
App / 语音 / 定时
   └─ AgentRuntimeClient ──Messenger+Bundle──> AgentRuntimeService
        → RuntimeRunRegistry（准入：最多 8 个 run，同会话严格串行）
        → AgentRuntimeRunExecutor（每个 run 一条裸线程）
        → AgentModelClient + AgentLoop + 工具
        → 终态先落 outbox，入口落库后 ACK 才删
```

**三处不许绕开**：

- 按入口分叉行为 → 只改 `AgentRunProfile.resolve(source)`，别在 executor 里加 if。
- 改对话消息 → 只有 `AgentContextSession` 能改 `messages`，其他任何地方只读。
- 加工具 → 见下面四条。

**加一个工具要同步四处**：

1. `agent/model/catalog/AgentXxxToolCatalog.kt` 定义 schema，并在 `AgentToolCatalog.build` 里装配
2. `AgentToolRequirements` 声明权限档（Root / 无障碍 / GUI / 需观察），否则能力投影会漏掉或错放
3. `AgentLocalTools` 加执行分支
4. `AgentTraceFormatter.summarizeArguments` 加参数摘要——**最容易漏**，漏了轨迹里只显示「准备执行」加空内容，用户看不出模型到底传了什么

目录运行时只增不减：定下来之后不要中途改，否则前缀缓存整段失效。

全局理解（进程 / run / 上下文 / 能力 / 数据 / 死代码）见 `ETA总模型.md`。

---

## 四、构建与验证

```sh
./gradlew :app:assembleDebug            # 打 debug 包
./gradlew :app:assembleRelease          # 打 release（R8 开启）
./gradlew :app:testDebugUnitTest --tests "io.github.mangi.eta.agent.model.*"
```

- **`local.properties` 必须有** `sdk.dir=/data/data/com.termux/files/home/android-sdk`，否则报 SDK not found。
- **改 `assets/mermaid/mermaid_preview.html` 之后必须跑** `scripts/check-mermaid-js.sh`。这个文件是纯文本资源，Kotlin 编译器看不见，改坏了不会编译失败，只会让 WebView 里整段脚本解析失败——表现为图空白且没有任何报错。脚本用 esprima 真解析一遍；首次使用需 `python3 -m venv .venv-jscheck && .venv-jscheck/bin/pip install esprima`。
- 打包后用 `apksigner` 签名，keystore 在 `~/eta-release.jks`。debug 包用 debug keystore，两者不能互相覆盖安装。
- 真机验证优先于一切静态检查。

### 电脑端（Windows）编译

手机编不动时在 Windows 上编。工具链**不在仓库里**，在 `C:/Users/buan/eta-toolchain/`（JDK 25 + Android SDK + Gradle 9.9.3），`local.properties` 已指向它。

```sh
export JAVA_HOME="C:/Users/buan/eta-toolchain/jdk"
/c/Users/buan/eta-toolchain/gradle-9.9.3/bin/gradle \
  -I build/toolchain/mirrors.init.gradle \
  -Pandroid.overridePathCheck=true \
  -Pkotlin.daemon.jvmargs="-Xmx4g" --max-workers=8 \
  -Dorg.gradle.jvmargs="-Xmx6g -XX:MaxMetaspaceSize=1g" \
  :app:assembleDebug
```

四个必踩的坑（2026-12-11 实测，首次全绿 7m51s）：

| 坑 | 处理 |
|---|---|
| 工程路径含中文（`E:/开发项目/Eta`），AGP 9.5.3 直接拒编 | `-Pandroid.overridePathCheck=true`，不要为此挪目录 |
| `services.gradle.org` SSL 断流、`dl.google.com` 只有 37KB/s | gradle 发行版从 `mirrors.cloud.tencent.com/gradle/` 下；SDK 包从 `mirrors.cloud.tencent.com/AndroidSDK/` 下 zip 手动解压，**别用 sdkmanager**（新 CLI 不认 `SDK_TEST_BASE_URL`） |
| 依赖慢 | `-I build/toolchain/mirrors.init.gradle` 把阿里云镜像插到 google/mavenCentral 前面；不改 `settings.gradle.kts`，那份手机端也在用 |
| 缺 SDK 许可 | `sdk/licenses/android-sdk-license` 写三个 hash（24333f8a… / 8933bad1… / d56f5187…）即可，新版 CLI 的 `--licenses` 已失效 |

装的是 `platforms;android-37.2` + `build-tools/37.0.0` 和 `36.0.0`（AGP 默认要 36）+ `platform-tools`。
**没装 NDK**：`jniLibs` 是预编译 so，`assembleDebug` 不需要它。

### 界面操作强化模块（display_core）

- 模块源在仓库根 `module/`（`module.prop` / `service.sh` / `uninstall.sh` / `profile.properties` / `src/display/core/*.java`），另有 `app/src/main/assets/operation_enhance/{module.zip,manifest.json}` 内置资产。
- 改模块源码或版本后重打包：`sh scripts/build-operation-enhance-module.sh`（javac + SDK d8 + python zip，输出 asset 与 sha256 manifest）。
- daemon 通过 `app_process` 运行，需要从 `system_server` 的 `/proc/<pid>/environ` 导入 `ANDROID_*` 与 `BOOTCLASSPATH`；`service.sh` 负责导出并在拉起后立即 `exit 0`。
- Eta 侧合约/客户端/安装仓库在 `agent/device/enhance/`；控制页在 `ui/screens/enhance/OperationEnhanceScreen.kt`；运行时由 `RootShellDeviceController` 的 `OperationEnhanceRuntime` 选择模块/无障碍回退通道。

### 已知环境限制

**Robolectric 在这台机器上跑不了**（`UnsatisfiedLinkError`，Termux aarch64 没有 native runtime）。

受影响的是 `data.*`、`agent.runtime.ipc.*`、`agent.skill.*` 这几批测试，永远是红的，**不是代码坏了**。纯 JVM 测试（`agent.model.*`、`ui.model.*`）正常。

判断方法：看报错是不是 `UnsatisfiedLinkError`。

**`androidx.sqlite:sqlite-bundled` 的 native 库同样加载不了**（同一个 `UnsatisfiedLinkError`）。
它只随 Android ABI 打包，JVM 单测里 `BundledSQLiteDriver().open(":memory:")` 直接炸。
所以 `memory.db` 的迁移与 FTS 触发器**没法用 JVM 单测覆盖**，只能靠 instrumented test 或真机。
`MemoryDatabase.migrateToV2` / `createFullTextSearch` 保持 `internal` 就是为了这个——换到能跑的环境直接调。

---

## 五、数据库

当前版本 **44**，迁移链（只列近几条，完整 30 级见 `EtaDatabase.kt`）：

```
30 → 31   conversation_messages.sources_json（上游）
31 → 32   usage_events（用量统计）
32 → 33   trace_spans / trace_golden_paths（轨迹）
          + 幂等补齐旧库缺失的 sources_json
33 → 34   空迁移。记忆条目化原本计划进主库，后改到独立 memory.db
34 → 35   删掉 v34 可能残留的 memory_entries / memory_audit / memory_fts
35 → 36   （上游）subagent_sessions 等
36 → 37   补 projects 表、conversations.project_id、provider_models 新列，
          幂等建 usage_events / trace_spans / trace_golden_paths
          —— 上游与本地各占过一遍 32–35，这条把两条路径并到 37
```

> `MIGRATION_36_37` 用 `CREATE TABLE IF NOT EXISTS` + `PRAGMA table_info` 判断加列，
> 两条路径（老本地库缺 projects、上游库缺 usage/trace）各跑两遍均零结构变化。

共 24 张表，`<6` 的老库走 `fallbackToDestructiveMigration` 直接清空（历史包袱，不是设计）。

```
37 → 38   上下文温层归档 context_episodes / context_archive_entries（FK 挂 conversations，级联删）
38 → 39   显式约束账本 context_constraints（来源消息 id + 版本）
39 → 40   温层条目补 source_first_message_id / source_last_message_id / generator_version
40 → 41   温层条目补 covered_turn_ids（turn 身份）
41 → 42   conversation_messages 补 created_at（消息时间戳）
42 → 43   token_usage_ledger（Token 用量账本），并把 usage_events 历史行一次性迁入
43 → 44   provider_models 补 max_output_tokens_override（模型最大输出长度覆写）
```

**加表或加列前先看这条链**，版本号一旦被占用不能复用。曾经因为上游和本地同时占用 v31 出过一次事故，补偿迁移就是那次留下的。

`EtaDatabase.get(context)` 是单例入口，数据库文件 `eta.db`。

**记忆是独立的库**：`MemoryDatabase.get(context)` → `memory.db`，用
`androidx.sqlite:sqlite-bundled`（自带 SQLite）。原因：系统 SQLite 不一定编了
fts5，而给 Room 设 `BundledSQLiteDriver` 会要求重写主库全部历史迁移。

记忆库当前 **v3**（v1 只有基础条目字段）：

```
1 → 2   importance / strength / expires_at / pinned 四列
        + last_hit_at、hit_count 清零（v1 记的是「注入」，语义不同）
        + 更新触发器从裸 AFTER UPDATE 收窄到 OF content
2 → 3   memory_edges 联想边表 + a、b 各一个索引（全部 IF NOT EXISTS）
```

表：`memory_entries`（kind / confidence / importance / strength / expires_at /
pinned / status / valid_to / superseded_by / revision）、`memory_audit`（只记事件不记内容）、
`memory_fts`（FTS5 trigram + 三触发器）、
`memory_edges`（无向单行，强制 `a < b`；kind = semantic / hebbian / explicit）。
读注入在 `MemoryInjectionBuilder`（`build` 取数含图臂、`assemble` 纯函数），写通过
`MemoryRepository.forScope(scope)`，启动时 `MemoryMaintenance` 归档 + 剪弱边。
共激活由 `recordCoactivation` 记赫布边，公式全在 `agent/memory/MemoryEdgeMath`
（纯函数，`MemoryEdgeMathTest` 覆盖）。
`class`（rule / observation / guess）**不落库**，由 `kind` 派生。

**人格系统已删除**（2026-12-11）：方向转向个人 AI 助理，`persona.db`
与 `agent/persona/` 全包已移除，代码里不再有任何调用。设备上残留的 `persona.db`
文件可以随时删。

---

## 六、命名约定

`agent/` 下 92 个类以 `Agent` 开头，这是主流。领域子包用自己的前缀（`Skill*`、`Speech*`、`Scheduled*`、`Mcp*`）。

**后缀是职责，不是装饰**：

| 后缀 | 含义 |
|---|---|
| `Entity` / `Dao` | Room 实体与查询 |
| `Repository` | 对外的数据访问 |
| `Store` | 进程内状态持有 / 文件存储 |
| `Catalog` | 静态目录（工具、技能） |
| `Provider` | 能力提供者 |
| `Policy` | 判定规则，无 IO |
| `Executor` | 执行器 |
| `Session` | 一次生命周期 |
| `Codec` | 序列化 |
| `Controller` | 协调者 |
| `Registry` | 注册表 |
| `Resolver` | 解析 / 选择 |
| `Reducer` | 状态归约 |
| `Hooks` | 一组 hook |

**不用** `Impl`、`Util`、`Helper`。职责说不清才会用这些词，说明设计还没想明白。

可见性默认 `internal`，只在需要跨包或测试时才 public。

---

## 七、几条硬约束

- **`core/` 是对外契约层**（trace、日志），改它的接口前先确认所有调用方。
- **工具 schema 是每轮固定开销**：实测 124 个工具 60,526 字符 / 约 21.8K token（无 Root 74 个 15K、最小配置 46 个 6.3K）。改 schema 前先想清楚，回归看 `build/tool-schema-size.txt`。
- **前缀缓存按字节匹配**：任何让系统提示或工具目录在会话中途变化的改动，都会废掉整段缓存。
- **记忆分作用域**：`main` / `assistant` / `roleplay:<id>`，查询必须带 scope，不能靠调用方自觉。
- **Xposed hook 按平台与目标分目录**（`hyperos` / `system` / `colordirect` / `aimemory` / `google` / `support`），新增平台照 `hook/hyperos` 的结构来。
- **数据层大多是软关联**：真外键只有四组——消息/checkpoint 挂会话、run 事件挂 run、模型挂服务商、执行记录挂定时任务。`usage_events.conversation_id`、`agent_text_chunks.owner_id`、`trace_*` 全是字符串软关联，删数据时要自己维护一致。大文本走 `agent_text_chunks` 旁路（主表只存 `@ref:count:length`），靠每张 owner 表的 `AFTER DELETE` 触发器清理——**加新的 owner 表必须同时加触发器**（`EtaDatabase.createTextChunkCleanup`）。
- **备份是窄口子**：`EtaBackupRepository` 只覆盖服务商、模型、会话、消息、checkpoint、主 `MEMORY.md`、角色库。**不含 `memory.db`**、用量、轨迹、定时任务、MCP、技能开关、通知历史。换机时条目化记忆会全丢。
- **这些是死代码，别当成能用**：`TraceRepository.learnGoldenPath` 无调用方（`trace_golden_paths` 恒空，对比恒返回 null）、`TraceRepository.prune` 无调用方（30 天保留没生效）、`AgentRunProfile.contextProfile` / `toolProfile` 无人读取、`BrowserPayloadLimiter` 的 `content_source` / `network_policy` / `risk_challenge` 从没被写过。

---

## 八、当前重点

上下文管理与语音助理的单窗口改造。

设计文档：`/storage/emulated/0/eta/eta单对话助理/`，按板块分文件夹，`README.md` 是索引。

```
00-总览/        ETA总模型（全局地图，先看这份）、项目方案设计、项目总ADR、架构对照、进度对照与追踪
01-上下文/      上下文组成结构、上下文压缩切点模型与进度、思维结构
02-记忆/        记忆模型、记忆架构、记忆星云（模型/进度/对照）
03-人格/        人格模型 v4.1、v4审核、v3归档、人格进度、生活区界面模型
04-语音助理/    原生助理设计、行为规范、电源键按住说话（模型/进度）、助手界面进度
05-富渲染/      Markdown与富态渲染模型、富渲染进度、移植记录
06-无感操作/    无感操作模型、学习通检测面分析
07-特权对话/    模型与进度
08-浏览器/      浏览器-现状盘点
```

每个板块里 `*模型.md` 是设计、`*进度.md` 是做到哪了。**先看进度，再翻模型。**

改动前先读 `00-总览/进度对照与追踪.md` 和对应板块的进度文档，那里写着哪些已经验证、哪些是跳过的。
