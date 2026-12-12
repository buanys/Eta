package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable
import io.github.mangi.eta.data.repository.AgentMemoryStore

/** 一条记忆在界面上的样子。字段全部来自 `get_memories` 的真实返回。 */
@Immutable
data class MemoryEntryUi(
    val id: String,
    val content: String,
    val type: String,
    val createdAt: Long,
    val confidence: Float,
    val accessCount: Int,
)

@Immutable
data class AgentMemoryUiState(
    val enabled: Boolean = true,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val draft: String = "",
    val savedContent: String = "",
    val draftBytes: Int = 0,
    val maxBytes: Int = AgentMemoryStore.MAX_FILE_BYTES,
    val coreBudgetChars: Int = 8_000,
    val notice: String? = null,
    /** memlocal 引擎当前会给模型看的上下文块。只读展示。 */
    val contextBlock: String = "",
    /** 库里一共多少条。 */
    val entryCount: Int = 0,
    /** 所有条目，仪表盘的「存量」带用。 */
    val entries: List<MemoryEntryUi> = emptyList(),
    /** 引擎开没开。 */
    val engineReady: Boolean = false,
    /** 向量模型状态。 */
    val modelState: String = "未加载",
    /** 最近的活动，最新的在前。 */
    val activities: List<io.github.mangi.eta.agent.memory.MemoryTelemetry.Activity> = emptyList(),
    /** 正在进行中的活动。 */
    val inFlight: List<io.github.mangi.eta.agent.memory.MemoryTelemetry.InFlight> = emptyList(),
    /** 用户画像：长期稳定的事实（称呼、城市、偏好……）。键是标签，值是一句话。 */
    val profileFacts: List<Pair<String, String>> = emptyList(),
    /** 用户画像：近期状态（在做的项目、最近关注的事）。 */
    val profileContext: List<Pair<String, String>> = emptyList(),
) {
    val hasUnsavedChanges: Boolean get() = draft != savedContent
    val canSave: Boolean
        get() = !isLoading && !isSaving && hasUnsavedChanges &&
            draftBytes <= maxBytes
}
