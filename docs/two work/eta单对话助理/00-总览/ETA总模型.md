# ETA 总模型

> 实测基线：commit `1e189332`，2026-12-05。
> 这份文档的定位是**地图**，不是手册。它只说四件事：ETA 由哪些部分组成、一次请求怎么流过、状态存在哪、哪里现在是坏的。
> 细节不在这里重复，每节末尾指到对应的专门文档。
>
> 现有的十三份文档是一层层长出来的方案，彼此引用，单看任何一份都拼不出全局。这一份把它们串起来。

---

## 一、它是什么

三句话：

**一个常驻的 agent 运行时**——跑在手机上的主进程里，被 App 界面、语音浮层、定时任务三个入口调用，统一执行「模型思考 + 工具调用」的循环。

**一套能力注册表**——124 个工具覆盖设备控制、屏幕操作、终端、文件、网络、记忆、技能、子代理、MCP，每个工具有自己的权限门槛和可用性判定。

**一条上下文流水线**——系统提示按十段拼装、历史按需压缩、记忆分两处注入，全部围绕一个目标设计：让模型请求的前缀尽可能逐字节稳定，好让缓存命中。

规模：`eta.db` 35 版 21 张表，`memory.db` 独立一库，`AgentAppState` 单文件 2865 行，工具目录全量 124 个约 21.8K token。

---

## 二、进程与边界

```mermaid
flowchart TD
  subgraph 入口进程
    UI[App 界面<br/>AgentAppState]
    V[语音浮层<br/>overlay service]
    S[定时触发器<br/>AlarmManager]
  end
  UI --> C[AgentRuntimeClient]
  V --> C
  S --> C
  C -->|Messenger + Bundle| R[AgentRuntimeService<br/>主进程]
  R --> X[AgentRuntimeRunExecutor<br/>每 run 一条线程]
  X --> M[模型]
  X --> T[工具]
  R --> F[AgentExecutionService<br/>前台通知 + lease]
```

三个事实：

**跨进程用 Messenger，不是 AIDL。** `RunRequest` 与事件都是 Bundle，校验 `sendingUid == myUid`。连接空闲 30 秒就解绑。

**执行服务和前台服务是分开的两个。** `AgentRuntimeService` 干活，`AgentExecutionService` 只负责前台通知和租约（specialUse 类型）。这么分是因为前台通知的生命周期要跟着 run，而不是跟着服务存活。

**只有入口进程有状态。** 执行进程不持有 UI 状态，事件流回入口侧由 `AgentAppState` 投影成界面和落库。语音浮层是全 App 唯一一个自己写消息表的地方（不经过 `AgentAppState`）。

---

## 三、一次 run 的生命周期

```mermaid
stateDiagram-v2
  [*] --> 准入: RunRequest
  准入 --> 排队: 同会话有前任
  排队 --> 执行
  准入 --> 执行
  执行 --> 提交: 产出终态
  执行 --> 中断: cancel / binder 死亡
  提交 --> [*]: outbox 落盘
  中断 --> [*]
```

七个站点，每个都有明确的失败行为：

**准入**（`RuntimeRunRegistry`）：最多 8 个并发 run；同一会话严格串行，后来者要么等前任排空，要么直接被拒 `CONVERSATION_BUSY`；外部来源（语音、定时）可以顶掉前一个。

**执行**（`AgentRuntimeRunExecutor`）：在裸线程上阻塞跑。依次做：建 checkpoint（仅 `agent_ui` 来源）、取技能与记忆、拿 GUI 控制权、装配工具、调 `AgentModelClient`。

**循环**（`AgentLoop`）：每轮先 `prune()` 再 `compact()`，然后发请求；拿到流式增量后落 assistant 消息，执行工具批，把结果作为 `role=tool` 追加。

**终态**（`AgentRuntimeSession`）：`RUNNING → COMMITTING → TERMINAL` 原子切换，只允许一个终态。

**投递**（outbox）：结果先落 `runtime_results` 表，再发回入口；入口落库成功后 ACK，才删除。这是「宁可重投也不丢」的选择。

**恢复**（`AgentRunRecoveryCoordinator`）：下次开 App 用 checkpoint + outbox + active 三方对账，分别判「已完成 / 重挂 / 中断」。两个服务都是 `START_NOT_STICKY`——进程被杀不重放，只在下次启动时对账。

**取消**：走 `AgentRunController` 的锁与条件变量。`stop` 必须能越过操作锁，否则唤不醒正在等导航的工具调用。

---

## 四、上下文模型

这是整个系统最精细的部分，也是最容易改坏的部分。

