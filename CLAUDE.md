# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

> `AGENTS.md` is the authoritative collaboration rulebook for this repo (workflow, design-doc process, environment limits, DB migration rules, naming, hard constraints, current focus). Read it in full; the highlights that are easy to miss are summarized below.

## Working style (from AGENTS.md)

- **Model before code.** For any feature block, first write the data structure, state machine, read/write flow, boundaries, and failure paths into a design doc under the project docs directory (`/storage/emulated/0/eta/eta单对话助理/` per board, `README.md` is the index; repo mirror `docs/two work/...`). Get user review before implementing; implementation must map back to model sections.
- **Every feature block has a progress doc** `<功能块>-进度.md` in the same board folder. Task granularity must be verifiable. Status is only `⬜ 未开始` / `🚧 进行中` / `✅ 已完成` / `⏭ 已跳过`. A `✅` requires evidence (commit, build result, test name, screenshot, DB query). Compilation passing is not completion — real-device behavior is. Skipped items state why. Rework keeps the original record and appends the reason.
- **No guessing on failures.** UI/rendering: install a visible probe showing real sizes/states/errors, change one variable at a time, and **delete all probe code once the fix is verified**. Logic: add logs or a failing repro first. External behavior: check official docs/source before assuming. Guessing costs repeated install-screenshot rounds; one proper probe is enough.
- Before changing, read `00-总览/进度对照与追踪.md` and the board's progress doc (which items are verified/skipped). Start from `00-总览/ETA总模型（全局地图）` then `AGENTS.md`.
- **Adding a tool touches four places**: catalog (`agent/model/catalog/AgentXxxToolCatalog.kt` + wired in `AgentToolCatalog.build`), `AgentToolRequirements` metadata, `AgentLocalTools` execution branch, and `AgentTraceFormatter.summarizeArguments` (most commonly forgotten). Runtime tool catalog only grows within a run — never mutate it mid-run (prefix cache).
- Never bypass the three shared seams: entry-point behavior forks only in `AgentRunProfile.resolve(source)`; only `AgentContextSession` mutates `messages`; tool metadata/execution must not be duplicated elsewhere.
- Runtime skeleton: App / voice / scheduler → `AgentRuntimeClient` (Messenger+Bundle) → `AgentRuntimeService` → `RuntimeRunRegistry` (admission: max 8 runs, same conversation strictly serial) → `AgentRuntimeRunExecutor` (one bare thread per run) → `AgentModelClient` + `AgentLoop` + tools → terminal outcome written to outbox first, deleted only after entry point persists and ACKs.

## Project

Eta is an Android system-level AI agent (minSdk 34, targetSdk 37, arm64-v8a only, GPL-3.0). It combines an in-app Agent Runtime with deep Android/OEM integration (colorOS/HyperOS system hooks, virtual display, personal data access, terminal/Linux). Single Gradle module `:app`; build config in `app/build.gradle.kts`, dependencies pinned in `gradle/libs.versions.toml`. Java toolchain 25.

## Commands

```bash
# Unified verification
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Single test class / method
./gradlew :app:testDebugUnitTest --tests "io.github.mangi.eta.agent.model.AgentModelClientLoopTest"
./gradlew :app:testDebugUnitTest --tests "io.github.mangi.eta.agent.model.AgentModelClientLoopTest.someMethod"

# Lint only
./gradlew :app:lintDebug

# Rebuild bundled native PTY/PRoot ELF components (needs Android NDK matching libs.versions.toml)
ANDROID_NDK_HOME=/path/to/android-ndk scripts/build-terminal-native.sh
```

Tests are JUnit 4 + Robolectric (`unitTests.isIncludeAndroidResources = true` with `--add-opens` flags already configured). Core regression tests include `AgentModelClientLoopTest`, `AgentConversationCodecTest`, `AgentRunControllerTest`, `AgentContinuationBuilderTest`, `AgentRuntimePolicyTest`, `AgentRuntimeSessionTest`, `AgentRunCheckpointStoreTest`, `AgentRunMessageProjectorTest`, `AgentToolCatalogTest`, `McpProtocolValidationTest`, `McpRunContextTest`, `AgentMemoryStoreTest`, `AgentMemoryContextBuilderTest`, `EtaDatabaseMigrationTest`.

