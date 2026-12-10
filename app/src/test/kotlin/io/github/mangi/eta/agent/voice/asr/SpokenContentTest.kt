package io.github.mangi.eta.agent.voice.asr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空结果判定的边界。
 *
 * 识别的空白文本不一定真的是空串：对着静音，服务端常回一个「。」「……」或者几个空白，
 * 这些都必须被挡在发送之前，否则对话里会出现一条只有标点的消息。
 */
class SpokenContentTest {
    @Test
    fun `完全空串不算内容`() {
        assertFalse("".hasSpokenContent())
    }

    @Test
    fun `纯空白不算内容`() {
        assertFalse("   ".hasSpokenContent())
        assertFalse("\n\t ".hasSpokenContent())
        assertFalse("\u00A0\u200B".hasSpokenContent())
    }

    @Test
    fun `纯中文标点不算内容`() {
        assertFalse("。".hasSpokenContent())
        assertFalse("，。！？".hasSpokenContent())
        assertFalse("……".hasSpokenContent())
        assertFalse("「」".hasSpokenContent())
    }

    @Test
    fun `纯英文标点不算内容`() {
        assertFalse(".".hasSpokenContent())
        assertFalse("...?!".hasSpokenContent())
        assertFalse("- —".hasSpokenContent())
    }

    @Test
    fun `单个汉字算内容`() {
        assertTrue("嗯".hasSpokenContent())
        assertTrue("好".hasSpokenContent())
    }

    @Test
    fun `字母数字算内容`() {
        assertTrue("hello".hasSpokenContent())
        assertTrue("123".hasSpokenContent())
        assertTrue("打开微信".hasSpokenContent())
    }

    @Test
    fun `标点里夹一个字也算内容`() {
        assertTrue("。好。".hasSpokenContent())
        assertTrue("……嗯".hasSpokenContent())
    }
}
