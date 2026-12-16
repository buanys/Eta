# 07 · KSU 模块能力底座与防砖/防卡死设计

> 状态：初稿，2026-12-16 用户拍板方向后写。
> 决策：D15 能力底座放 KernelSU 模块 daemon，LSPosed 只保留系统入口；D16 本期禁止任何可能卡砖的落点，并在 P2.0 用安全验收门禁。
> 本文只定义模型与安全门禁，不含已实现代码；未验收前不得把模块装进 `/data/adb/modules/`。

---

## 1. 为什么是 KSU 模块而不是塞进 system_server

| 维度 | KSU 模块 daemon（选） | LSPosed 注入 system_server（不选） |
|---|---|---|
| 普通目标 App 视角 | 看不见（其它 uid 的进程/文件读不到） | 看不见 |
| 能力覆盖 | 一个底座统一承载：常驻 UiAutomation 节点树、evdev 输入、root screencap、设备状态 | 只解决节点树；evdev / screencap 仍然必须另有 root helper |
| 稳定性风险 | daemon 挂了只是功能不可用；不碰启动链路 | 同一进程内 loopback binder/线程/隐藏 API，写坏可能 bootloop |
| 迭代 | 改完重启 daemon / 最多重启手机 | 改模块要重启 system_server / 重启手机 |
| 依赖 | 设备已有 KernelSU root（用户已接管隐藏） | LSPosed scope + system_server 版本适配 |
| shell/root 侧痕量 | 有 root 进程 + dumpsys `Ui Automation` 行 | 少进程痕量，但 `Ui Automation` 行仍在；要藏得再 hook dumpsys |

结论：**KSU 模块做唯一能力底座，LSPosed 只做现有系统入口 Hook，system_server 里不跑自动化。**

---

## 2. 模块布局（中性命名，不放共享存储）

只在自己的模块目录里活动，不创建 `/storage/emulated/0/...` 任何文件：

```
/data/adb/modules/<neutral-id>/
├── module.prop          # id / name 用中性词，不出现 eta / stealth / 隐身等
├── service.sh           # 晚启动阶段，只负责拉起 daemon 后立刻 exit 0
├── uninstall.sh         # 杀 daemon + 清理 run/log（模块卸载时由 KSU 执行）
├── bin/                 # 只读私有可执行文件（native supervisor 或 evdev helper）
├── payload/             # uitree.dex 等 Java payload（权限 0600 root，不进共享存储）
├── run/                 # 0700，socket / pid / 临时文件；启动时重建
└── var/log/             # 0700，日志轮转（≤1MB × 3）
```

硬性约束：

- **禁止**：`system/`、`vendor/`、`post-fs-data.sh`、替换系统文件、overlay 挂载系统分区、内核模块、`init.rc`、SELinux policy、`setprop` 全局属性、修改 `Settings.*`、注册系统服务到全局 Binder。
- 模块目录权限 `0700 root:root`；`run/` 0700；socket 0600；不创建 world-readable 文件。
- 路径、进程名、socket 名全部用中性名（不出现 `UiTreeServer`、`eta_touch`、`隐身` 等原文），且**从共享存储移走**（目标 App 可能有存储权限做 `feature_files` 扫描）。
- `service.sh` 只做：读取系统环境变量、建目录、检查 `disable`/版本号、后台拉起 daemon、**立即 `exit 0`**。绝不能前台等待、循环、`sleep` 过长或阻塞启动。

---

## 3. daemon 进程模型

优先形态：**单常驻 app_process Java daemon** 或 **native supervisor + Java worker**（P2.0 先物理验证权限再定）。

为什么允许两个进程：`UiAutomation` 需要 ART（Java/app_process）；evdev 是否能在 ART 进程（root / ksu 域）直接 `FileOutputStream` 写 `/dev/input/eventN` 与 `screencap` 需要实测。若 SELinux 放行，合为一个；若拒绝，则由 native supervisor 管 evdev，Java worker 只跑节点树，仍然只有 1–2 个进程，不是每次操作起进程。

职责边界：