Environment specifics (see AGENTS.md for full detail):
- `local.properties` must contain `sdk.dir=/data/data/com.termux/files/home/android-sdk` or Gradle reports SDK not found.
- **On this Termux aarch64 machine Robolectric tests cannot run** (`UnsatisfiedLinkError`, no native runtime): `data.*`, `agent.runtime.ipc.*`, `agent.skill.*` test batches are permanently red for environment reasons, not code breakage — check for `UnsatisfiedLinkError` before assuming a regression. Pure JVM tests (`agent.model.*`, `ui.model.*`) work.
- `androidx.sqlite:sqlite-bundled` native lib also cannot load in JVM tests, so `memory.db` migration/FTS-trigger tests must run on-device or instrumented; `MemoryDatabase.migrateToV2` / `createFullTextSearch` stay `internal` for that reason.
- Windows build recipe (mirrors init script, `-Pandroid.overridePathCheck=true`, JDK 25/SDK/Gradle paths) is in AGENTS.md §四; NDK is not installed there, `jniLibs` are prebuilt.
- After editing `assets/mermaid/mermaid_preview.html`, run `scripts/check-mermaid-js.sh` (needs esprima venv); a broken script won't fail Kotlin compilation, only blank WebViews at runtime.
- APKs are signed with `apksigner`; keystore at `~/eta-release.jks`. Debug and release keystores cannot overwrite each other.
- Real-device verification beats static checks.

Release builds need `ETA_RELEASE_STORE_FILE`, `ETA_RELEASE_STORE_PASSWORD`, `ETA_RELEASE_KEY_ALIAS`, `ETA_RELEASE_KEY_PASSWORD` env vars; otherwise release is unsigned. `versionCode` is `yyyyMMdd` + daily sequence and must only increase.

## Architecture

### Processes and entry points

- Main app process: Compose UI + Agent Runtime (`AgentExecutionService`, `AgentAppState`, `AppContainer`).
- `:voice` and `:recognition`: minimal processes with only LocalPreferences; do not touch heavy main-process dependencies there. `AppContainer` is the explicit main-process dependency container — keep heavyweight initialization out of `Application.onCreate` and inside its ordered `initialize()`.
- Xposed/LSPosed hook module: `ModuleMain` runs inside `system_server`, `SystemUI`, `ColorDirectService`, Google App, and Xiaobu Memory processes. It filters irrelevant processes and detaches early. Hook domains register via `HookRegistrar`; each domain owns its target discovery/interception. Hook configuration is read live from LSPosed `RemotePreferences` via `Prefs`.
- Root bridges: `app_process` entry points `PhoneCommandMain` and `VirtualDisplayCommandMain` (kept by ProGuard rules); typed requests over stdin, never shell-interpolated arguments.

### Agent Runtime

- `AgentModelClient` is the stable facade/DTO boundary; `AgentLoop` is a pure state machine with no Android Service/Room/Compose dependencies. Turn semantics: pending steering → provider response → assistant history → serial tool batch → contiguous tool results → optional image observations → next turn. Never break these invariants (see `docs/AGENT_RUNTIME.md`).
- Steering only injects at turn boundaries; cancel, pause, and steer are distinct signals and cannot emulate each other. Tool calls with truncated output (`finish_reason=length/max_tokens`) must not execute.
- `AgentRuntimeService` owns Android lifecycle and IPC; `AgentRuntimeRunExecutor` owns execution exception boundaries and cleanup; `AgentRuntimeSession` guarantees one terminal result; `RuntimeRunRegistry` tracks run/session admission; `GuiControlCoordinator` serializes GUI control across sessions.
- Provider protocols live under `agent/model/provider/{anthropic,openai,gemini}` with `Provider/Request/Stream` layering and `ProtocolCompat` for vendor quirks. Persistent session history is normalized Eta messages; native replay state (encrypted reasoning, signatures, opaque items) exists only in memory within one run.
- Transcript is incremental per run (`AgentConversationCodec` strips transient images/signatures). Compaction is append-only with snapshots/archives; summaries never overwrite full history (`AgentContextSession`, `AgentContextCompactor`, `AgentContextSnapshot`).
- Tools are declared in catalogs (`AgentToolCatalog`, `AgentDeviceToolCatalog`, `AgentPhoneToolCatalog`, `AgentFileToolCatalog`, `AgentToolRequirements`) and consolidated into model-facing entry points (`AgentConsolidatedTools`). Every tool needs root/accessibility/ROM capability metadata. Execute-time permission checks re-read user switches; argument validation happens at execution boundaries, not a duplicated schema precheck in the loop.
- Tool payloads/parameters/results stay in the local private Room database (`eta.db`) transcript as needed for context continuity, but logs, trace summaries, and UI timelines must only contain redacted summaries.

