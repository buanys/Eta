package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写入前清洗：剥思考段、丢工具原始返回、超长截断。纯 JVM。 */
class MemoryTextSanitizerTest {

    @Test
    fun `strips paired thinking blocks and keeps the rest`() {
        val raw = "<thinking>先想一下怎么答</thinking>老大喜欢美式咖啡。"
        val result = MemoryTextSanitizer.sanitize(raw)
        assertFalse(result.dropped)
        assertEquals("老大喜欢美式咖啡。", result.text)
    }

    @Test
    fun `strips every thinking block when there are several`() {
        val raw = "<think>一</think>正文<reasoning>二</reasoning>尾巴"
        assertEquals("正文尾巴", MemoryTextSanitizer.sanitize(raw).text)
    }

    @Test
    fun `truncates at an unclosed thinking tag`() {
        val raw = "正文很关键<thinking>还没想完的半截"
        val result = MemoryTextSanitizer.sanitize(raw)
        assertFalse(result.dropped)
        assertEquals("正文很关键", result.text)
    }

    @Test
    fun `drops payload that is entirely a json object`() {
        val result = MemoryTextSanitizer.sanitize("""{"ok":true,"data":[1,2,3]}""")
        assertTrue(result.dropped)
        assertEquals(MemoryTextSanitizer.REASON_TOOL_PAYLOAD, result.reason)
    }

    @Test
    fun `drops payload that is entirely a json array`() {
        assertTrue(MemoryTextSanitizer.sanitize("""[{"id":1},{"id":2}]""").dropped)
    }

    @Test
    fun `keeps text that merely starts with a brace but is not json`() {
        val raw = "{我记得这个配置是这样写的"
        val result = MemoryTextSanitizer.sanitize(raw)
        assertFalse(result.dropped)
        assertEquals(raw, result.text)
    }

    @Test
    fun `drops content that is empty after stripping`() {
        val result = MemoryTextSanitizer.sanitize("<thinking>只有思考</thinking>")
        assertTrue(result.dropped)
        assertEquals(MemoryTextSanitizer.REASON_EMPTY, result.reason)
    }

    @Test
    fun `truncates overlong content and records the original length`() {
        val raw = "长".repeat(MemoryTextSanitizer.MAX_CHARS + 500)
        val result = MemoryTextSanitizer.sanitize(raw)
        assertFalse(result.dropped)
        assertTrue(result.text.startsWith("长".repeat(MemoryTextSanitizer.MAX_CHARS)))
        assertTrue(result.text.endsWith("…（原 ${raw.length} 字）"))
    }

    @Test
    fun `keeps short text untouched`() {
        val raw = "  老大用的手机是 Pixel。  "
        assertEquals("老大用的手机是 Pixel。", MemoryTextSanitizer.sanitize(raw).text)
    }
}
