package io.github.mangi.eta.agent.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMicroCompactorTest {

    private val window = 128_000
    private val trigger = 38_400 // 128K * 0.30

    @Test
    fun `below trigger leaves history untouched`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)

        val result = AgentMicroCompactor.prune(messages, 1, trigger - 1, window)

        assertFalse(result.changed)
        assertEquals("below_trigger", result.reason)
    }

    @Test
    fun `absolute threshold fires on a one million window`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)

        // 窗口 1M 时比例阈值是 300K，绝对阈值 64K 必须先到。
        val result = AgentMicroCompactor.prune(messages, 1, 65_000, 1_000_000)

        assertTrue(result.changed)
        assertEquals("applied", result.reason)
    }

    @Test
    fun `short tool results are never replaced`() {
        val messages = conversation(oldResultChars = 300, recentResultChars = 200)
        val before = messages.toString()

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertFalse(result.changed)
        assertEquals(before, messages.toString())
    }

    @Test
    fun `recent window stays intact`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertTrue(result.changed)
        // 最后 20 条一条都不能少，且内容仍是原文。
        val length = messages.length()
        for (index in length - 20 until length) {
            val content = messages.getJSONObject(index).optString("content")
            assertFalse("recent message $index was pruned", content.startsWith("[工具结果已省略"))
        }
    }

    @Test
    fun `placeholder keeps tool name and tool call id`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)

        AgentMicroCompactor.prune(messages, 1, trigger, window)

        val pruned = (0 until messages.length())
            .map { messages.getJSONObject(it) }
            .filter { it.optString("role") == "tool" }
            .first { it.optString("content").startsWith("[工具结果已省略") }
        assertTrue(pruned.optString("content").contains("terminal"))
        assertTrue(pruned.optString("tool_call_id").isNotBlank())
    }

    @Test
    fun `pruning twice is a no-op`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)

        val first = AgentMicroCompactor.prune(messages, 1, trigger, window)
        assertTrue(first.changed)

        val second = AgentMicroCompactor.prune(messages, 1, trigger, window)
        assertFalse(second.changed)
    }

    @Test
    fun `skips when reclaiming does not pay for the cache break`() {
        // 旧结果只有 5K，断缓存要重写十几万字符，不划算。
        val messages = conversation(oldResultChars = 5_000, recentResultChars = 4_000)

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertFalse(result.changed)
        assertEquals("not_worth_it", result.reason)
    }

    @Test
    fun `image data urls are replaced with a placeholder`() {
        val messages = conversation(oldResultChars = 20_000, recentResultChars = 200)
        // 插在开头附近的一条大图，应该和旧工具结果一起被清掉。
        messages.put(2, user("看看这个 data:image/png;base64," + "A".repeat(80_000)))

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertTrue(result.changed)
        val prunedUser = messages.getJSONObject(2).optString("content")
        assertTrue(prunedUser.startsWith("[截图已省略"))
    }

    @Test
    fun `read result referenced by a later edit is kept`() {
        val messages = JSONArray()
        messages.put(system("sys"))
        messages.put(user("开始"))
        messages.put(assistantCall("read_1", "read_file", """{"path":"/a.kt"}"""))
        messages.put(tool("read_1", "源文件原文 " + "a".repeat(20_000)))
        messages.put(assistantCall("edit_1", "edit_file", """{"path":"/a.kt"}"""))
        messages.put(tool("edit_1", "ok"))
        appendBulk(messages)

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertTrue(result.changed)
        val kept = (0 until messages.length())
            .map { messages.getJSONObject(it) }
            .first { it.optString("tool_call_id") == "read_1" }
        assertTrue(
            "被后续编辑引用的读取结果必须保留原文",
            kept.optString("content").startsWith("源文件原文"),
        )
    }

    @Test
    fun `superseded read is replaced by a path marker`() {
        val messages = JSONArray()
        messages.put(system("sys"))
        messages.put(user("开始"))
        messages.put(assistantCall("read_1", "read_file", """{"path":"/a.kt"}"""))
        messages.put(tool("read_1", "旧版本 " + "a".repeat(20_000)))
        appendBulk(messages)
        // 最近窗口内重新读取同一文件：旧的那次已过期。
        messages.put(assistantCall("read_2", "read_file", """{"path":"/a.kt"}"""))
        messages.put(tool("read_2", "新版本 " + "b".repeat(200)))

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertTrue(result.changed)
        val old = (0 until messages.length())
            .map { messages.getJSONObject(it) }
            .first { it.optString("tool_call_id") == "read_1" }
        assertTrue(old.optString("content").startsWith("[旧读取已被后续读取取代"))
        assertTrue(old.optString("content").contains("/a.kt"))
    }

    @Test
    fun `oversized in-use read is still cleared`() {
        val messages = JSONArray()
        messages.put(system("sys"))
        messages.put(user("开始"))
        messages.put(assistantCall("read_1", "read_file", """{"path":"/big.kt"}"""))
        messages.put(tool("read_1", "a".repeat(40_000)))
        messages.put(assistantCall("edit_1", "edit_file", """{"path":"/big.kt"}"""))
        messages.put(tool("edit_1", "ok"))
        appendBulk(messages)

        val result = AgentMicroCompactor.prune(messages, 1, trigger, window)

        assertTrue(result.changed)
        val cleared = (0 until messages.length())
            .map { messages.getJSONObject(it) }
            .first { it.optString("tool_call_id") == "read_1" }
        assertTrue(cleared.optString("content").startsWith("[旧读取已省略"))
        assertTrue(cleared.optString("content").contains("/big.kt"))
    }

    @Test
    fun `ascii and cjk are measured on the same token scale`() {
        // 40K 个汉字约 40K token，40K 个 ASCII 字符约 10K token。
        assertEquals(40_000, AgentMicroCompactor.estimateTokens("中".repeat(40_000)))
        assertEquals(10_000, AgentMicroCompactor.estimateTokens("a".repeat(40_000)))
    }

    private fun appendBulk(messages: JSONArray) {
        repeat(40) { index ->
            messages.put(assistantCall("call_$index", "terminal"))
            messages.put(tool("call_$index", "旧输出 " + "x".repeat(20_000)))
        }
        repeat(10) { index ->
            messages.put(assistantCall("recent_$index", "terminal"))
            messages.put(tool("recent_$index", "新输出 " + "y".repeat(200)))
        }
    }

    private fun conversation(oldResultChars: Int, recentResultChars: Int): JSONArray {
        val messages = JSONArray()
        messages.put(system("sys"))
        messages.put(user("开始"))
        // 40 组旧交换：足够长，且落在最近窗口之外。
        repeat(40) { index ->
            messages.put(assistantCall("call_$index", "terminal"))
            messages.put(tool("call_$index", "旧输出 " + "x".repeat(oldResultChars)))
        }
        // 最近窗口内的短交换。
        repeat(10) { index ->
            messages.put(assistantCall("recent_$index", "terminal"))
            messages.put(tool("recent_$index", "新输出 " + "y".repeat(recentResultChars)))
        }
        return messages
    }

    private fun system(text: String) = JSONObject()
        .put("role", "system")
        .put("content", text)

    private fun user(text: String) = JSONObject()
        .put("role", "user")
        .put("content", text)

    private fun assistantCall(id: String, name: String, arguments: String = "{}") = JSONObject()
        .put("role", "assistant")
        .put("content", "")
        .put(
            "tool_calls",
            JSONArray().put(
                JSONObject()
                    .put("id", id)
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", name)
                            .put("arguments", arguments),
                    ),
            ),
        )

    private fun tool(id: String, text: String) = JSONObject()
        .put("role", "tool")
        .put("tool_call_id", id)
        .put("content", text)
}