| 组件 | 职责 | 不做什么 |
|---|---|---|
| supervisor（可选） | 起停 worker、socket、fd 管理、超时/重启退避、日志 | 不加载模型、不读目标 App 内存、不连网、不写系统文件 |
| tree worker | 持有 `UiAutomation`（`connect(flag=1)`），接受 `tree/find`，按坐标返回节点 | 不常驻后台空转；不注册 AccessibilityService；不改 Settings.Secure |
| input worker | 持有 evdev 节点 fd，写协议 B 帧；坐标映射/落点自检；screencap | 不操作非触摸设备；自检不过立即禁用本周期 |
| Eta App 侧 | 通过现有 root 会话连 socket 的薄客户端，暴露给 `agent/device` 能力接口 | 不在 App 进程直接写 `/dev/input`、不重复开 su |

通信：

- Unix domain socket 只在模块私有 `run/`，0700 root；Eta 经现有 root helper（uid 0）连接，服务端用 `SO_PEERCRED` 校验 `uid=0`；不监听 TCP/网络。
- 行协议 JSON（一行一请求/响应）：`ping` / `version` / `capabilities` / `tree` / `find <text>` / `touch tap|swipe|...` / `screencap` / `shutdown`。
- 每条请求带 `id`、超时上限（tree/find ≤ 1s；tap ack ≤ 200ms；screencap ≤ 3s）；最多 1 个客户端连接，帧上限 1MB；未知指令/畸形 JSON 只回错，不退出。
- 退出/重连：客户端断开就释放会话；被迫重启时 stale socket/pid 清理；`version` 不匹配拒绝。

生命周期与退避：

- `service.sh` 启动时做基础自检（文件可执行、socket 目录、环境变量）；任一步失败 → 写一行日志 → `exit 0`，**不影响开机**。
- 守护循环：`accept` 阻塞等待，无忙轮询；worker 崩溃按 1s→5s→30s 退避重启，5 分钟内失败 3 次就停响应（仍不退出 loop，等下次连接/下次开机）；日志轮转。
- 空闲资源目标：RSS ≤ 30MB（单 Java 进程另计 ART 基线）、空闲 CPU ≈ 0、无常驻 wakelock、无定时线程；不做任何网络访问。
- 导入系统环境变量：`ANDROID_ROOT=/system`、`ANDROID_DATA=/data`、`ANDROID_ART_ROOT`、`ANDROID_I18N_ROOT`、`ANDROID_TZDATA_ROOT`、`BOOTCLASSPATH`、`DEX2OATBOOTCLASSPATH`（实测缺这些时 `app_process` 静默退出/abort；可从 `/proc/1/environ` 读取并导出）。若拿不到，daemon 记录 `ENV_MISSING` 并按不可用处理，不重试死循环。

---

## 4. 防砖（bootloop）与防卡死硬门禁

### 4.1 为什么不会卡砖

KernelSU 的启动链只读取 `/data/adb/modules/<id>/` 中的脚本，不替换 boot 镜像/系统分区：

- 模块**不含** `system/`、`vendor/`、内核镜像、SELinux policy、`post-fs-data.sh`；不挂载 overlay 到系统目录；不改任何系统文件 → 不存在“改坏系统分区导致无法开机/卡砖”的路径。
- `service.sh` 最短路径 `exit 0`，后台启动 daemon，绝不阻塞 `late_start`；即使 daemon 死循环/不工作，也不会拖住开机（shell 立即退出，daemon 自身受超时/退避约束）。
- 所有失败都是 fail-open：缺环境、缺 dex、socket 建不起、worker 崩 → 功能不可用，系统其它部分不受影响。
- 支持一键关闭：`touch /data/adb/modules/<id>/disable`（KSU 下次启动跳过 service.sh）或从 KernelSU 管理器禁用/卸载；`uninstall.sh` 杀进程并清 run/log。
- 不改 system_server；不改 LSPosed 作用域；不新增任何启动级 Hook。

### 4.2 防卡死（系统/daemon/卡顿）

- 任何阻塞调用都有超时；worker 调用 `tree/find` 超时就杀 worker 重建，绝不无限等当前进程。
- 单客户端、单线程处理请求（串行队列）；并发请求排队超 2 条直接拒绝，避免内存/线程膨胀。
- UiAutomation 连接独占冲突：若连接失败或 `dumpsys accessibility` 中已存在其它 `Ui Automation`，daemon 不抢、不让系统重启，返回 `UIA_BUSY`；配置超时后由 Eta 显式回退无障碍并报错（D12）。
- 不在 system_server/主线程跑任何逻辑；不在 daemon 里加载模型、不联网、不写外部存储、不后台采样传感器。
- 日志写入上限（总量 3MB/轮转）；异常只 `printStackTrace` 到自己的日志，不写 `System.err` 刷满 logcat。
- 收到 `shutdown`/客户端断开/模块卸载时立即关 socket/fd/worker；`uninstall.sh` 依据 pid 文件精确杀进程（验证 cmdline 是自己的，防误杀）。

