package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写入前脱敏：11 类高置信模式。纯 JVM。 */
class MemoryPiiRedactorTest {

    @Test
    fun `redacts mainland phone numbers`() {
        assertEquals("手机号 [REDACTED:phone]", MemoryPiiRedactor.redact("手机号 13812345678"))
    }

    @Test
    fun `leaves ten and twelve digit numbers alone`() {
        assertEquals("1381234567", MemoryPiiRedactor.redact("1381234567"))
        assertEquals("138123456789", MemoryPiiRedactor.redact("138123456789"))
    }

    @Test
    fun `redacts email addresses`() {
        assertEquals("联系 [REDACTED:email] 即可", MemoryPiiRedactor.redact("联系 zhangsan@example.com 即可"))
    }

    @Test
    fun `redacts valid id cards but not invalid birthdays`() {
        assertEquals("[REDACTED:id_card]", MemoryPiiRedactor.redact("110101199003071234"))
        // 生日段 199013 不合法，不当身份证；但它仍是 18 位数字，会被银行卡规则收走
        val invalid = MemoryPiiRedactor.redact("110101199013071234")
        assertEquals("[REDACTED:bank_card]", invalid)
    }

    @Test
    fun `redacts prefixed api keys`() {
        assertEquals("[REDACTED:api_key]", MemoryPiiRedactor.redact("sk-abcdefghijklmnop1234"))
        // 没有前缀的编号不当 key，避免把普通订单号替掉
        assertEquals("sku-123456", MemoryPiiRedactor.redact("sku-123456"))
    }

    @Test
    fun `redacts key value credentials but leaves the bare word alone`() {
        assertEquals("config [REDACTED:credential]", MemoryPiiRedactor.redact("config access_token=abc123def456"))
        assertEquals("token 这个词本身不改", MemoryPiiRedactor.redact("token 这个词本身不改"))
    }

    @Test
    fun `redacts bearer tokens but not the word bearer`() {
        assertEquals("[REDACTED:bearer_token]", MemoryPiiRedactor.redact("Bearer eyJhbGciOiJIUzI1NiJ9.payload"))
        assertEquals("Bearer 认证是一种方式", MemoryPiiRedactor.redact("Bearer 认证是一种方式"))
    }

    @Test
    fun `redacts passwords in chinese and english forms`() {
        // 命中整段「密码：值」，标签一并替换，避免残留可猜的口令长度
        assertEquals("[REDACTED:password]", MemoryPiiRedactor.redact("密码：Abc12345"))
        assertEquals("[REDACTED:password]", MemoryPiiRedactor.redact("password=Abc12345"))
        assertEquals("密码管理很重要", MemoryPiiRedactor.redact("密码管理很重要"))
    }

    @Test
    fun `redacts urls that carry credentials`() {
        assertEquals(
            "[REDACTED:url_with_credentials]",
            MemoryPiiRedactor.redact("https://admin:pw123@example.com/hook"),
        )
        // 没有口令的 URL 不动
        assertEquals("https://example.com/a", MemoryPiiRedactor.redact("https://example.com/a"))
    }

    @Test
    fun `redacts public ip but keeps private ones`() {
        assertEquals("[REDACTED:ip_address]", MemoryPiiRedactor.redact("8.8.8.8"))
        assertEquals("192.168.1.1", MemoryPiiRedactor.redact("192.168.1.1"))
        assertEquals("10.0.0.5", MemoryPiiRedactor.redact("10.0.0.5"))
        assertEquals("127.0.0.1", MemoryPiiRedactor.redact("127.0.0.1"))
    }

    @Test
    fun `redacts bank cards with and without separators`() {
        assertEquals("[REDACTED:bank_card]", MemoryPiiRedactor.redact("6222 0212 3456 7890"))
        assertEquals("[REDACTED:bank_card]", MemoryPiiRedactor.redact("6222021234567890"))
        assertEquals("2024 年 12 月 31 日", MemoryPiiRedactor.redact("2024 年 12 月 31 日"))
    }

    @Test
    fun `redacts pem private key blocks`() {
        val raw = "-----BEGIN RSA PRIVATE KEY-----\nMIIEow\n-----END RSA PRIVATE KEY-----"
        assertEquals("[REDACTED:private_key]", MemoryPiiRedactor.redact(raw))
    }

    @Test
    fun `keeps ordinary prose unchanged`() {
        val raw = "老大喜欢在晚上写代码，通常用 Termux。"
        assertEquals(raw, MemoryPiiRedactor.redact(raw))
    }
}
