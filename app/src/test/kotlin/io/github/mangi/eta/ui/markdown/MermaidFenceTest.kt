package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 围栏识别的容错：模型偶尔会把 "mermaid" 写在裸围栏的正文第一行，
 * 这时 language 是空的，不能因此退化成普通代码块。
 */
class MermaidFenceTest {

    private fun parseMarkdown(source: String): List<MarkdownBlock> =
        StreamingGfmParserSession().parse(source = source, isComplete = true).document.blocks

    @Test
    fun fencedWithMermaidLanguageProducesMermaidBlock() {
        val blocks = parseMarkdown("```mermaid\nflowchart LR\n  A --> B\n```")
        assertEquals(1, blocks.filterIsInstance<MarkdownMermaid>().size)
    }

    @Test
    fun bareFenceWithMermaidOnFirstLineProducesMermaidBlock() {
        val blocks = parseMarkdown("```\nmermaid\nflowchart LR\n  A --> B\n```")
        val mermaid = blocks.filterIsInstance<MarkdownMermaid>()
        assertEquals(1, mermaid.size)
        // "mermaid" 这一行是标记，不是图的内容，必须从源码里剔掉。
        assertEquals(false, mermaid.single().spec.code.contains("mermaid"))
    }

    @Test
    fun bareFenceWithOtherContentStaysPlainCode() {
        val blocks = parseMarkdown("```\nval x = 1\n```")
        assertEquals(0, blocks.filterIsInstance<MarkdownMermaid>().size)
    }
}