```mermaid
flowchart LR
  subgraph 前缀
    S[system × 10 段]
    TL[工具目录]
  end
  subgraph 历史
    H[已发过的消息]
    U[本轮 user<br/>画像 + 召回 + 原文]
  end
  S --> TL --> H --> U
```

**系统提示是十段拼起来的**，顺序固定：配置提示 → 核心规则 → 终端段 → 托管搜索 → 浏览器 → 子代理 → 角色人设 → 记忆规矩 → 技能索引 → 额外上下文。段的有无由开关决定，一旦定了，会话内只有 Root 授权状态翻转才会整体重建。

**容易变的东西一律不进系统提示。** 用户画像和本轮召回的记忆拼在本轮 user 消息里；语音的屏幕上下文只存在于请求投影，不落持久上下文；工具的截图结果也不进历史（provider 不支持时插一条伪 user 消息，回合结束删掉）。

**窗口与压缩**：窗口取模型配置，缺失按 128K 兜底；输入达到 85% 触发完整压缩。压缩前先跑微压缩——纯本地、不发请求，把旧工具结果改写成占位符，但**先算缓存账**：如果切点之后要重写的代价大于收益，就不动。

**压缩只从最老的一端连续折叠**，且必须落在完整工具批次的边界上。压缩产物是一条 assistant 摘要消息带 `fold-N` 归档号，原文永远留在会话消息表里，需要时可让模型调 `conversation_history` 取回。

**唯一改写 `messages` 的地方是 `AgentContextSession`。** 其他任何地方都只读。

> 细节：`上下文组成结构.md`、`思维结构.md`、`记忆模型.md`

---

## 五、能力模型

三套注册表各管一件事，不要混：

```mermaid
flowchart LR
  C[AgentToolCatalog<br/>管 schema] --> P[capabilities 投影<br/>Root / 无障碍 / 授权]
  P --> L[AgentLocalTools<br/>管执行]
  L --> R[RoutingToolExecutor<br/>mcp_ 前缀分流]
```

**目录是构建期定死的**：124 个工具按开关分组拼出来，再按 Root、无障碍、系统授权过滤。运行中只增不减——Root 状态不变就不重建，因为重建会废掉整段前缀缓存。

**执行前再核一次权限**。目录里有没有和执行时让不让做是两件事，中间可能隔着几十秒和一次状态变化。

**四种能力有各自的挂载方式**：

- 技能：不是工具，是「按索引调阅的知识」。系统提示里只放 id、名称、描述，正文靠 `skills_read` 取。
- 子代理：从零上下文启动，独立 controller，工具白名单过滤，禁止 GUI、浏览器、递归派发、写记忆。主 agent 只拿到它最后一条消息加一个 resume 提示。
- MCP：只有 HTTP，每次 run 开始时冻结一份快照，工具名带服务器前缀与哈希。
- 定时任务：不另开执行栈，AlarmManager 触发后构造 `RunRequest`，回到同一个 runtime。

**GUI 有单所有者队列。** `GuiControlCoordinator` 用代次（generation）标记观察，旧观察在控制权易手后立即失效；用户接管会 pause，释放后必须重新观察。

**终端是 su/sh + 持久 PTY**，不是 Termux。Root 已授权走 `su -c`，否则就是 App 自己的 UID 权限。

> 细节：`行为规范.md`、`原生助理设计.md`、`架构对照.md`、`浏览器-现状盘点.md`

---

## 六、数据模型

```mermaid
flowchart TD
  E[(eta.db v35<br/>21 表)] --> A[会话树]
  E --> B[运行时 run]
  E --> C[配置与目录]
  E --> D[用量 / 轨迹]
  M[(memory.db v2<br/>FTS5)] --> N[记忆条目]
  F[(filesDir)] --> G[Markdown 快照 / 技能 / 工作区]
```

**三个库，各管一段生命周期**：

`eta.db` 是主库，35 版、21 张表、30 级迁移。低于 v6 的库直接破坏式清空——这是历史包袱，不是设计。

`memory.db` 独立成库，用 `BundledSQLiteDriver` 自带 SQLite，因为系统 SQLite 不一定编了 fts5。条目与 Markdown 快照并存：快照是导入源，导入后冻结。

`eta_notification_history.db` 只存通知，7 天 / 1000 条。

**真正的外键只有四组**：消息与 checkpoint 挂会话（CASCADE）、run 事件挂 run、模型挂服务商、执行记录挂定时任务。其余全是字符串软关联——`usage_events.conversation_id`、`agent_text_chunks.owner_id`、`trace_*` 与会话完全没有关系。

**大文本统一走旁路**。超过阈值的正文不存主表，只存 `@ref:count:length` 引用，真正的分块在 `agent_text_chunks` 里，靠每张 owner 表的 `AFTER DELETE` 触发器清理。这解决了 Room 单行上限，代价是任何 JOIN 都拿不到完整正文。

