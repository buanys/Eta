package io.github.mangi.eta.ui.state

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.agent.memory.MemlocalEngine
import io.github.mangi.eta.agent.memory.MemoryTelemetry
import io.github.mangi.eta.agent.memory.embedding.BgeEmbedder
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import io.github.mangi.eta.ui.model.MemoryEntryUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant

/**
 * 记忆仪表盘的状态。
 *
 * 两块数据：**存量**（跑一次 `get_memories` 拿全量）和**运行时**（订阅
 * [MemoryTelemetry]，引擎自己推过来）。前者慢、按需刷新；后者实时、一直挂着。
 */
internal class AgentMemoryStore(
    private val context: Context,
    private val scope: CoroutineScope,
) {

    private val appContext = context.applicationContext

    var memoryState by mutableStateOf(AgentMemoryUiState(isLoading = true))
        private set

    init {
        // 运行时状态一直订阅，不用轮询
        scope.launch {
            MemoryTelemetry.activities.collect { activities ->
                memoryState = memoryState.copy(activities = activities)
            }
        }
        scope.launch {
            MemoryTelemetry.inFlight.collect { inFlight ->
                memoryState = memoryState.copy(inFlight = inFlight)
            }
        }
    }

    fun refreshMemory() {
        memoryState = memoryState.copy(
            isLoading = true,
            modelState = BgeEmbedder.stateLabel,
        )
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadAll() }
            memoryState = memoryState.copy(
                isLoading = false,
                enabled = loaded.ok,
                engineReady = loaded.ok,
                entryCount = loaded.count,
                entries = loaded.entries,
                modelState = BgeEmbedder.stateLabel,
                notice = if (loaded.ok) null else loaded.error,
                contextBlock = if (loaded.entries.isEmpty()) "" else "${loaded.entries.size} 条",
                profileFacts = loaded.facts,
                profileContext = loaded.context,
            )
        }
    }

    private data class Loaded(
        val ok: Boolean,
        val count: Int = 0,
        val entries: List<MemoryEntryUi> = emptyList(),
        val error: String? = null,
        val facts: List<Pair<String, String>> = emptyList(),
        val context: List<Pair<String, String>> = emptyList(),
    )

    private fun loadAll(): Loaded = runCatching {
        if (!MemlocalEngine.open(appContext)) {
            return@runCatching Loaded(ok = false, error = "引擎未启动")
        }
        val outcome = MemlocalEngine.execute("get_memories", JSONObject().put("limit", 500))
        if (!outcome.success) {
            return@runCatching Loaded(ok = false, error = outcome.content.take(80))
        }
        val array = JSONObject(outcome.content).optJSONArray("memories")
        val entries = (0 until (array?.length() ?: 0)).mapNotNull { index ->
            val item = array!!.optJSONObject(index) ?: return@mapNotNull null
            val content = item.optString("content").trim()
            if (content.isEmpty()) return@mapNotNull null
            MemoryEntryUi(
                id = item.optString("id"),
                content = content,
                type = item.optString("type", "factual"),
                createdAt = runCatching {
                    Instant.parse(item.optString("created_at")).toEpochMilli()
                }.getOrDefault(0L),
                confidence = item.optDouble("confidence", 1.0).toFloat(),
                accessCount = item.optInt("access_count", 0),
            )
        }
        Loaded(
            ok = true,
            count = MemlocalEngine.count(),
            entries = entries,
            facts = readProfileMap("static_facts"),
            context = readProfileMap("dynamic_context"),
        )
    }.getOrElse { throwable ->
        Log.w("AgentMemoryStore", "读取记忆失败", throwable)
        Loaded(ok = false, error = throwable.message?.take(80))
    }

    /** 画像是一张「标签 → 一句话」的表，按引擎给的顺序取出来。 */
    private fun readProfileMap(key: String): List<Pair<String, String>> {
        val outcome = MemlocalEngine.execute(
            "get_user_profile",
            JSONObject().put("user_id", MemlocalEngine.DEFAULT_SCOPE),
        )
        if (!outcome.success) return emptyList()
        return runCatching {
            val map = JSONObject(outcome.content).optJSONObject(key) ?: return emptyList()
            map.keys().asSequence().mapNotNull { name ->
                map.optString(name).trim().takeIf { it.isNotEmpty() }?.let { name to it }
            }.toList()
        }.getOrDefault(emptyList())
    }

}
