package io.github.mangi.eta.ui.state

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import kotlinx.coroutines.CoroutineScope

/**
 * 记忆页的状态壳。
 *
 * MEMORY.md 那套已经下线，现实记忆迁到 memlocal 引擎，页面暂不提供浏览与编辑。
 * 这里保留类和方法签名，只是不再读写任何存储——**不能让调用方以为它在工作**，
 * 所以状态里带一句明确说明。
 *
 * 后续要做的是一套读 memlocal 条目的只读浏览页，那时这个壳整体替换掉。
 */
internal class AgentMemoryStore(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") private val scope: CoroutineScope,
) {

    var memoryState by mutableStateOf(AgentMemoryUiState(isLoading = false, notice = NOTICE))
        private set

    fun refreshMemory() {
        memoryState = memoryState.copy(isLoading = false, notice = NOTICE)
    }

    fun updateMemoryDraft(@Suppress("UNUSED_PARAMETER") content: String) = Unit

    fun setMemoryEnabled(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = Unit

    fun saveMemory() = Unit

    fun clearMemory() = Unit

    fun dismissMemoryNotice() {
        memoryState = memoryState.copy(notice = null)
    }

    companion object {
        const val MAX_FILE_BYTES = 1024 * 1024
        const val NOTICE = "记忆已迁移到新的记忆引擎，此页暂不提供浏览。可在设置里预热引擎，或直接问助手。"
    }
}