### Data and state

- Room (`data/db/EtaDatabase.kt`) stores conversations, traces, schedules, usage, etc.; large text is chunked in small rows via DAO helpers. DataStore (`SettingsDataStore`) stores non-sensitive app settings; credentials/OAuth tokens/secrets use Android Keystore and are never placed in IPC, RemotePreferences, logs, or backups.
- Backups are streamed JSON (`EtaBackupJsonStreams`); do not load whole DB/JSON into memory.
- UI uses Miuix/Compose with `AgentAppState` held at Activity level so config changes don't drop in-flight runtime clients. Settings/management pages must use shared `ScaffoldPage`/`PageScaffold`, `GlassTopAppBar`, Miuix preference/glass components — see `docs/UI_COMPONENTS.md`.

### Logging and privacy rules

- Never call `android.util.Log` or `XposedModule.log` directly. Use `AndroidAgentLogger` (app/runtime) or `ModuleLogger` (hooks) with levels `DEBUG/INFO/WARN/ERROR`; `debug {}` takes a lazy pure-observation supplier (R8 removes it in release, so it must have no side effects).
- Never log prompts, request/response bodies, API keys, auth headers, cookies, tool params/results, raw commands, stdout/stderr, URIs, file paths, image content, app manifests, or raw run IDs. Log exception types (`safeLogType()`), not `Throwable.message`, unless it is a confirmed framework/reflection exception.
- Sensitive personal data and MCP payloads must not be persisted into transcripts/traces; raw tool exchanges for normal tools are stored in the private transcript intentionally.

### Config split

- Agent/tool toggles and non-sensitive settings: app-private DataStore (`SettingsDataStore`) + local `Prefs` migration compatibility; read at run start and before each tool execution.
- Hook switches, power-key target, and other Xposed-side options: LSPosed `RemotePreferences` through `XposedService` (UI writes); hook processes read `Prefs` directly on each callback for real-time effect.
- Unconditional hook dependencies (ContextualSearch service enablement, Google device spoofing/eligibility) have no user switches.

### Native / terminal

- Bundled `libeta_pty.so`, `libproot_exec.so`, `libproot_loader.so` are ELF executables stored with `.so` suffix in jniLibs; source archives live in `app/src/main/assets/native-sources/`. Only rebuild via `scripts/build-terminal-native.sh`; update source archives and binaries together (see `docs/TERMINAL_NATIVE.md`).
- Android terminal identities: `user` is Eta app UID; `root` uses authorized `su` and discovers Magisk/KernelSU/APatch BusyBox. `linux` environment is Alpine or Debian via PRoot (rootless) or chroot (root); `/workspace` maps the private workspace. Finalize rootfs backend/path once per run/session; don't auto-switch when root state changes.

## Database and hard constraints (from AGENTS.md)