### 4.3 安装前/安装后安全验收门禁（P2.0，不过不装模块）

| 编号 | 验收项 | 通过标准 |
|---|---|---|
| G1 | 静态审查 | 模块目录仅 `module.prop`/`service.sh`/`uninstall.sh`/自有 payload/log/run；无 `system/`、`post-fs-data.sh`、init 脚本、SELinux、内核文件、网络端口；`sh -n service.sh uninstall.sh` 通过；路径/进程名中性 |
| G2 | 手动预演（不入模块目录） | 在 `/data/local/tmp` 以 root 起 daemon 完成 ping/tree/find/touch/screencap；`service.sh` 等价脚本 1 秒内返回；失败路径验证（缺环境、缺 dex、畸形 JSON、强制 kill）不遗留进程/端口 |
| G3 | 模块安装 + 冷启 | 装模块后连续 3 次冷启动（或 3 次重启）全部 `sys.boot_completed=1`；boot 时长不显著增加；daemon pid/socket 存在且 0600 root；无 AVC denial、无 tombstone/ANR、无 system_server 崩溃日志 |
| G4 | 24 小时/空闲 | 空闲 30 分钟（至少先 30 分钟，24h 可选）CPU≈0、无 wakelock、RSS/内存增长有界；日志不超预算；无网络流量 |
| G5 | 故障注入 | `kill -9` worker/daemon、坏 JSON、断客户端、删 dex/socket：daemon 按退避恢复或停用；系统不重启/不卡；Eta 收到 `INPUT_UNAVAILABLE`/`SCREENSHOT_UNAVAILABLE` 等错误并按 D12 回退/停止 |
| G6 | 卸载/回滚 | `disable` + 重启后 service.sh 不启动；卸载后进程/socket/run/log 清理干净；模块目录移除后无残留；文档记录恢复命令 |
| G7 | 能力回归 | 40 项 harness 基线在模块运行前后不恶化（普通 App 视角仍 5/7/28）；`dumpsys accessibility` 只新增 `Ui Automation` 一行；连接期间 `enabled_accessibility_services` 不变 |

**G1–G7 任意一项失败，不进入 P2/P3，不把模块留在设备上。**

---

## 5. 与 Eta 现有架构的接缝

- `agent/device/` 新增唯一设备通道接口（计划名 `SilentDeviceChannel` / 已有的 `RootAccess` 体系），调用方是 `RootShellDeviceController`/后续工具；返回结构化错误。
- 所有对 root 的入口仍走 `su` 会话；模块 daemon 是更底层的常驻执行器，不暴露给 UI/模型直接调用。
- LSPosed 模块继续只做系统入口（电源键、手势条、语音助手）；**不新增** system_server Hook；`hook/*` 不改。
- Eta 侧不依赖模块路径/名称；只认一个配置化的 socket/能力协商；模块不在时回退顺序：`SilentDeviceChannel → RootShellDeviceController → 无障碍（显式暴露降级，按 D12 报错标记）`。
- 安全边界不变：不读写目标 App 摘要/内存、不 hook 目标 App、不抓包、不碰系统外分区。

---

## 6. 未定项（P2.0 实验决定，不写死实现）

1. daemon 单 Java 进程 vs native supervisor+Java worker（看 evdev 在 ksu 域/ART 进程的权限）。
2. 具体中性模块名 / 进程名 / socket 名（装前定，写进配置，不写代码常量）。
3. UiAutomation worker 是常驻保活还是按需 lazy 启动（首次请求时启动；无请求时退出以省资源）。
4. 环境变量读取方式（`/proc/1/environ` vs `/proc/<system_server>/environ`）。
5. 模块是否需要在 KernelSU 管理器显示描述以外的任何 UI（默认不需要）。

---

## 7. 当前状态

- 本文为模型初稿；**模块代码未写、未安装**；`/data/adb/modules/` 没有任何 Eta 模块（只在本机 `/data/local/tmp` 做过临时预演并已清理）。
- 进入实现前，用户需确认本设计（尤其第 4 节门禁与第 6 节未定项）。
