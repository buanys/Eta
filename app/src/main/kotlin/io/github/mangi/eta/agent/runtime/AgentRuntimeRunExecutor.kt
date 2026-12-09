package io.github.mangi.eta.agent.runtime

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityKeeper
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.tool.chat.ConversationHistoryTool
import io.github.mangi.eta.core.trace.TraceFeature
import io.github.mangi.eta.core.trace.TraceSpanName
import io.github.mangi.eta.core.trace.startTraceSpan
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.PersonaDatabase
import io.github.mangi.eta.agent.persona.PersonaAutonomy
import io.github.mangi.eta.agent.persona.PersonaEventKind
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.agent.persona.PersonaSessionBuffer
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.plugin.tool.PluginRunSnapshot
import io.github.mangi.eta.agent.plugin.tool.PluginToolExecutor
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.agent.imagegen.ImageGenToolCatalog
import io.github.mangi.eta.agent.imagegen.ImageGenToolExecutor
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.memory.AgentMemoryContextBuilder
import io.github.mangi.eta.agent.memory.ConversationMemoryPins
import io.github.mangi.eta.agent.memory.MemoryInjection
import io.github.mangi.eta.agent.memory.MemoryInjectionBuilder
import io.github.mangi.eta.agent.memory.MemoryUsageJudge
import io.github.mangi.eta.agent.roleplay.CharacterMemoryTools
import io.github.mangi.eta.agent.roleplay.RoleplayRunContext
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunContext
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolCatalog
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolExecutor
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.agent.subagent.SubagentExecutor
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
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.PendingSkillConflictCapabilityParser
import io.github.mangi.eta.agent.tool.ToolExecutionDecision
import io.github.mangi.eta.agent.voice.EtaAssistantOverlayService
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.AgentMemorySnapshot
import io.github.mangi.eta.data.repository.AssistantMemoryRepository
import io.github.mangi.eta.data.repository.ImageGenSettingsRepository
import io.github.mangi.eta.data.repository.MemoryRepository
import io.github.mangi.eta.data.repository.PersonaRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.data.repository.PersonaDigestService
import io.github.mangi.eta.data.repository.PersonaMemoryBridge
import io.github.mangi.eta.data.repository.PersonaTick
import io.github.mangi.eta.agent.persona.PersonaDigestClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.archive.AgentRunArchiveStore
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointRecorder
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.archive.recoveryProjection
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload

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
        val runSpan = startTraceSpan(
            name = TraceSpanName.RUN_EXECUTE,
            feature = TraceFeature.CHAT,
            traceId = request.runId,
            attributes = mapOf("operation" to request.operation),
        )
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
            )
            val skillContext = SkillContext(
                installedSkills = skillIndexService.listInstalledSkills()
                    .filter { SkillCompatibilityChecker.evaluate(it).available },
            )
            val memoryEnabled = runBlocking { AgentMemoryRepository.isEnabled() }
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
                    runBlocking { AgentMemoryRepository.isEnabled() }
                }
            }
            // 助理用自己的记忆文件，且不受 App 侧记忆开关影响：
            // 它记的是「这个人怎么用手机」，和 App 里做事的记忆是两回事。
            val runProfile = AgentRunProfile.resolve(request.handoff?.source, conversationId)
            // 人格状态只在个人助理入口生效：普通对话不读也不写。
            var personaContext = ""
            var personaIdentity = ""
            if (runProfile === AgentRunProfile.ASSISTANT) {
                val personaResult = runCatching {
                    runBlocking {
                        val persona = PersonaRepository(PersonaDatabase.get(appContext).personaDao())
                        val identity = runCatching { persona.identityBlock() }.getOrDefault("")
                        val prompt = request.prompt
                        val detected = PersonaHints.detect(prompt)
                        var snapshot = persona.record(
                            kind = detected ?: PersonaEventKind.INTERACTION,
                            reason = if (detected == null) "" else prompt.take(60),
                        )
                        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                        if (PersonaHints.isLateNight(hour)) {
                            snapshot = persona.record(PersonaEventKind.LATE_NIGHT, "凌晨还在聊")
                        }
                        val now = System.currentTimeMillis()
                        val expression = runCatching { persona.sampleExpression(PERSONA_SCOPE, now) }.getOrNull()
                        val drift = PersonaSessionBuffer.consumeDrift()
                        val meta = PersonaSessionBuffer.consumeMeta()
                        val proactive = runCatching { persona.autonomy(prompt, snapshot, now) }
                            .getOrDefault(PersonaAutonomy.Action.SILENT)
                        val strategy = runCatching { persona.pickStrategy(prompt) }.getOrNull()
                        PersonaHints.compose(
                            PersonaHints.hint(snapshot),
                            expression,
                            drift,
                            proactive,
                            strategy,
                            meta,
                        ) to identity
                    }
                }
                personaResult.onSuccess { (hint, identity) ->
                    personaContext = hint
                    personaIdentity = identity
                }.onFailure { throwable ->
                    AndroidAgentLogger.warnThrottled("persona_state_failed") {
                        "Persona state unavailable: type=${throwable.safeLogType()}"
                    }
                }
            }
            // 优先读条目化的 memory.db；为空时回落到 Markdown 快照。
            // 迁移（M6）还没做，回落保证切换过程中不会突然失忆。
            val memoryInjection: InjectedMemory? = when {
                runProfile === AgentRunProfile.ASSISTANT -> runCatching {
                    injectedOrMarkdown(
                        appContext = appContext,
                        conversationId = conversationId,
                        scope = runProfile.memoryScope,
                        contextWindow = request.config.contextWindow,
                        query = request.prompt,
                        markdown = { AssistantMemoryRepository.snapshot(appContext) },
                    )
                }.getOrElse { throwable ->
                    AndroidAgentLogger.warnThrottled("assistant_memory_context_failed") {
                        "Assistant memory context unavailable: type=${throwable.safeLogType()}"
                    }
                    null
                }
                memoryEnabled -> runCatching {
                    injectedOrMarkdown(
                        appContext = appContext,
                        conversationId = conversationId,
                        scope = AgentRunProfile.CHAT.memoryScope,
                        contextWindow = request.config.contextWindow,
                        query = request.prompt,
                        markdown = { AgentMemoryRepository.snapshot() },
                    )
                }.getOrElse { throwable ->
                    AndroidAgentLogger.warnThrottled("agent_memory_context_failed") {
                        "Agent memory context unavailable: type=${throwable.safeLogType()}"
                    }
                    null
                }
                else -> null
            }
            val memoryContext = memoryInjection?.injection?.context ?: when {
                runProfile === AgentRunProfile.ASSISTANT || memoryEnabled ->
                    AgentMemoryContextBuilder.empty(request.config.contextWindow)
                else -> AgentMemoryContext.DISABLED
            }
            // 画像与召回结果跟随用户消息，不进系统提示——那部分每轮都变。
            val runtimeMemory = memoryInjection?.injection?.runtime.orEmpty()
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
            val executor = AgentLocalTools(
                context = appContext,
                memoryScope = runProfile.memoryScope,
                evidenceMessageId = "user-${request.runId}",
                logger = AndroidAgentLogger,
                browserRunId = request.runId,
                browserSession = BrowserSessionRegistry.get(browserKey),
                guiControl = guiRun,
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
                memoryToolsEnabled = {
                    runBlocking { AgentMemoryRepository.isEnabled() }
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
                        val accessibility = if (requiresAccessibility) {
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
            )
            // 插件：只在对话里载入快照，插件注册的工具按本轮目录发布；执行器随 run 关闭。
            val pluginSnapshot = if (request.operation == AgentRuntimeWire.OP_CHAT) {
                runCatching { PluginRunSnapshot.load(appContext) }.getOrElse { throwable ->
                    AndroidAgentLogger.warnThrottled("agent_plugin_snapshot_failed") {
                        "Plugin tool snapshot unavailable: type=${throwable.safeLogType()}"
                    }
                    PluginRunSnapshot.EMPTY
                }
            } else {
                PluginRunSnapshot.EMPTY
            }
            val activePluginExecutor = PluginToolExecutor(appContext, pluginSnapshot)
            val routingExecutor = RoutingToolExecutor(
                local = executor,
                mcp = McpToolExecutor(mcpSnapshot),
                plugin = activePluginExecutor,
            )
            toolExecutor = routingExecutor
            toolsBinding = runController.register(routingExecutor::close)
            timing.preparationFinished(skillContext.installedSkills.size)
            // 手动压缩复用主会话工具目录以保持 Provider 前缀缓存，必须暴露与 OP_CHAT 一致的 conversation_history。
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
            val subagentExecutor = SubagentExecutor(
                conversationKey = browserKey,
                parentController = runController,
                configProvider = {
                    val rawSubagentConfig = runBlocking {
                        RuntimeConfigRepository.subagentRuntimeConfig(request.config)
                    }
                    AgentRuntimePolicy.constrain(rawSubagentConfig, currentPermissions())
                },
                capabilitiesProvider = { AgentToolCapabilities.capture(appContext) },
                baseToolExecutor = routingExecutor,
                skillContext = skillContext,
                memoryContext = memoryContext,
                mcpTools = mcpTools,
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
            val runTools = buildRunTools(
                mcpTools = mcpTools,
                subagentAllowed = subagentAllowed(),
                includeHistoryTool = historyTool != null,
                includeCharacterMemoryTools = characterMemoryTools != null && memoryEnabled,
                includeScheduledManageTool = scheduledRunContext == null &&
                    supportsHistoryTool(request.operation),
                includeScheduledSelfRunTools = scheduledRunContext != null,
                includeImageGenTool = imageGenEnabled,
            )
            pluginSnapshot.appendModelTools(runTools)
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
                    } else if (call.name == AgentSubagentToolCatalog.PROFILE_TOOL_NAME) {
                        subagentExecutor.executeProfileManagement(call)
                    } else {
                        subagentExecutor.execute(call.round, call)
                    }
                } else if (call.name == AgentConversationToolCatalog.READ_HISTORY && historyTool != null) {
                    historyTool.execute(call)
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
                    if (call.name == "memory_write") {
                        runCatching { JSONObject(result.content) }.getOrNull()
                            ?.takeIf { it.optBoolean("ok") }
                            ?.let { ConversationMemoryPins.recordOwnWrite(conversationId, it.optString("revision")) }
                    }
                }
            }
            val completedResponse = AgentModelClient.complete(
                config = request.config.copy(
                    // 人格卡拼在系统提示最前：只有用户改卡才会变，前缀缓存不受影响。
                    systemPrompt = listOf(request.config.systemPrompt, personaIdentity)
                        .filter { it.isNotBlank() }
                        .joinToString("\n\n"),
                    // 人格线换掉工程口径；普通对话与定时任务保持原样。
                    companionPrompt = runProfile.contextProfile == "assistant",
                ),
                sessionId = request.effectiveModelSessionId,
                operationId = request.runId,
                initialUserMessageId = uiPayload?.promptMessageId(request.runId) ?: "user-${request.runId}",
                initialSupplementIndex = uiPayload?.lastSupplementIndex ?: 0,
                roleplayContext = roleplayContext,
                runProfile = runProfile,
                rewriteReply = request.operation == AgentRuntimeWire.OP_REWRITE_REPLY,
                compactOnly = request.operation == AgentRuntimeWire.OP_COMPACT,
                onContextSnapshot = { snapshot ->
                    // 压缩会把历史里的记忆写入摘要掉，下一轮需要重新注入最新记忆。
                    ConversationMemoryPins.forget(conversationId)
                    val committed = snapshot.copy(operationId = request.runId)
                    AgentRunCheckpointStore.saveContext(appContext, request.runId, committed)
                    session.updateContext(committed)
                },
                onTranscript = { transcript ->
                    AgentRunCheckpointStore.saveTranscript(appContext, request.runId, transcript)
                    session.updateTranscript(transcript)
                },
                capabilitiesProvider = { AgentToolCapabilities.capture(appContext) },
                prompt = request.prompt,
                assistantScreenContext = request.assistantScreenContext,
                personaContext = personaContext,
                extraSystemContext = listOfNotNull(
                    scheduledRunContext?.buildSystemGuidance()?.takeIf { it.isNotBlank() },
                ).joinToString("\n\n"),
                toolFilter = scheduledToolFilter,
                toolExecutor = runToolExecutor,
                images = request.images,
                history = request.history,
                runController = runController,
                skillContext = skillContext,
                memoryContext = memoryContext,
                runtimeMemory = runtimeMemory,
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
            // 只有「回复里真的说出了这条记忆」才算用到；被注入进上下文不算。
            // 否则常驻的规矩每轮 +1，last_hit_at 永远新鲜，衰减与最近使用召回都会失效。
            runCatching {
                val injected = memoryInjection ?: return@runCatching
                val used = MemoryUsageJudge.usedIds(injected.injection.items, completedResponse.content)
                if (used.isNotEmpty()) runBlocking { injected.repository.recordUsage(used) }
            }
            // 人格只在助理入口、且只在这一轮真的是对话时生长。
            // 压缩与改写也会走到这里，不能算「聊了一句」，否则每天会被悄悄喂进一堆空回合。
            if (runProfile === AgentRunProfile.ASSISTANT && request.operation == AgentRuntimeWire.OP_CHAT) {
                runCatching {
                    val now = System.currentTimeMillis()
                    PersonaSessionBuffer.checkDrift(PERSONA_SCOPE)
                    val longSession = PersonaSessionBuffer.noteTurn(now)
                    val batch = PersonaSessionBuffer.recordReply(PERSONA_SCOPE, completedResponse.content, now)
                    runBlocking {
                        val dao = PersonaDatabase.get(appContext).personaDao()
                        val persona = PersonaRepository(dao)
                        persona.log("chat.user", request.prompt.take(60), conversationId)
                        persona.log("chat.assistant", completedResponse.content.take(60), conversationId)
                        // 记下「助理这条线在用」，后台推进靠它判断该不该动。
                        persona.updateLife { life, _ -> life.copy(lastAssistantAt = now) }
                        if (batch != null) persona.learnExpressions(batch, PERSONA_SCOPE, now)
                        if (longSession) persona.record(PersonaEventKind.LONG_SESSION, "聊了四十多轮")
                        // 每轮抽取：这轮对它是件事就记下来（心情、关系、进行中的事、记忆）。
                        // 失败一律吞掉——记忆是加分项，不能拖累回复。
                        runCatching {
                            val threads = dao.activeThreads(8).map { it.title }
                            val ops = withTimeoutOrNull(DIGEST_TIMEOUT_MS) {
                                PersonaDigestClient(request.config, controller = runController)
                                    .extract(request.prompt, completedResponse.content, threads)
                            } ?: return@runCatching
                            if (ops.isEmpty) return@runCatching
                            PersonaDigestService(dao, persona).apply(ops, conversationId)
                            persona.learnReaction(ops.reaction)
                            PersonaMemoryBridge(
                                MemoryRepository.forScope(appContext, runProfile.memoryScope),
                            ).apply(ops.memories)
                        }
                        // 后台推进：整理 / 读点东西。放独立线程，不拖住这一轮的收尾。
                        kotlin.concurrent.thread(name = "persona-tick", isDaemon = true) {
                            runCatching {
                                runBlocking {
                                    PersonaTick.create(request.config, dao, appContext).run()
                                }
                            }
                        }
                    }
                }.onFailure { throwable ->
                    AndroidAgentLogger.warnThrottled("persona_learn_failed") {
                        "Persona learning skipped: type=${throwable.safeLogType()}"
                    }
                }
            }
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
            ConversationMemoryPins.forget(memoryConversationId)
            cancelled = runController.isCancelled || throwable is AgentRunCancelledException
            val modelFailure = throwable as? AgentModelExecutionException
            val message = if (cancelled) {
                AppStrings.get(R.string.runtime_err_stopped, "已停止")
            } else {
                throwable.message ?: throwable.javaClass.simpleName
            }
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
            runCatching { toolsBinding?.close() }
            runCatching { toolExecutor?.close() }
            runCatching { guiRun?.close() }
            runCatching { browserBinding?.close() }
            runSpan.finish()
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
        private const val PERSONA_SCOPE = "assistant"

        /** 每轮抽取最多等这么久；超时就当这轮没东西可记，不拖住回复。 */
        private const val DIGEST_TIMEOUT_MS = 25_000L

        internal fun supportsHistoryTool(operation: String): Boolean =
            operation == AgentRuntimeWire.OP_CHAT || operation == AgentRuntimeWire.OP_COMPACT

        internal fun buildRunTools(
            mcpTools: JSONArray,
            subagentAllowed: Boolean,
            includeHistoryTool: Boolean,
            includeCharacterMemoryTools: Boolean,
            isToolEnabled: (String) -> Boolean = Prefs::isToolEnabled,
            includeScheduledManageTool: Boolean = false,
            includeScheduledSelfRunTools: Boolean = false,
            includeImageGenTool: Boolean = false,
        ): JSONArray = JSONArray(mcpTools.toString()).also { tools ->
            if (subagentAllowed) AgentSubagentToolCatalog.appendSchemas(tools)
            if (includeHistoryTool) tools.put(AgentConversationToolCatalog.schema())
            if (includeScheduledManageTool) ScheduledTaskToolCatalog.appendManageTool(tools)
            if (includeScheduledSelfRunTools) ScheduledTaskToolCatalog.appendSelfRunTools(tools)
            if (includeImageGenTool) ImageGenToolCatalog.appendTo(tools)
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
}

/**
 * 记忆注入的单一入口：条目库优先，迁移完成前回落到 Markdown 快照。
 *
 * 回落顺序不能反——条目库已有内容时说明迁移跑过，此时再看 Markdown
 * 会把两份数据混着注入，模型看到互相矛盾的记忆。
 */
private class InjectedMemory(
    val injection: MemoryInjection,
    val repository: MemoryRepository,
)

/**
 * 记忆注入的单一入口：条目库优先，迁移完成前回落到 Markdown 快照。
 *
 * 回落顺序不能反——条目库已有内容时说明迁移跑过，此时再看 Markdown
 * 会把两份数据混着注入，模型看到互相矛盾的记忆。
 *
 * 返回注入结果与它用的仓储，run 结束后拿回复判定「实际使用」，
 * 注入本身不记命中。
 */
private fun injectedOrMarkdown(
    appContext: Context,
    conversationId: String?,
    scope: String,
    contextWindow: Int?,
    query: String?,
    markdown: () -> AgentMemorySnapshot,
): InjectedMemory = runBlocking {
    val repository = MemoryRepository.forScope(appContext, scope)
    val injection = MemoryInjectionBuilder.build(repository, contextWindow, query)
    if (injection.hasContent) {
        return@runBlocking InjectedMemory(injection, repository)
    }
    InjectedMemory(
        injection = MemoryInjection(
            context = ConversationMemoryPins.contextFor(conversationId, markdown(), contextWindow),
            items = emptyList(),
        ),
        repository = repository,
    )
}