- Main DB `eta.db` (`EtaDatabase.get(context)`), currently **version 37**. Migration chain in `EtaDatabase.kt`; version numbers once used must never be reused (a past v31 collision between upstream and local branches caused the compensating v36→37 merge). Old DBs `<6` use destructive fallback. `MIGRATION_36_37` is idempotent (`CREATE TABLE IF NOT EXISTS` + `PRAGMA table_info` before adding columns), covering both the old local path missing `projects` and the upstream path missing usage/trace tables. v34→35 dropped early attempt tables for `memory_entries`/`memory_audit`/`memory_fts` because memory moved to its own DB.
- Memory is a separate DB `memory.db` (`MemoryDatabase.get(context)`, `androidx.sqlite:sqlite-bundled` for FTS5), currently **v3**: `memory_entries`, `memory_audit`, `memory_fts` (FTS5 trigram + 3 triggers), `memory_edges` (undirected, enforces `a < b`). Injection in `MemoryInjectionBuilder`, writes via `MemoryRepository.forScope(scope)`, activation via `MemoryEdgeMath`. `class` is derived from `kind`, not stored.
- Memory scopes are `main` / `assistant` / `roleplay:<id>`; queries must always take an explicit scope.
- Large text lives in `agent_text_chunks`; primary rows store `@ref:count:length`. Cleanup relies on per-owner-table `AFTER DELETE` triggers created in `EtaDatabase.createTextChunkCleanup` — **adding a new owner table requires adding its trigger**.
- Most data relations are soft string links (`usage_events.conversation_id`, `agent_text_chunks.owner_id`, `trace_*`); real FKs are only four groups (messages/checkpoints→conversation, run events→run, models→provider, execution records→scheduled task). Maintain consistency manually when deleting.
- `EtaBackupRepository` covers only providers, models, conversations, messages, checkpoints, main `MEMORY.md`, characters — NOT `memory.db`, usage, traces, scheduled tasks, MCP, skill switches, or notification history.
- Known dead code (do not treat as working): `TraceRepository.learnGoldenPath`, `TraceRepository.prune`, `AgentRunProfile.contextProfile/toolProfile` readers, `BrowserPayloadLimiter.content_source/network_policy/risk_challenge`.
- Naming: no `Impl`/`Util`/`Helper`; suffixes convey responsibility: `Entity`/`Dao` (Room), `Repository` (external data access), `Store` (in-process/file state), `Catalog` (static directory), `Provider` (capability provider), `Policy` (pure rule, no IO), `Executor`, `Session` (one lifetime), `Codec`, `Controller`, `Registry`, `Resolver`, `Reducer`, `Hooks`. Most classes under `agent/` use the `Agent` prefix; domain subpackages use their own prefix (`Skill*`, `Speech*`, `Scheduled*`, `Mcp*`). Default visibility `internal`.
- `core/` is the contract layer for trace/logging — check all callers before changing its interfaces.
- Tool schema size matters (measured ~21.8K tokens for 124 tools; regression file `build/tool-schema-size.txt`). Prefix caching is byte-exact.
- Hook packages are organized by platform/target under `hook/{hyperos,system,colordirect,aimemory,google,support}`.
- `assets/mermaid/mermaid_preview.html` needs `scripts/check-mermaid-js.sh` after edits.
- **Current focus**: context management and voice-assistant single-window rework; design docs at `/storage/emulated/0/eta/eta单对话助理/` and in-repo `docs/two work/eta单对话助理/` (each board has `*模型.md` design and `*进度.md` progress; read progress first, and read `00-总览/ETA总模型（全局地图）` before anything else). Boards: `00-总览`, `01-上下文`, `02-记忆`, `03-人格`, `04-语音助理`, `05-富渲染`, `06-无感操作`, `07-特权对话`, `08-浏览器`. Personality/persona system was deleted (2026-12-11); `agent/persona/` and `persona.db` no longer exist.

## Docs

Detailed behavioral contracts are authoritative and frequently referenced by code comments:
- `AGENTS.md` — authoritative collaboration rules (Chinese); read in full before starting work.
- `docs/AGENT_RUNTIME.md` — loop invariants, provider protocols, context compaction, tools, MCP, memory, recovery.
- `docs/TECHNICAL.md` — hooks, logging/R8 rules, native assistant, virtual display, terminal/Linux, UI behavior.
- `docs/UI_COMPONENTS.md` — page/component contracts.
- `docs/ROOTLESS_SUPPORT.md` — capability matrix by Root/LSPosed level.
- `docs/TERMINAL_NATIVE.md` — PTY/PRoot native build.
- `docs/CHARACTERS.md`, `docs/VOICE.md`, `docs/HYPEROS_SYSTEM_ENTRY.md`.

Documentation, comments, and commit messages are primarily Chinese. UI strings are localized for `en`, `zh-Hans`, `zh-Hant`; keep all three in sync. External PRs are closed; only collaborator commits are accepted.
