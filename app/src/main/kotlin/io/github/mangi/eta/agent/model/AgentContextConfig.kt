package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentRunProfile
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import org.json.JSONArray

/**
 * [AgentContextSession] 的单一入参。
 *
 * 之前是十几个散开的构造参数，每加一种场景就再挂一个。收敛成一个对象之后：
 * 新增策略只需要在这里加字段，构造点只改一处。
 */
internal class AgentContextConfig(
    /** 模型配置：窗口大小、自动压缩开关，以及传给摘要器的模型参数。 */
    val modelConfig: AgentModelClient.ModelConfig,
    /** 运行中的消息数组，压缩会原地改写它。 */
    val messages: JSONArray,
    /** 前缀里系统消息的条数，历史从这里开始。 */
    val systemCount: Int,
    /** 本次运行的标识，用于事件与快照。 */
    val operationId: String,
    val provider: AgentProviderClient,
    val runController: AgentRunController,
    val sensitiveIds: () -> Set<String>,
    val onEvent: (AgentEvent) -> Unit,
    val onContextSnapshot: (AgentContextSnapshot) -> Unit,
    /** 运行 transcript 的当前长度，用于快照记录消费进度。 */
    val transcriptSize: () -> Int = { 0 },
    /** 角色扮演场景：摘要走角色投影，不写现实记忆。 */
    val roleplay: Boolean = false,
    /** 主工具在压缩后需要保留的调用签名。 */
    val mainToolsProvider: () -> JSONArray = { JSONArray() },
    val mainSessionId: String = operationId,
    val messageProjector: ((JSONArray) -> JSONArray)? = null,
    val enableCacheReuse: Boolean = false,
    /** 产品策略：聊天、助理、定时任务。差异从这里往下传。 */
    val runProfile: AgentRunProfile = AgentRunProfile.CHAT,
)
