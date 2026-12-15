package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient

/**
 * 一次压缩决策时的输入预算明细。
 *
 * 只是把“窗口里还剩多少能装历史”拆开写清楚，每个值都带来源：
 * 窗口来自配置（`config`）才算数；输出预留只认模型声明（`config`）；
 * 安全余量与工具开销是本地估算（`estimate`），不冒充 provider 的 token 数。
 * 任何一项拿不到就留 null，不猜成 0 之后假装精确。
 */
internal data class AgentContextBudget(
    val windowTokens: Int?,
    val outputReserveTokens: Int?,
    val safetyMarginTokens: Int?,
    val toolOverheadTokens: Int?,
    val multimodalOverheadTokens: Int?,
    val usableTokens: Int?,
) {
    val windowSource: String get() = if (windowTokens != null) SOURCE_CONFIG else SOURCE_UNKNOWN
    val usableSource: String get() = if (usableTokens != null) SOURCE_ESTIMATE else SOURCE_UNKNOWN

    companion object {
        const val SOURCE_CONFIG = "config"
        const val SOURCE_ESTIMATE = "estimate"
        const val SOURCE_UNKNOWN = "unknown"

        /** 安全余量按窗口的比例估算；这是本地估算，不是 provider 声明。 */
        const val SAFETY_MARGIN_RATIO = 0.05

        /** 字符→token 的粗略换算（ASCII ~4 字符/token，明显低估中文），只用于开销估算。 */
        private const val CHARS_PER_TOKEN = 4

        fun estimateTokens(text: String): Int = (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

        fun compute(
            config: AgentModelClient.ModelConfig,
            tools: List<AgentToolDefinition>,
            messages: List<AgentMessage>,
        ): AgentContextBudget {
            val window = config.knownContextWindow
            val outputReserve = config.knownMaxOutputTokens
            val margin = window?.let { (it * SAFETY_MARGIN_RATIO).toInt().takeIf { value -> value > 0 } }
            val toolOverhead = tools.takeIf { it.isNotEmpty() }?.let { list ->
                list.sumOf { estimateTokens(it.toOpenAiToolJson().toString()) }
            }
            val images = messages.sumOf { message ->
                when (message) {
                    is AgentMessage.User -> message.parts.count { it is AgentUserContentPart.Image }
                    else -> 0
                }
            }.takeIf { it > 0 }
            // 多模态按固定常数粗估，不同 provider 计费口径不同，宁可标估算也不写精确数。
            val multimodal = images?.let { it * IMAGE_ESTIMATE_TOKENS }
            val usable = window?.let {
                (it - (outputReserve ?: 0) - (margin ?: 0) - (toolOverhead ?: 0) - (multimodal ?: 0))
                    .coerceAtLeast(0)
            }
            return AgentContextBudget(
                windowTokens = window,
                outputReserveTokens = outputReserve,
                safetyMarginTokens = margin,
                toolOverheadTokens = toolOverhead,
                multimodalOverheadTokens = multimodal,
                usableTokens = usable,
            )
        }

        private const val IMAGE_ESTIMATE_TOKENS = 1_000
    }
}
