package io.github.mangi.eta.agent.runtime

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityKeeper
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.device.AgentDeviceProfile
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentCompactionArchive
import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentArchiveToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentConstraintToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentWorkingStateToolCatalog
import io.github.mangi.eta.agent.context.ContextArchiveTool
import io.github.mangi.eta.agent.context.ContextConstraintTool
import io.github.mangi.eta.agent.tool.chat.ConversationHistoryTool
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.agent.imagegen.ImageGenToolCatalog
import io.github.mangi.eta.agent.imagegen.ImageGenToolExecutor
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.memory.AgentMemoryContextBuilder
import io.github.mangi.eta.agent.roleplay.CharacterMemoryTools
import io.github.mangi.eta.agent.project.ProjectRunContext
import io.github.mangi.eta.agent.roleplay.RoleplayRunContext
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunContext
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolCatalog
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolExecutor
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.agent.subagent.SubagentExecutor
import io.github.mangi.eta.agent.subagent.SubagentSessionStore
import io.github.mangi.eta.agent.mcp.McpRunSnapshot
import io.github.mangi.eta.agent.mcp.McpToolExecutor
import io.github.mangi.eta.agent.mcp.RoutingToolExecutor
import io.github.mangi.eta.agent.overlay.AgentOverlayVisibilityPolicy
import io.github.mangi.eta.agent.skill.SkillCompatibilityChecker
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.agent.skill.PublicGitHubSkillSource
import io.github.mangi.eta.agent.tool.AgentLocalTools
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.agent.device.enhance.OperationEnhanceAvailability
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.PendingSkillConflictCapabilityParser
import io.github.mangi.eta.agent.tool.ToolExecutionDecision
import io.github.mangi.eta.agent.voice.EtaAssistantOverlayService
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.repository.ImageGenSettingsRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.archive.AgentRunArchiveStore
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointRecorder
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.archive.ContextArchiveRecorder
import io.github.mangi.eta.agent.runtime.archive.recoveryProjection
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.agent.plugin.tool.PluginRunSnapshot
import io.github.mangi.eta.agent.plugin.tool.PluginToolExecutor

/**
 * 单次 Runtime run 的阻塞执行器。
 *
 * 它只拥有模型、工具和终态提交，不持有 Service、Messenger、Compose 或 WindowManager 状态。
 * 所有外部副作用都通过窄回调交回宿主。
 */
