package io.github.mangi.eta.agent.memory

/**
 * 写入前的脱敏：11 类高置信模式整段替换成 `[REDACTED:type]`。
 *
 * 原则是「宁可少替，不可把正常文字替坏」：每一条都要求结构特征足够强，
 * 拿不准的宁可不认。替错了会毁掉一条真记忆，替漏了只是少脱敏一次，
 * 后者的代价比前者小。
 *
 * 规则清单（每条后面是正例 / 反例）：
 *
 * | type | 正例 | 反例 |
 * |---|---|---|
 * | private_key | `-----BEGIN RSA PRIVATE KEY-----…-----END RSA PRIVATE KEY-----` | `私钥文件在 ~/.ssh 下` |
 * | api_key | `sk-abcdefghijklmnop1234` | `sku-123456` / 无前缀的编号 |
 * | credential | `access_token=abc123def456` | `token 这个词本身` |
 * | bearer_token | `Bearer eyJhbGciOiJIUzI1NiJ9.payload` | `Bearer 认证是一种方式` |
 * | id_card | `110101199003071234` | `123456789012345678`（生日段不合法） |
 * | phone | `13812345678` | `1381234567`（10 位）/ `138123456789`（12 位） |
 * | password | `密码：Abc12345` / `password=Abc12345` | `密码管理很重要` |
 * | email | `zhangsan@example.com` | `@张三 你说的对` |
 * | bank_card | `6222 0212 3456 7890` / `6222021234567890` | `2024 年 12 月 31 日` |
 * | ip_address | `8.8.8.8` | `192.168.1.1`（私网不脱敏） |
 * | url_with_credentials | `https://admin:pw123@example.com/hook` | `https://example.com/a:b` |
 *
 * 纯函数，不碰数据库与 Android API。
 */
internal object MemoryPiiRedactor {

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var result = text
        RULES.forEach { rule -> result = rule.regex.replace(result) { rule.replacement } }
        // IP 要排除私网，正则表达不了「10.0.0.0/8 里的才算私网」，单独走一遍判定。
        return IPV4.replace(result) { match ->
            if (isPrivateAddress(match.value)) match.value else REDACTED_IP
        }
    }

    private const val REDACTED_IP = "[REDACTED:ip_address]"

    private class Rule(val type: String, val regex: Regex) {
        val replacement: String = "[REDACTED:$type]"
    }

    /**
     * 顺序即优先级：长的、结构强的先跑，替换掉之后后面的规则就不会再咬到同一段。
     * 比如 18 位身份证必须先于银行卡，否则会被当成 16–19 位卡号。
     */
    private val RULES: List<Rule> = listOf(
        // PEM 私钥块：BEGIN/END 之间整段抹掉。
        Rule(
            "private_key",
            Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"),
        ),
        // 粘贴到一半的私钥：没有 END 就吃到结尾。宁可多抹，不能漏。
        Rule("private_key", Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*")),
        // 协议://用户:口令@主机 —— 带凭据的 URL 整条替换，否则 host 与口令会各漏一半。
        Rule(
            "url_with_credentials",
            Regex("[a-zA-Z][a-zA-Z0-9+.\\-]*://[^\\s/@:]+:[^\\s/@]+@\\S+"),
        ),
        // Authorization: Bearer …，token 至少 16 位，避免把 "Bearer 认证" 这种句子替坏。
        Rule("bearer_token", Regex("(?i)\\bbearer\\s+[A-Za-z0-9\\-._~+/=]{16,}")),
        // key=value 形式的凭据。关键词是封闭清单，普通句子里的 token/secret 不会被当成凭据——
        // 必须真的跟着 : 或 = 和一个值。
        Rule(
            "credential",
            Regex(
                "(?i)\\b(?:access[_-]?key|secret[_-]?key|client[_-]?secret|access[_-]?token|" +
                    "refresh[_-]?token|api[_-]?key|apikey|secret|token)\\b\\s*[:=：]\\s*[^\\s,;，；]+",
            ),
        ),
        // 常见服务商的前缀式 key。没有前缀的一律不认，避免把普通编号替掉。
        Rule(
            "api_key",
            Regex(
                "\\b(?:sk-[A-Za-z0-9_\\-]{16,}|AKIA[0-9A-Z]{16}|gh[pousr]_[A-Za-z0-9]{20,}|" +
                    "xox[baprs]-[A-Za-z0-9\\-]{10,})",
            ),
        ),
        // 中文口令：值取到空白或标点为止，不吞掉后半句。
        Rule("password", Regex("(?i)(?:密码|口令)\\s*[:：=]\\s*[^\\s，。；、,;]+")),
        Rule("password", Regex("(?i)\\bpassword\\s*[:=：]\\s*[^\\s，。；、,;\"']+")),
        // 18 位身份证：6 位地区 + 合法生日 + 3 位顺序 + 校验位（可为 X）。
        Rule(
            "id_card",
            Regex(
                "(?<![0-9])[1-9][0-9]{5}(?:19|20)[0-9]{2}(?:0[1-9]|1[0-2])" +
                    "(?:0[1-9]|[12][0-9]|3[01])[0-9]{3}[0-9Xx](?![0-9])",
            ),
        ),
        // 带分隔的卡号：4-4-4-4（可带 1–3 位尾号）。
        Rule(
            "bank_card",
            Regex("(?<![0-9])(?:[0-9]{4}[ -]){3}[0-9]{4}(?:[ -]?[0-9]{1,3})?(?![0-9])"),
        ),
        // 连续 16–19 位数字。
        Rule("bank_card", Regex("(?<![0-9])[0-9]{16,19}(?![0-9])")),
        // 中国大陆手机号：1 + 3–9 开头，共 11 位，两侧不能还是数字。
        Rule("phone", Regex("(?<![0-9])1[3-9][0-9]{9}(?![0-9])")),
        Rule("email", Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")),
    )

    /** 四段点分十进制，每段 0–255，两侧不能是数字或点（否则只是长数字里的一段）。 */
    private val IPV4 = Regex(
        "(?<![0-9.])(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])" +
            "(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}(?![0-9.])",
    )

    /**
     * 私网、回环、链路本地、组播与保留段都不脱敏——它们不指向任何一台真实的机器，
     * 却经常出现在「路由器管理页 192.168.1.1」这种正常记忆里。
     */
    private fun isPrivateAddress(address: String): Boolean {
        val parts = address.split('.').map { it.toIntOrNull() ?: return true }
        if (parts.size != 4) return true
        val first = parts[0]
        val second = parts[1]
        return first == 0 ||
            first == 10 ||
            first == 127 ||
            (first == 169 && second == 254) ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            first >= 224
    }
}