**备份是个有意的窄口子**。单文件 JSON、`schemaVersion=4`，只覆盖：服务商、模型、会话、消息、checkpoint、选中状态、主 `MEMORY.md`、角色库。**不覆盖**：用量、轨迹、定时任务、MCP、技能开关、`memory.db` 的条目、通知历史、各类密钥。导入是全量替换，单事务，失败回滚。

> 细节：代码即文档——`EtaDatabase.kt` 的迁移链注释比任何文档都准。

---

## 七、三条入口，一个执行器

| | App 聊天 | 语音助理 | 定时任务 |
|---|---|---|---|
| source | `agent_ui` | `eta_voice` | `scheduled_task` |
| 会话 | 用户选的会话 | 固定 `eta_assistant` | 每次一个归档键 |
| 历史 | 从库里读全量 | 自己持有一份 | 不传，从零开始 |
| 记忆作用域 | `main` | `assistant` | `main` |
| 模型配置 | 用户选的 | Runtime 侧默认 | 任务里配的 |
| 额外上下文 | — | 屏幕上下文 | 定时提示段 |

分叉只有一个点：`AgentRunProfile.resolve(source)`，产出三份 profile。这是刻意收口的——之前分叉散在各处，加一个入口就要改五个文件。

**同一套系统提示、同一个执行器、同一套工具**。差异全在参数上，不在代码路径上。

---

## 八、可靠性由四层拼成

单看每一层都不够，四层合起来才是不丢、不重、可恢复：

**重试**：只在一次 provider 请求内，最多 3 次，2s 起指数退避。托管工具一旦开始执行就不重试——重试会重复副作用。

**checkpoint**：仅 `agent_ui` 来源写，每次事件增量落 `runtime_inflight_runs`，带上下文快照。

**outbox**：终态先落盘再投递，入口 ACK 才删。

**对账**：进程被杀不重放（`START_NOT_STICKY`），下次启动用 checkpoint + outbox + active 三方对账，判重挂还是中断。

**前台的 lease**：`AgentExecutionService` 只持有通知与租约，启动失败或服务销毁时 drain 并取消任务，避免「通知还在但没人干活」。

> 这套设计的取向是：**宁可多一次人工重试，也不要静默丢消息或重复副作用。**

---

## 九、已知偏差与死代码

这一节是实测出来的，不是猜的。写在这里是因为它们直接影响你对系统的判断。

**文档与代码不一致（`AGENTS.md` 已过时）**

- 数据库写 v33，实际 **v35**，21 张表。
- hook 目录写 `hyperos / coloros / google / oplus`，实际是 `hyperos / system / colordirect / aimemory / google / support`。
- 工具数量写 125，实际 **124**（21,811 token）。

**有实现、没有调用方**

- `TraceRepository.learnGoldenPath` 全仓无调用者，所以 `trace_golden_paths` 表**恒为空**，`compareWithGolden` 永远返回 null。黄金路径功能只有壳。
- `TraceRepository.prune(30 天)` 也无调用方，轨迹保留策略**没生效**。
- `AgentRunProfile` 的 `contextProfile` / `toolProfile` 两个字段无人读取。
- `BrowserPayloadLimiter` 保留 `content_source` / `network_policy` / `risk_challenge` 三个键，浏览器包里从没写过它们。

**结构性的窄口**

- 备份不含 `memory.db`：迁移到新机，记忆条目全丢，只剩导入时的 Markdown 快照。
- `eta.db` 低于 v6 直接清空，没有任何补救。
- `usage_events`、`trace_*`、`agent_text_chunks` 无外键，靠业务代码维持一致。

**能力落差**

- 浏览器不能执行任意 JS，点击不做遮挡校验，一次只能看 16 个元素。
- 子代理禁止写记忆、禁止 GUI，只能拿最后一条消息。
- MCP 只有 HTTP，没有 stdio。

---

## 十、怎么读

按目的选入口：

想改**上下文或记忆** → 先读 `记忆模型.md`，再看第四节。
想改**语音或单会话** → `原生助理设计.md`、`架构对照.md`，看第七节。
想改**工具或能力** → 第五节 + `行为规范.md`。
想改**浏览器** → `浏览器-现状盘点.md`。
想懂**为什么这么设计** → `项目总ADR.md`（八条决策，每条都有被否的选项）。
想懂**上下文降层的取舍** → `项目方案设计.md`、`思维结构.md`。

一句话原则：**任何让系统提示或工具目录在会话中途变化的改动，都会废掉整段前缀缓存。** 改之前先想清楚这一点。
