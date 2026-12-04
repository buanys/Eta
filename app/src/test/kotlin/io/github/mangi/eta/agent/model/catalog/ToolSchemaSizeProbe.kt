package io.github.mangi.eta.agent.model.catalog

import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import java.io.File
import org.junit.Test

/**
 * 一次性探针：测量工具 schema 的实际体积，用于评估每轮固定开销。
 * 不参与常规断言，跑完把报告写到 build/tool-schema-size.txt。
 */
class ToolSchemaSizeProbe {
    private data class ToolStat(
        val name: String,
        val chars: Int,
        val descChars: Int,
        val paramChars: Int,
        val cjk: Int,
        val ascii: Int,
    )

    private fun measure(name: String, config: String, tools: org.json.JSONArray): Pair<String, List<ToolStat>> {
        val stats = (0 until tools.length()).map { index ->
            val function = tools.getJSONObject(index).getJSONObject("function")
            val toolName = function.getString("name")
            val desc = function.optString("description", "")
            val params = function.optJSONObject("parameters")?.toString().orEmpty()
            val whole = function.toString()
            ToolStat(
                name = toolName,
                chars = whole.length,
                descChars = desc.length,
                paramChars = params.length,
                cjk = whole.count { it.code in 0x4E00..0x9FFF },
                ascii = whole.count { it.code < 128 },
            )
        }
        val totalChars = stats.sumOf { it.chars }
        val totalCjk = stats.sumOf { it.cjk }
        val totalAscii = stats.sumOf { it.ascii }
        val estimatedTokens = totalCjk + (totalAscii + 3) / 4
        val sb = StringBuilder()
        sb.appendLine("=== $config ===")
        sb.appendLine("tools=${stats.size} chars=$totalChars cjk=$totalCjk ascii=$totalAscii est_tokens=$estimatedTokens")
        sb.appendLine("--- 按体积降序 ---")
        stats.sortedByDescending { it.chars }.forEach { s ->
            sb.appendLine(
                "%6d  %5d(d) %6d(p)  %s".format(s.chars, s.descChars, s.paramChars, s.name)
            )
        }
        sb.appendLine()
        return config to stats
    }

    @Test
    fun reportToolSchemaSize() {
        val full = measure(
            "full",
            "terminal+browser+direct+reads+actions+skill+memory",
            AgentToolCatalog.build(
                terminalTools = true,
                browserTools = true,
                deviceDirectTools = true,
                deviceSensitiveReadTools = true,
                deviceSensitiveActionTools = true,
                skillGitHubDiscovery = true,
                skillGitHubInstall = true,
                memoryTools = true,
                memoryWritable = true,
                capabilities = AgentToolCapabilities(rootAvailable = true),
                localWebSearch = true,
            ),
        )

        val noRoot = measure(
            "no-root",
            "同上但 root 不可用",
            AgentToolCatalog.build(
                terminalTools = true,
                browserTools = true,
                deviceDirectTools = true,
                deviceSensitiveReadTools = true,
                deviceSensitiveActionTools = true,
                skillGitHubDiscovery = true,
                skillGitHubInstall = true,
                memoryTools = true,
                memoryWritable = true,
                capabilities = AgentToolCapabilities(rootAvailable = false),
                localWebSearch = true,
            ),
        )

        val minimal = measure(
            "minimal",
            "默认配置，无 terminal/browser/敏感读/动作/memory",
            AgentToolCatalog.build(
                terminalTools = false,
                browserTools = false,
                deviceDirectTools = true,
                deviceSensitiveReadTools = false,
                deviceSensitiveActionTools = false,
                skillGitHubDiscovery = true,
                skillGitHubInstall = true,
                memoryTools = false,
                capabilities = AgentToolCapabilities(rootAvailable = true),
            ),
        )

        val report = buildString {
            appendLine("工具 schema 体积报告")
            appendLine("token 估算：中文 1 字≈1 token，ASCII 4 字符≈1 token")
            appendLine()
            appendLine(full.first + " -> chars=" + full.second.sumOf { it.chars } + " tools=" + full.second.size)
            appendLine(noRoot.first + " -> chars=" + noRoot.second.sumOf { it.chars } + " tools=" + noRoot.second.size)
            appendLine(minimal.first + " -> chars=" + minimal.second.sumOf { it.chars } + " tools=" + minimal.second.size)
            appendLine()
            // 重跑一次拿明细（measure 只返回统计，明细在下面统一渲染）
            listOf(full, noRoot, minimal).forEach { (config, stats) ->
                val chars = stats.sumOf { it.chars }
                val cjk = stats.sumOf { it.cjk }
                val ascii = stats.sumOf { it.ascii }
                appendLine("=== $config ===")
                appendLine("tools=${stats.size} chars=$chars cjk=$cjk ascii=$ascii est_tokens=${cjk + (ascii + 3) / 4}")
                stats.sortedByDescending { it.chars }.take(20).forEach { s ->
                    appendLine("%6d  %s".format(s.chars, s.name))
                }
                appendLine()
            }
            appendLine("=== 全量明细（full）===")
            full.second.sortedByDescending { it.chars }.forEach { s ->
                appendLine("%6d | desc %5d | params %6d | %s".format(s.chars, s.descChars, s.paramChars, s.name))
            }
        }
        val out = File("/data/data/com.termux/files/home/Eta/build/tool-schema-size.txt")
        out.parentFile?.mkdirs()
        out.writeText(report)
        println("WROTE ${out.absolutePath} bytes=${report.length}")
    }
}
