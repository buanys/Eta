package io.github.mangi.eta.ui.state

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.agent.memory.MemlocalEngine
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 记忆页的状态。
 *
 * MEMORY.md 那套已经下线，这里只读——从 memlocal 拿当前会给模型看的上下文块和条数。
 * 不再有编辑、保存、清空：记忆由抽取流程自动维护，手改一份快照没有意义。
 */
internal class AgentMemoryStore(
    private val context: Context,
    private val scope: CoroutineScope,
) {

    private val appContext = context.applicationContext

    var memoryState by mutableStateOf(AgentMemoryUiState(isLoading = true))
        private set

    fun refreshMemory() {
        memoryState = memoryState.copy(isLoading = true)
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    if (!MemlocalEngine.open(appContext)) {
                        return@runCatching Triple(false, 0, "")
                    }
                    // get_context 的 query 是必填，这里要列全部条目，用 get_memories。
                    val outcome = MemlocalEngine.execute(
                        "get_memories",
                        org.json.JSONObject().put("limit", 200),
                    )
                    val array = if (outcome.success) {
                        org.json.JSONObject(outcome.content).optJSONArray("memories")
                    } else {
                        null
                    }
                    val lines = (0 until (array?.length() ?: 0)).mapNotNull { i ->
                        val item = array!!.optJSONObject(i) ?: return@mapNotNull null
                        val text = item.optString("content").trim()
                        if (text.isEmpty()) null else "· $text"
                    }
                    Triple(true, MemlocalEngine.count(), lines.joinToString("\n"))
                }.getOrElse { throwable ->
                    Log.w("AgentMemoryStore", "读取记忆失败", throwable)
                    Triple(false, 0, "")
                }
            }
            val (ok, count, block) = loaded
            memoryState = memoryState.copy(
                isLoading = false,
                enabled = ok,
                entryCount = count,
                contextBlock = block,
                notice = if (ok) null else "记忆引擎不可用，检查设置里的预热状态",
            )
        }
    }

    // 下面几个是为了不改调用方签名而保留的空实现：记忆已不再手动编辑。

    fun updateMemoryDraft(@Suppress("UNUSED_PARAMETER") content: String) = Unit

    fun setMemoryEnabled(@Suppress("UNUSED_PARAMETER") enabled: Boolean) = Unit

    fun saveMemory() = Unit

    fun clearMemory() = Unit

    fun dismissMemoryNotice() {
        memoryState = memoryState.copy(notice = null)
    }

    companion object {
        const val MAX_FILE_BYTES = 1024 * 1024
    }
}
