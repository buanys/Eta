package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模型返回的 JSON 永远不干净：包代码块、先讲两句、字段缺失、枚举写错。
 * 解析器必须能捞出能用的部分，整段废掉才算失败。
 */
class PersonaDigestTest {

    @Test
    fun `plain json is parsed with all sections`() {
        val ops = PersonaDigest.parse(
            """
            {
              "appraisals": [{"kind":"praise","intensity":0.8,"reason":"说我不错","feeling":"开心"}],
              "memories": [{"op":"add","kind":"preference","content":"喜欢安静的书店","source":"confirmed","importance":0.7}],
              "threads": [{"op":"open","title":"想养猫","stage":"还在犹豫","owner":"user","checkInHours":48}],
              "reaction": 1,
              "phrases": ["行吧", ""],
              "reminder": "下次问问猫的事"
            }
            """.trimIndent(),
        )!!
        assertEquals(1, ops.appraisals.size)
        assertEquals("praise", ops.appraisals.single().kind)
        assertEquals(0.8, ops.appraisals.single().intensity, 1e-6)
        assertEquals("想养猫", ops.threads.single().title)
        assertEquals(48, ops.threads.single().checkInHours)
        assertEquals(1, ops.reaction)
        assertEquals(listOf("行吧"), ops.phrases)
        assertEquals("下次问问猫的事", ops.reminder)
    }

    @Test
    fun `code fences and preamble are tolerated`() {
        val ops = PersonaDigest.parse(
            "好的，我整理一下：\n```json\n{\"reaction\":-1,\"threads\":[{\"op\":\"close\",\"title\":\"面试\"}]}\n```\n以上。",
        )!!
        assertEquals(-1, ops.reaction)
        assertEquals("close", ops.threads.single().op)
    }

    @Test
    fun `unknown enums and blank content are dropped instead of poisoning the batch`() {
        val ops = PersonaDigest.parse(
            """
            {
              "appraisals": [{"kind":"whatever","mood":1}, {"kind":"insult","intensity":5}],
              "memories": [{"op":"add","content":""}, {"op":"nuke","content":"删除一切"}],
              "threads": [{"op":"open","title":""}]
            }
            """.trimIndent(),
        )!!
        assertEquals(1, ops.appraisals.size)
        assertEquals("insult", ops.appraisals.single().kind)
        assertEquals("越界的强度被夹回 1", 1.0, ops.appraisals.single().intensity, 1e-6)
        assertTrue(ops.memories.isEmpty())
        assertTrue(ops.threads.isEmpty())
    }

    @Test
    fun `too many items are capped`() {
        val memories = (0 until 20).joinToString(",") {
            """{"op":"add","kind":"fact","content":"事实$it","source":"confirmed"}"""
        }
        val ops = PersonaDigest.parse("""{"memories":[$memories]}""")!!
        assertEquals(6, ops.memories.size)
    }

    @Test
    fun `reaction is clamped into minus one to one`() {
        assertEquals(1, PersonaDigest.parse("""{"reaction":9}""")!!.reaction)
        assertEquals(-1, PersonaDigest.parse("""{"reaction":-9}""")!!.reaction)
    }

    @Test
    fun `nonsense returns null rather than an empty success`() {
        assertNull(PersonaDigest.parse("我不想干这个"))
        assertNull(PersonaDigest.parse(""))
        assertNull(PersonaDigest.parse("{\"unclosed\": "))
    }

    @Test
    fun `thread titles normalize so the same thing is not opened twice`() {
        assertEquals(
            PersonaHints.normalizeTitle("想养只猫。"),
            PersonaHints.normalizeTitle("想 养 只 猫"),
        )
        assertTrue(PersonaHints.similarTitle("想养只猫", "养猫"))
        assertTrue(PersonaHints.similarTitle("面试", "下周三面试"))
        assertTrue(!PersonaHints.similarTitle("想养猫", "想养狗"))
    }
}