internal class AgentRuntimeRunExecutor(
    context: Context,
    private val currentPermissions: () -> AgentRuntimePolicy.Permissions,
    private val snapshotRequest: (AgentRuntimeWire.RunRequest) -> AgentRuntimeWire.RunRequest,
    private val guiControl: GuiControlCoordinator,
    private val onAcceptedEvent: (AgentEvent, EntrySurfaceGuard?) -> Unit,
    private val onFinalizing: () -> Unit = {},
    private val persistArtifacts: (
        AgentRuntimeWire.RunRequest,
        AgentRuntimeWire.RunResult,
        List<AgentEvent>,
    ) -> Unit,
) {
    data class Outcome(
        val result: AgentRuntimeWire.RunResult,
        val entrySurfaceGuard: EntrySurfaceGuard?,
        val completedRequest: AgentRuntimeWire.RunRequest? = null,
        val response: AgentModelClient.ModelResponse.Text? = null,
        val shouldUpdateHost: Boolean,
    )

    private val appContext = context.applicationContext

    fun execute(
        session: AgentRuntimeSession,
        request: AgentRuntimeWire.RunRequest,
    ): Outcome {
        val runController = session.controller
        val archivedEvents = AgentRunArchiveStore.createEventBuffer(request.handoff)
        var entrySurfaceGuard: EntrySurfaceGuard? = null
        var toolExecutor: AutoCloseable? = null
        var toolsBinding: AgentRunController.ResourceBinding? = null
        var guiRun: GuiControlCoordinator.RunControl? = null
        var browserBinding: AutoCloseable? = null
        var response: AgentModelClient.ModelResponse.Text? = null
        var cancelled = false
        var checkpointRecorder: AgentRunCheckpointRecorder? = null
        val timing = AgentRunTiming(AndroidAgentLogger)

        // 失败清理需要在 try 外拿到会话 id。
        var memoryConversationId: String? = null
        val result = try {
            val contextWindow = request.config.knownContextWindow
            checkpointRecorder = AgentRunCheckpointRecorder.create(appContext, request)
            entrySurfaceGuard = EntrySurfaceGuard.from(
                handoff = request.handoff,
                logger = AndroidAgentLogger,
                etaVoiceSurfaceDismissal = {
                    EtaAssistantOverlayService.dismissForForegroundOperation(appContext)
                },
            )
            val skillIndexService = SkillRuntime.createIndexService(appContext)
            val skillLoader = SkillRuntime.createLoader(appContext)
            val skillResourceReader = SkillRuntime.createResourceReader(appContext)
            val skillPackageInstaller = SkillRuntime.createPackageInstaller(appContext)
            val githubSkillSource = PublicGitHubSkillSource(
                cacheRoot = appContext.cacheDir,
                baseClient = AgentHttpClient.client,
                sharedCache = PublicGitHubSkillSource.processCache,
            )
            val skillContext = SkillContext(
                installedSkills = skillIndexService.listInstalledSkills()
                    .filter { SkillCompatibilityChecker.evaluate(it).available },
            )
            // 记忆是否可用，看 memlocal 的 so 有没有加载成功
            val memoryEnabled = io.github.mangi.eta.agent.memory.MemlocalNative.available
            val uiPayload = request.handoff
                ?.takeIf { it.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE }
                ?.let { AgentUiHandoffPayload.from(it.payload) }
            val scheduledRunContext = request.handoff
                ?.takeIf { it.source == AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE }
                ?.let { AgentExternalArchivePayload.from(it.payload)?.adapterPayload }
                ?.let(ScheduledTaskRunContext::fromAdapterPayload)
            val conversationId = uiPayload?.conversationId
                ?.takeIf { it.isNotBlank() }
            memoryConversationId = conversationId
            val roleplayContext = conversationId?.let { id ->
                runBlocking { RoleplayRunContext.resolve(appContext, id, contextWindow, memoryEnabled) }
            }
            val baseTerminalContext = TerminalExecutionContext.capture(appContext)
            val projectContext = conversationId?.let { id ->
                runBlocking { ProjectRunContext.resolve(appContext, id, baseTerminalContext) }
            }
            val effectiveTerminalContext = projectContext?.applyTo(baseTerminalContext) ?: baseTerminalContext
            if (request.operation == AgentRuntimeWire.OP_REWRITE_REPLY) {
                require(roleplayContext != null) {
                    AppStrings.get(R.string.runtime_err_rewrite_roleplay_only, "只有角色会话可以改写角色回复")
                }
                val target = request.rewriteTargetMessageId?.takeIf { it.isNotBlank() && it.length <= 256 }
                    ?: throw IllegalArgumentException(
                        AppStrings.get(R.string.runtime_err_rewrite_target_missing, "缺少有效的角色回复目标")
                    )
                require(runBlocking {
                    EtaDatabase.get(appContext).conversationDao().hasAssistantMessage(conversationId, target)
                }) {
                    AppStrings.get(
                        R.string.runtime_err_rewrite_target_not_found,
                        "角色回复目标不存在或不属于当前会话",
                    )
                }
            }
            val characterMemoryTools = roleplayContext?.let { roleplay ->
                CharacterMemoryTools(appContext, roleplay.characterId) {
                    io.github.mangi.eta.agent.memory.MemlocalNative.available
                }
            }
            // MEMORY.md 快照已下线，记忆全走 <recalled_memory>。
            // 这里给一个「启用但内容为空」的上下文：系统提示里关于怎么用记忆的说明还在，
            // 但不再塞进那份和召回块打架的旧快照。
            val memoryContext = if (memoryEnabled) {
                AgentMemoryContextBuilder.empty(request.config.contextWindow)
            } else {
                AgentMemoryContext.DISABLED
            }
            if (request.config.terminalTools || request.config.deviceDirectTools) {
                // 启动探测由 App 拥有；模型首轮等待其结果，并在历史曾授权但临时未就绪时自动复检。
                runController.throwIfCancelled()
                io.github.mangi.eta.agent.device.RootAccess.awaitOrRetryIfPreviouslyGranted(appContext)
            }
            val pendingSkillConflict = PendingSkillConflictCapabilityParser.parse(request.history)
            val mcpSnapshot = if (scheduledRunContext?.capabilities?.mcpTools == false) {
                McpRunSnapshot.EMPTY
            } else {
                runBlocking {
                    runCatching { McpRunSnapshot.load() }.getOrElse { throwable ->
                        AndroidAgentLogger.warnThrottled("agent_mcp_snapshot_failed") {
                            "MCP tool snapshot unavailable: type=${throwable.safeLogType()}"
                        }
                        McpRunSnapshot.EMPTY
                    }
                }
            }
            val mcpTools = JSONArray().also(mcpSnapshot::appendModelTools)
            val browserKey = AgentConversationIdentity.fromHandoff(request.handoff, request.runId)
            browserBinding = BrowserSessionRegistry.acquireRun(browserKey, request.runId)
            guiRun = guiControl.openRun(request.runId, runController) { status ->
                acceptEvent(
                    session, AgentEvent.GuiControlChanged(status), archivedEvents,
                    entrySurfaceGuard, checkpointRecorder,
                )
            }
            fun createLocalTools(
                targetBrowserRunId: String,
                targetBrowserSession: io.github.mangi.eta.agent.browser.AgentBrowserSession? = null,
                targetBrowserSessionProvider: (() -> io.github.mangi.eta.agent.browser.AgentBrowserSession)? = null,
                targetGuiControl: GuiControlCoordinator.RunControl?,
            ): AgentLocalTools = AgentLocalTools(
                context = appContext,
                logger = AndroidAgentLogger,
                browserRunId = targetBrowserRunId,
                browserSession = targetBrowserSession,
                browserSessionProvider = targetBrowserSessionProvider,
                guiControl = targetGuiControl,
                imageBudgetProvider = {
                    io.github.mangi.eta.agent.media.ModelImageBudget.forProviderType(request.config.providerType)
                },
                browserToolsEnabled = {
                    request.config.browserTools && currentPermissions().browserTools
                },
                terminalToolsEnabled = {
                    request.config.terminalTools && currentPermissions().terminalTools
                },
                deviceDirectToolsEnabled = {
                    request.config.deviceDirectTools && currentPermissions().deviceDirectTools
                },
                deviceSensitiveReadToolsEnabled = {
                    request.config.deviceSensitiveReadTools &&
                        currentPermissions().deviceSensitiveReadTools
                },
                deviceSensitiveActionToolsEnabled = {
                    request.config.deviceSensitiveActionTools &&
                        currentPermissions().deviceSensitiveActionTools
                },
                supportsImageInput = { request.config.supportsImageInput },
                memoryToolsEnabled = {
                    io.github.mangi.eta.agent.memory.MemlocalNative.available
                },
                memoryWritable = roleplayContext == null,
                screenshotExcludedPackages = {
                    entrySurfaceGuard?.consumeScreenshotExcludedPackages().orEmpty()
                },
                beforeToolExecution = { toolName ->
                    val requiresAccessibility =
                        AgentToolRequirements.requiresAccessibility(toolName)
                    if (
                        !requiresAccessibility &&
                        !AgentOverlayVisibilityPolicy.requiresEntrySurfaceDismissal(toolName)
                    ) {
                        ToolExecutionDecision.Allow
                    } else {
                        val accessibilityConnected = AgentAccessibilityService.current() != null
                        val moduleSatisfiesAccessibility = requiresAccessibility &&
                            !accessibilityConnected &&
                            AgentToolRequirements.supportsModuleChannel(toolName) &&
                            OperationEnhanceAvailability.isSwitchOn(appContext)
                        val accessibility = if (requiresAccessibility && !moduleSatisfiesAccessibility) {
                            AgentAccessibilityKeeper.ensureEnabledForGuiOperation(appContext)
                        } else {
                            null
                        }
                        when {
                            accessibility != null && !accessibility.available ->
                                ToolExecutionDecision.Reject(
                                    code = accessibility.code,
                                    message = accessibility.message,
                                )
                            entrySurfaceGuard?.dismissOnce() == false ->
                                ToolExecutionDecision.Reject(
                                    code = "ENTRY_SURFACE_NOT_READY",
                                    message = "入口窗口关闭未完成；本次工具未执行，请勿在当前任务中重复调用",
                                )
                            else -> ToolExecutionDecision.Allow
                        }
                    }
                },
                skillIndexService = skillIndexService,
                skillLoader = skillLoader,
                skillResourceReader = skillResourceReader,
                githubSkillSource = githubSkillSource,
                skillPackageInstaller = skillPackageInstaller,
                runAvailableSkillIds = skillContext.installedSkills.mapTo(mutableSetOf()) { it.id },
                pendingSkillConflict = pendingSkillConflict,
                virtualDisplayEnabled = { currentPermissions().virtualDisplay },
                terminalExecutionContextOverride = effectiveTerminalContext,
            )

            val executor = createLocalTools(
                targetBrowserRunId = request.runId,
                targetBrowserSession = BrowserSessionRegistry.get(browserKey),
                targetGuiControl = guiRun,
            )
            // 插件工具只在普通对话回合挂上；插件自身声明的工具进目录，执行走第三路。
            val pluginSnapshot = if (request.operation == AgentRuntimeWire.OP_CHAT) {
                PluginRunSnapshot.load(appContext)
            } else {
                PluginRunSnapshot.EMPTY
            }
            val pluginExecutor = if (pluginSnapshot.tools.isEmpty()) {
                null
            } else {
                PluginToolExecutor(appContext, pluginSnapshot)
            }
            val routingExecutor = RoutingToolExecutor(
                local = executor,
                mcp = McpToolExecutor(mcpSnapshot),
                plugin = pluginExecutor,
            )
            toolExecutor = routingExecutor
            toolsBinding = runController.register(routingExecutor::close)
            timing.preparationFinished(skillContext.installedSkills.size)
            // 手动压缩复用主会话工具目录以保持 Provider 前缀缓存，必须暴露与 OP_CHAT 一致的 conversation_history。
            val constraintTool = if (supportsHistoryTool(request.operation) && conversationId != null) {
                ContextConstraintTool(
                    appContext = appContext,
                    conversationId = conversationId,
                    sourceMessageId = uiPayload?.promptMessageId(request.runId) ?: "user-${request.runId}",
                )
            } else {
                null
            }
            val archiveTool = if (supportsHistoryTool(request.operation)) {
                conversationId?.let { id -> ContextArchiveTool(appContext, id) }
            } else {
                null
            }
            val historyTool = if (supportsHistoryTool(request.operation)) {
                val id = conversationId
                if (id != null) {
                    ConversationHistoryTool {
                        val checkpoint = runBlocking { EtaDatabase.get(appContext).conversationDao().contextCheckpoint(id) }
                        val journal = AgentConversationCodec.decodeTranscript(checkpoint?.journalJson)
                            .ifEmpty { AgentConversationCodec.decodeTranscript(checkpoint?.historyJson) }
                        journal + session.transcript
                    }
                } else {
                    val baseHistory = request.history + listOfNotNull(
                        request.prompt.takeIf { it.isNotBlank() || request.images.isNotEmpty() }?.let { prompt ->
                            AgentModelClient.buildUserHistoryMessage(prompt, request.images)
                                .copy(messageId = "user-${request.runId}")
                        },
                    )
                    ConversationHistoryTool { baseHistory + session.transcript }
                }
            } else null
            val subagentAllowed = {
                request.config.subagentTools && currentPermissions().subagentTools
            }
            val scheduledToolExecutor = ScheduledTaskToolExecutor(
                context = appContext,
                activeRunContext = scheduledRunContext,
            )
            val imageGenEnabled = runBlocking {
                runCatching { ImageGenSettingsRepository.settings().enabled }.getOrDefault(false)
            } && Prefs.isToolEnabled(ImageGenToolCatalog.TOOL_NAME) &&
                request.operation == AgentRuntimeWire.OP_CHAT
            val isVoiceOverlay = request.handoff?.source == AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE
            val imageGenToolExecutor = ImageGenToolExecutor(
                context = appContext,
                conversationId = conversationId,
                sessionKey = conversationId ?: request.effectiveModelSessionId,
                currentTurnUserImages = {
                    // 助手浮层自动采集的屏幕截图不属于用户授权附件，避免误传给第三方生图服务。
                    if (isVoiceOverlay) emptyList()
                    else request.images.filterNot { it.preserveOriginal }
                },
                runController = runController,
            )
            // 任务状态卡：每次运行一个 owner；系统只填确定性的当前目标与来源消息。
            val workingState = io.github.mangi.eta.agent.context.AgentWorkingStateStore().also { store ->
                if (request.operation != AgentRuntimeWire.OP_COMPACT &&
                    request.operation != AgentRuntimeWire.OP_REWRITE_REPLY
                ) {
                    store.observeUserPrompt(
                        request.prompt,
                        uiPayload?.promptMessageId(request.runId) ?: "user-${request.runId}",
                    )
                }
            }
            val workingStateTool = io.github.mangi.eta.agent.context.ContextWorkingStateTool(workingState)
            val runTools = buildRunTools(
                mcpTools = mcpTools,
                subagentAllowed = subagentAllowed(),
                includeHistoryTool = historyTool != null,
                includeConstraintTool = constraintTool != null,
                includeWorkingStateTool = true,
                includeCharacterMemoryTools = characterMemoryTools != null && memoryEnabled,
                includeScheduledManageTool = scheduledRunContext == null &&
                    supportsHistoryTool(request.operation),
                includeScheduledSelfRunTools = scheduledRunContext != null,
                includeImageGenTool = imageGenEnabled,
                pluginSnapshot = pluginSnapshot,
            )
            val scheduledToolFilter: ((JSONArray) -> JSONArray)? =
                if (scheduledRunContext != null && !scheduledRunContext.capabilities.guiTools) {
                    { sourceTools ->
                        JSONArray().also { filtered ->
                            for (index in 0 until sourceTools.length()) {
                                val tool = sourceTools.getJSONObject(index)
                                val name = tool.optJSONObject("function")?.optString("name").orEmpty()
                                if (!AgentToolRequirements.requiresGuiControl(name)) {
                                    filtered.put(tool)
                                }
                            }
                        }
                    }
                } else {
                    null
                }
            val deviceProfile = AgentDeviceProfile.current()
            val extraSystemContext = listOfNotNull(
                projectContext?.buildSystemGuidance()?.takeIf { it.isNotBlank() },
                scheduledRunContext?.buildSystemGuidance()?.takeIf { it.isNotBlank() },
            ).joinToString("\n\n")

            val forkHistoryProviderRef = AtomicReference<() -> List<AgentModelClient.ConversationMessage>> {
                request.history
            }

            val subagentExecutor = SubagentExecutor(
                appContext = appContext,
                parentRunId = request.runId,
                sessionScopeKey = browserKey,
                conversationId = conversationId,
                parentController = runController,
                settingsProvider = {
                    runBlocking { RuntimeConfigRepository.subagentSettings() }
                },
                configProvider = { forked ->
                    val rawSubagentConfig = runBlocking {
                        RuntimeConfigRepository.subagentRuntimeConfig(
                            primaryConfig = request.config,
                            forked = forked,
                        )
                    }
                    AgentRuntimePolicy.constrain(rawSubagentConfig, currentPermissions())
                },
                capabilitiesProvider = { AgentToolCapabilities.capture(appContext) },
                scopedToolsFactory = { subagentId, childController, resourceScope ->
                    val childGuiRun = if (scheduledRunContext != null && !scheduledRunContext.capabilities.guiTools) {
                        null
                    } else {
                        guiControl.openRun("${request.runId}:$subagentId", childController).also {
                            resourceScope.attachCloseable(it)
                        }
                    }
                    val childLocalTools = createLocalTools(
                        targetBrowserRunId = resourceScope.browserRunId,
                        targetBrowserSessionProvider = resourceScope::acquireIsolatedBrowserSession,
                        targetGuiControl = childGuiRun,
                    )
                    val childRouting = RoutingToolExecutor(
                        local = childLocalTools,
                        mcp = McpToolExecutor(mcpSnapshot),
                    )
                    resourceScope.attachCloseable(childRouting)
                    AgentModelClient.ToolExecutor { subCall ->
                        if (scheduledRunContext != null &&
                            !scheduledRunContext.capabilities.guiTools &&
                            AgentToolRequirements.requiresGuiControl(subCall.name)
                        ) {
                            AgentModelClient.ToolResult(
                                JSONObject()
                                    .put("ok", false)
                                    .put("code", "GUI_DISABLED_IN_SCHEDULED_TASK")
                                    .put("message", "当前定时任务未开启应用界面（GUI）操作权限，本次未执行")
                                    .toString(),
                            )
                        } else if (subCall.name == AgentConversationToolCatalog.READ_HISTORY && historyTool != null) {
                            historyTool.execute(subCall)
                        } else if (subCall.name in CharacterMemoryTools.NAMES && characterMemoryTools != null) {
                            if (!Prefs.isToolEnabled(subCall.name)) {
                                AgentModelClient.ToolResult(
                                    JSONObject()
                                        .put("ok", false)
                                        .put("code", "TOOL_DISABLED")
                                        .put("message", "工具 ${subCall.name} 已在工具列表中关闭，本次未执行")
                                        .toString(),
                                )
                            } else {
                                characterMemoryTools.execute(subCall)
                            }
                        } else {
                            childRouting.execute(subCall)
                        }
                    }
                },
                skillContext = skillContext,
                memoryContext = memoryContext,
                roleplayContext = roleplayContext,
                extraSystemContext = extraSystemContext,
                deviceProfile = deviceProfile,
                additionalToolsProvider = { JSONArray(runTools.toString()) },
                parentToolFilter = scheduledToolFilter,
                forkHistoryProvider = { forkHistoryProviderRef.get().invoke() },
                executionContext = executor.terminalExecutionContext,
                onProgress = { progressEvent ->
                    acceptEvent(
                        session,
                        progressEvent,
                        archivedEvents,
                        entrySurfaceGuard,
                        checkpointRecorder,
                    )
                },
            )
            val runToolExecutor = AgentModelClient.ToolExecutor { call ->
                if (call.name in ImageGenToolCatalog.names) {
                    if (!Prefs.isToolEnabled(call.name)) {
                        AgentModelClient.ToolResult(
                            JSONObject()
                                .put("ok", false)
                                .put("code", "TOOL_DISABLED")
                                .put("message", "工具 ${call.name} 已在工具列表中关闭，本次未执行")
                                .toString(),
                        )
                    } else {
                        imageGenToolExecutor.execute(call)
                    }
                } else if (call.name in ScheduledTaskToolCatalog.manageNames) {
                    scheduledToolExecutor.executeManage(call)
                } else if (call.name in ScheduledTaskToolCatalog.selfRunNames) {
                    scheduledToolExecutor.executeSelfRun(call)
                } else if (scheduledRunContext != null &&
                    !scheduledRunContext.capabilities.guiTools &&
                    AgentToolRequirements.requiresGuiControl(call.name)
                ) {
                    AgentModelClient.ToolResult(
                        JSONObject()
                            .put("ok", false)
                            .put("code", "GUI_DISABLED_IN_SCHEDULED_TASK")
                            .put("message", "当前定时任务未开启应用界面（GUI）操作权限，本次未执行")
                            .toString(),
                    )
                } else if (call.name in AgentSubagentToolCatalog.names) {
                    if (!subagentAllowed()) {
                        AgentModelClient.ToolResult(
                            JSONObject()
                                .put("ok", false)
                                .put("code", "SUBAGENT_DISABLED")
                                .put("message", "Subagent 权限已关闭")
                                .toString(),
                        )
                    } else {
                        subagentExecutor.execute(call.round, call)
                    }
                } else if (call.name == AgentConversationToolCatalog.READ_HISTORY && historyTool != null) {
                    historyTool.execute(call)
                } else if (call.name == AgentArchiveToolCatalog.SEARCH_ARCHIVE && archiveTool != null) {
                    archiveTool.execute(call)
                } else if (call.name == AgentConstraintToolCatalog.CONSTRAINT && constraintTool != null) {
                    constraintTool.execute(call)
                } else if (call.name == AgentWorkingStateToolCatalog.WORKING_STATE && workingStateTool != null) {
                    workingStateTool.execute(call)
                } else if (call.name in CharacterMemoryTools.NAMES && characterMemoryTools != null) {
                    if (!Prefs.isToolEnabled(call.name)) {
                        AgentModelClient.ToolResult(
                            JSONObject()
                                .put("ok", false)
                                .put("code", "TOOL_DISABLED")
                                .put("message", "工具 ${call.name} 已在工具列表中关闭，本次未执行")
                                .toString(),
                        )
                    } else {
                        characterMemoryTools.execute(call)
                    }
                } else routingExecutor.execute(call).also { result ->
                }
            }
            // 记忆召回：结果拼进当轮用户消息，同时发一对工具事件让界面上看得见。
            // 压缩和改写回复不注入——那不是用户新说的话，注入会污染。
            val memoryRecall = if (
                request.operation == AgentRuntimeWire.OP_COMPACT ||
                request.operation == AgentRuntimeWire.OP_REWRITE_REPLY
            ) {
                null
            } else {
                io.github.mangi.eta.agent.memory.MemlocalMemoryBridge
                    .composePrompt(appContext, request.prompt)
            }
            // 显式约束账本：与有损摘要分离的受信任投影来源。压缩和改写回复不注入。
            val explicitConstraints = if (
                request.operation == AgentRuntimeWire.OP_COMPACT ||
                request.operation == AgentRuntimeWire.OP_REWRITE_REPLY
            ) {
                emptyList()
            } else {
                conversationId?.takeIf { it.isNotBlank() }?.let { id ->
                    runCatching {
                        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                            io.github.mangi.eta.data.repository.ContextConstraintRepository(
                                EtaDatabase.get(appContext.applicationContext).contextConstraintDao(),
                            ).activeTexts(id)
                        }
                    }.getOrDefault(emptyList())
                } ?: emptyList()
            }
            memoryRecall?.takeIf { it.count > 0 }?.let { recall ->
                val recallCallId = "memory-recall-${request.runId}"
                acceptEvent(
                    session,
                    AgentEvent.ToolStarted(
                        round = 0,
                        toolCallId = recallCallId,
                        name = io.github.mangi.eta.agent.memory.MemlocalMemoryBridge.TOOL_NAME,
                        argsPreview = "召回记忆",
                    ),
                    archivedEvents,
                    entrySurfaceGuard,
                    checkpointRecorder,
                )
                acceptEvent(
                    session,
                    AgentEvent.ToolFinished(
                        round = 0,
                        toolCallId = recallCallId,
                        name = io.github.mangi.eta.agent.memory.MemlocalMemoryBridge.TOOL_NAME,
                        resultSummary = buildString {
                            append("注入 ").append(recall.count).append(" 条")
                            val preview = recall.titles
                                .take(3)
                                .joinToString(" / ") { it.take(14) }
                            if (preview.isNotBlank()) append(" · ").append(preview)
                        },
                        imageCount = 0,
                        imageBytes = 0,
                        success = true,
                    ),
                    archivedEvents,
                    entrySurfaceGuard,
                    checkpointRecorder,
                )
            }
            applyEpisodeSignal(conversationId, io.github.mangi.eta.agent.context.AgentEpisodePolicy.Signal.USER_CONTINUES)
            val completedResponse = AgentModelClient.complete(
                config = request.config,
                sessionId = request.effectiveModelSessionId,
                operationId = request.runId,
                initialUserMessageId = uiPayload?.promptMessageId(request.runId) ?: "user-${request.runId}",
                initialSupplementIndex = uiPayload?.lastSupplementIndex ?: 0,
                roleplayContext = roleplayContext,
                rewriteReply = request.operation == AgentRuntimeWire.OP_REWRITE_REPLY,
                compactOnly = request.operation == AgentRuntimeWire.OP_COMPACT,
                onContextSnapshot = { snapshot ->
                    // 压缩会把历史里的记忆写入摘要掉，下一轮需要重新注入最新记忆。
                    val committed = snapshot.copy(operationId = request.runId)
                    AgentRunCheckpointStore.saveContext(appContext, request.runId, committed)
                    session.updateContext(committed)
                },
                onTranscript = { transcript ->
                    AgentRunCheckpointStore.saveTranscript(appContext, request.runId, transcript)
                    session.updateTranscript(transcript)
                },
                onArchive = { archive ->
                    ContextArchiveRecorder.record(appContext, conversationId, archive)
                },
                capabilitiesProvider = { AgentToolCapabilities.capture(appContext) },
                // 召回块上面已算好并发了事件：系统提示与历史不动，缓存断点只落在最后这条用户消息。
                prompt = io.github.mangi.eta.agent.context.ContextConstraintProjection.prepend(
                    memoryRecall?.prompt ?: request.prompt,
                    explicitConstraints,
                ),
                constraints = explicitConstraints,
                workingState = workingState,
                assistantScreenContext = request.assistantScreenContext,
                extraSystemContext = extraSystemContext,
                deviceProfile = deviceProfile,
                toolFilter = scheduledToolFilter,
                subagentsDigestProvider = {
                    SubagentSessionStore.formatCompactionDigest(appContext, browserKey)
                },
                onForkHistoryProviderReady = { provider ->
                    forkHistoryProviderRef.set(provider)
                },
                toolExecutor = runToolExecutor,
                images = request.images,
                history = request.history,
                runController = runController,
                skillContext = skillContext,
                memoryContext = memoryContext,
                additionalTools = runTools,
                executionContext = executor.terminalExecutionContext,
            ) { event ->
                timing.accept(event)
                acceptEvent(
                    session,
                    event,
                    archivedEvents,
                    entrySurfaceGuard,
                    checkpointRecorder,
                )
            }
            response = completedResponse
            AgentRuntimeWire.RunResult(
                runId = request.runId,
                ok = true,
                content = completedResponse.content,
                reasoningContent = completedResponse.reasoningContent,
                transcript = completedResponse.transcript,
                contextSnapshot = completedResponse.contextSnapshot?.copy(operationId = request.runId),
                operation = request.operation,
                rewriteTargetMessageId = request.rewriteTargetMessageId,
            )
        } catch (throwable: Throwable) {
            // 失败时历史是否完整落盘不确定，放弃固定的记忆快照；记忆未变时重新注入的内容逐字节相同。
            cancelled = runController.isCancelled || throwable is AgentRunCancelledException
            val modelFailure = throwable as? AgentModelExecutionException
            val message = if (cancelled) {
                AppStrings.get(R.string.runtime_err_stopped, "已停止")
            } else {
                throwable.message ?: throwable.javaClass.simpleName
            }
            applyEpisodeSignal(
                request.handoff
                    ?.takeIf { it.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE }
                    ?.let { AgentUiHandoffPayload.from(it.payload) }?.conversationId
                    ?.takeIf { it.isNotBlank() },
                if (cancelled) io.github.mangi.eta.agent.context.AgentEpisodePolicy.Signal.RUN_CANCELLED
                else io.github.mangi.eta.agent.context.AgentEpisodePolicy.Signal.RUN_FAILED,
                if (cancelled) "cancelled" else "failed",
            )
            if (cancelled) {
                AndroidAgentLogger.info("Agent runtime stopped")
            } else {
                val requestFailure = modelFailure?.cause as? AgentModelFailure
                AndroidAgentLogger.error(
                    "Agent runtime failed: type=${throwable.safeLogType()}, " +
                        "model_code=${requestFailure?.code.orEmpty()}, " +
                        "cause_type=${requestFailure?.cause?.safeLogType().orEmpty()}"
                )
                val event = AgentEvent.RunFailed(message)
                runCatching {
                    acceptEvent(
                        session,
                        event,
                        archivedEvents,
                        entrySurfaceGuard,
                        checkpointRecorder,
                    )
                }.onFailure { checkpointFailure ->
                    AndroidAgentLogger.error(
                        "Agent runtime failure checkpoint failed: " +
                            "type=${checkpointFailure.safeLogType()}"
                    )
                    session.emit(event)
                }
            }
            AgentRuntimeWire.RunResult(
                runId = request.runId,
                ok = false,
                content = "",
                error = message,
                reasoningContent = modelFailure?.reasoningContent.orEmpty(),
                transcript = modelFailure?.transcript.orEmpty(),
                contextSnapshot = modelFailure?.contextSnapshot?.copy(operationId = request.runId) ?: session.contextSnapshot,
                operation = request.operation,
                rewriteTargetMessageId = request.rewriteTargetMessageId,
            )
        } finally {
            // 先标记收尾，再释放 GUI 控制权，防止释放胶囊到 session.complete 落盘之间出现灵动岛误提升空窗。
            try {
                onFinalizing()
            } catch (_: Exception) {
                // 收尾标记失败不影响后续资源释放。
            }
            runCatching { toolsBinding?.close() }
            runCatching { toolExecutor?.close() }
            runCatching { guiRun?.close() }
            runCatching { browserBinding?.close() }
        }

        if (cancelled && session.isTerminal) {
            runCatching {
                persistArtifacts(snapshotRequest(request), result, snapshotArchivedEvents(archivedEvents))
            }.onFailure { throwable ->
                AndroidAgentLogger.error(
                    "Agent runtime cancelled result persistence failed: " +
                        "type=${throwable.safeLogType()}"
                )
            }
            return Outcome(
                result = result,
                entrySurfaceGuard = entrySurfaceGuard,
                shouldUpdateHost = true,
            )
        }

        val completedRequest = runCatching { snapshotRequest(request) }
            .getOrElse { throwable ->
                AndroidAgentLogger.error(
                    "Agent runtime request snapshot failed: type=${throwable.safeLogType()}"
                )
                request
            }
        val committed = session.complete(result) {
            runCatching { checkpointRecorder?.seal() }
                .onFailure { throwable ->
                    AndroidAgentLogger.error(
                        "Agent runtime checkpoint seal failed: type=${throwable.safeLogType()}"
                    )
                }
            runCatching { persistArtifacts(completedRequest, result, snapshotArchivedEvents(archivedEvents)) }
                .onFailure { throwable ->
                    AndroidAgentLogger.error(
                        "Agent runtime artifact persistence failed: type=${throwable.safeLogType()}"
                    )
                }
        }
        // 记忆抽取：消息已落库，交给后台线程跑。这里只做调度，不阻塞收尾。
        runCatching {
            io.github.mangi.eta.agent.memory.MemoryIngestor.schedule(
                appContext,
                request.effectiveModelSessionId,
                completedRequest.history,
            )
        }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("agent_memory_ingest_failed") {
                "Memory ingest scheduling failed: type=${throwable.safeLogType()}"
            }
        }
        return Outcome(
            result = result,
            entrySurfaceGuard = entrySurfaceGuard,
            completedRequest = completedRequest.takeIf { committed },
            response = response.takeIf { committed },
            shouldUpdateHost = committed,
        )
    }

    private fun acceptEvent(
        session: AgentRuntimeSession,
        event: AgentEvent,
        archivedEvents: MutableList<AgentEvent>?,
        entrySurfaceGuard: EntrySurfaceGuard?,
        checkpointRecorder: AgentRunCheckpointRecorder?,
    ) {
        checkpointRecorder?.accept(event)
        if (!session.emit(event)) return
        // 多 Subagent 并发会跨线程回调 acceptEvent；只缓存可落盘事件，避免瞬态进度堆积内存。
        if (archivedEvents != null) {
            event.recoveryProjection()?.let { durable ->
                synchronized(archivedEvents) {
                    archivedEvents.add(durable)
                }
            }
        }
        if (event is AgentEvent.ModelRetryScheduled) {
            AndroidAgentLogger.warn("Agent runtime event: ${event.toLogLine()}")
        } else if (event !is AgentEvent.AssistantBlockDelta) {
            AndroidAgentLogger.debug { "Agent runtime event: ${event.toLogLine()}" }
        }
        runCatching { onAcceptedEvent(event, entrySurfaceGuard) }
            .onFailure { throwable ->
                AndroidAgentLogger.warnThrottled("runtime_event_projection_failed") {
                    "Agent runtime event projection failed: type=${throwable.safeLogType()}"
                }
            }
    }

    private fun snapshotArchivedEvents(archivedEvents: MutableList<AgentEvent>?): List<AgentEvent> {
        if (archivedEvents == null) return emptyList()
        return synchronized(archivedEvents) { archivedEvents.toList() }
    }

    companion object {
        internal fun supportsHistoryTool(operation: String): Boolean =
            operation == AgentRuntimeWire.OP_CHAT || operation == AgentRuntimeWire.OP_COMPACT

        internal fun buildRunTools(
            mcpTools: JSONArray,
            subagentAllowed: Boolean,
            includeHistoryTool: Boolean,
            includeConstraintTool: Boolean = false,
            includeWorkingStateTool: Boolean = false,
            includeCharacterMemoryTools: Boolean,
            isToolEnabled: (String) -> Boolean = Prefs::isToolEnabled,
            includeScheduledManageTool: Boolean = false,
            includeScheduledSelfRunTools: Boolean = false,
            includeImageGenTool: Boolean = false,
            pluginSnapshot: PluginRunSnapshot? = null,
        ): JSONArray = JSONArray(mcpTools.toString()).also { tools ->
            if (subagentAllowed) AgentSubagentToolCatalog.appendSchemas(tools)
            if (includeHistoryTool) {
                tools.put(AgentConversationToolCatalog.schema())
                tools.put(AgentArchiveToolCatalog.schema())
            }
            if (includeConstraintTool) tools.put(AgentConstraintToolCatalog.schema())
            if (includeWorkingStateTool) tools.put(AgentWorkingStateToolCatalog.schema())
            if (includeScheduledManageTool) ScheduledTaskToolCatalog.appendManageTool(tools)
            if (includeScheduledSelfRunTools) ScheduledTaskToolCatalog.appendSelfRunTools(tools)
            if (includeImageGenTool) ImageGenToolCatalog.appendTo(tools)
            pluginSnapshot?.appendModelTools(tools)
            if (includeCharacterMemoryTools) {
                val temp = JSONArray().also(CharacterMemoryTools::appendSchemas)
                for (index in 0 until temp.length()) {
                    val schema = temp.getJSONObject(index)
                    val name = schema.getJSONObject("function").getString("name")
                    if (isToolEnabled(name)) {
                        tools.put(schema)
                    }
                }
            }
        }
    }

    private fun applyEpisodeSignal(
        conversationId: String?,
        signal: io.github.mangi.eta.agent.context.AgentEpisodePolicy.Signal,
        reason: String? = null,
    ) {
        if (conversationId.isNullOrBlank()) return
        runCatching {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                io.github.mangi.eta.data.repository.ContextArchiveRepository(
                    io.github.mangi.eta.data.db.EtaDatabase.get(appContext).contextArchiveDao(),
                ).applySignal(conversationId, signal, reason)
            }
        }
    }
}
