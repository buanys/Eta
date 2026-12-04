package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.skill.SkillContext
import java.io.File
import org.junit.Test

/**
 * 一次性探针：测量系统提示词的实际体积，用于评估每轮固定开销。
 */
class SystemPromptSizeProbe {
    private fun estimate(chars: Int, cjk: Int, ascii: Int): Int = cjk + (ascii + 3) / 4

    @Test
    fun reportSystemPromptSize() {
        val config = AgentModelClient.ModelConfig(
            baseUrl = "https://example.com/v1",
            apiKey = "",
            model = "test-model",
            systemPrompt = "", // 用户自定义系统提示默认为空，这里按空测
            terminalTools = true,
            browserTools = true,
            deviceDirectTools = true,
            deviceSensitiveReadTools = true,
            deviceSensitiveActionTools = true,
            subagentTools = true,
        )
        listOf(true, false).forEach { rootAvailable ->
            val messages = AgentPromptBuilder.buildSystemMessages(
                config = config,
                skillContext = SkillContext.EMPTY,
                memoryContext = AgentMemoryContext.DISABLED,
                rootAvailable = rootAvailable,
            )
            val sb = StringBuilder()
            var totalChars = 0
            var totalCjk = 0
            var totalAscii = 0
            for (index in 0 until messages.length()) {
                val content = messages.getJSONObject(index).optString("content", "")
                val cjk = content.count { it.code in 0x4E00..0x9FFF }
                val ascii = content.count { it.code < 128 }
                val est = estimate(content.length, cjk, ascii)
                totalChars += content.length
                totalCjk += cjk
                totalAscii += ascii
                sb.appendLine(
                    "msg[$index] chars=${content.length} cjk=$cjk ascii=$ascii est_tokens=$est"
                )
                sb.appendLine("   head: " + content.take(60).replace("\n", " "))
            }
            sb.appendLine(
                "TOTAL root=$rootAvailable messages=${messages.length()} chars=$totalChars " +
                    "cjk=$totalCjk ascii=$totalAscii est_tokens=${estimate(totalChars, totalCjk, totalAscii)}"
            )
            val out = File("/data/data/com.termux/files/home/Eta/build/system-prompt-size-$rootAvailable.txt")
            out.parentFile?.mkdirs()
            out.writeText(sb.toString())
            println("WROTE ${out.absolutePath}")
            println(sb.toString())
        }
    }
}
