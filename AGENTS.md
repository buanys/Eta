# Eta 项目指南

> 给接手这个仓库的 agent 看。用户是逻辑型思维，下面「工作方式」那一节比技术细节更重要。

---

## 一、工作方式（最重要）

**做功能块，先搭模型，再按模型实现。不许跳过。**

具体要求：

1. **先出模型**：数据结构、状态机、读写流程、边界与失败路径。写到文档里，不要只在对话里说。
2. **用户审过再动手**。模型没定就写代码，等于替用户做决定，他看不懂也改不动。
3. **实现要能对回模型**。代码里哪一段对应模型第几节，自己心里要有数；对不上就是模型没想清楚。
4. **模型放在项目文档目录**，不要散在对话里。当前的设计文档在 `/storage/emulated/0/eta/eta单对话助理/`。
5. **每个功能块配一份进度文档**。模型写完就建，不要等做到一半才补。
   放在模型文档旁边，文件名 `进度对照与追踪.md` 或 `<功能块>-进度.md`。
6. **进度文档的规矩**：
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
├── hook/               系统 hook，按 OS 分（hyperos / coloros / google / oplus）
└── ui/                 界面
```

---

## 三、构建与验证

```sh
./gradlew :app:assembleDebug            # 打 debug 包
./gradlew :app:assembleRelease          # 打 release（R8 开启）
./gradlew :app:testDebugUnitTest --tests "io.github.mangi.eta.agent.model.*"
```

- **`local.properties` 必须有** `sdk.dir=/data/data/com.termux/files/home/android-sdk`，否则报 SDK not found。
- 打包后用 `apksigner` 签名，keystore 在 `~/eta-release.jks`。debug 包用 debug keystore，两者不能互相覆盖安装。
- 真机验证优先于一切静态检查。

### 已知环境限制

**Robolectric 在这台机器上跑不了**（`UnsatisfiedLinkError`，Termux aarch64 没有 native runtime）。

受影响的是 `data.*`、`agent.runtime.ipc.*`、`agent.skill.*` 这几批测试，永远是红的，**不是代码坏了**。纯 JVM 测试（`agent.model.*`、`ui.model.*`）正常。

判断方法：看报错是不是 `UnsatisfiedLinkError`。

**`androidx.sqlite:sqlite-bundled` 的 native 库同样加载不了**（同一个 `UnsatisfiedLinkError`）。
它只随 Android ABI 打包，JVM 单测里 `BundledSQLiteDriver().open(":memory:")` 直接炸。
所以 `memory.db` 的迁移与 FTS 触发器**没法用 JVM 单测覆盖**，只能靠 instrumented test 或真机。
`MemoryDatabase.migrateToV2` / `createFullTextSearch` 保持 `internal` 就是为了这个——换到能跑的环境直接调。

---

## 四、数据库

当前版本 **33**，迁移链：

```
30 → 31   conversation_messages.sources_json（上游）
31 → 32   usage_events（用量统计）
32 → 33   trace_spans / trace_golden_paths（轨迹）
          + 幂等补齐旧库缺失的 sources_json
```

**加表或加列前先看这条链**，版本号一旦被占用不能复用。曾经因为上游和本地同时占用 v31 出过一次事故，补偿迁移就是那次留下的。

`EtaDatabase.get(context)` 是单例入口，数据库文件 `eta.db`。

**记忆是独立的库**：`MemoryDatabase.get(context)` → `memory.db`，用
`androidx.sqlite:sqlite-bundled`（自带 SQLite）。原因：系统 SQLite 不一定编了
fts5，而给 Room 设 `BundledSQLiteDriver` 会要求重写主库全部历史迁移。

记忆库当前 **v2**（v1 只有基础条目字段）：

```
1 → 2   importance / strength / expires_at / pinned 四列
        + last_hit_at、hit_count 清零（v1 记的是「注入」，语义不同）
        + 更新触发器从裸 AFTER UPDATE 收窄到 OF content
```

表：`memory_entries`（kind / confidence / importance / strength / expires_at /
pinned / status / valid_to / superseded_by / revision）、`memory_audit`（只记事件不记内容）、
`memory_fts`（FTS5 trigram + 三触发器）。
读注入在 `MemoryInjectionBuilder`（`build` 取数、`assemble` 纯函数），写通过
`MemoryRepository.forScope(scope)`，启动时 `MemoryMaintenance` 归档一次。
`class`（rule / observation / guess）**不落库**，由 `kind` 派生。

---

## 五、命名约定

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

## 六、几条硬约束

- **`core/` 是对外契约层**（trace、日志），改它的接口前先确认所有调用方。
- **工具 schema 是每轮固定开销**：125 个工具约 21K token，改 schema 前先想清楚。
- **前缀缓存按字节匹配**：任何让系统提示或工具目录在会话中途变化的改动，都会废掉整段缓存。
- **记忆分作用域**：`main` / `assistant` / `roleplay:<id>`，查询必须带 scope，不能靠调用方自觉。
- **Xposed hook 按 OS 分目录**，新增平台照 `hook/hyperos` 的结构来。

---

## 七、当前重点

上下文管理与语音助理的单窗口改造。

设计文档：`/storage/emulated/0/eta/eta单对话助理/`

```
项目方案设计.md      方向与取舍
项目总ADR.md         架构决策记录
上下文组成结构.md    分层与流转
思维结构.md          决策与流程
行为规范.md          权限与开口边界
记忆模型.md          条目化记忆的完整设计
原生助理设计.md      独立边界（共用内核、策略独立）
架构对照.md          现状 → 目标
进度对照与追踪.md    做到哪了，验证过没有
```

改动前先读 `进度对照与追踪.md`，那里写着哪些已经验证、哪些是跳过的。
