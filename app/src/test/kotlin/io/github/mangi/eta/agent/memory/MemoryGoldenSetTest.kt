package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.defaultImportance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 记忆注入的金标集。
 *
 * 每条用例写明「问法 → 该出现哪条、不该出现哪条」。它测的是
 * [MemoryInjectionBuilder.assemble]——纯函数，不碰 Room，所以能在
 * `./gradlew :app:testDebugUnitTest` 里跑（这台机器上 Robolectric 跑不了）。
 *
 * 检索本身（FTS 是否命中）不在这里测：`candidates` 直接模拟 B / C 两路的结果。
 * 这样失败点能定位到「组装逻辑」而不是 SQL。
 */
class MemoryGoldenSetTest {

    private val now = 1_800_000_000_000L
    private val oneDay = 86_400_000L

    private fun mem(
        id: String,
        kind: MemoryKind,
        subject: String,
        content: String,
        confidence: Double = 0.9,
        source: MemorySource = MemorySource.USER,
        importance: Double = kind.defaultImportance,
        pinned: Int = 0,
        expiresAt: Long? = null,
        ageDays: Long = 1L,
    ) = MemoryEntry(
        id = id,
        scope = "main",
        kind = kind,
        subject = subject,
        content = content,
        payloadJson = "{}",
        confidence = confidence,
        importance = importance,
        strength = 1.0,
        expiresAt = expiresAt,
        pinned = pinned,
        source = source,
        evidenceId = null,
        status = "active",
        validFrom = now - ageDays * oneDay,
        validTo = null,
        supersededBy = null,
        revision = 0,
        createdAt = now - ageDays * oneDay,
        updatedAt = now - ageDays * oneDay,
        lastHitAt = null,
        hitCount = 0,
    )

    private data class Case(
        val name: String,
        val memories: List<MemoryEntry>,
        val query: String? = null,
        val candidates: List<String> = emptyList(),
        val present: List<String> = emptyList(),
        val absent: List<String> = emptyList(),
    )

    private fun run(case: Case): Set<String> {
        val byId = case.memories.associateBy { it.id }
        val injection = MemoryInjectionBuilder.assemble(
            active = case.memories,
            candidates = case.candidates.mapNotNull { byId[it] },
            contextWindow = 128_000,
            now = now,
            query = case.query,
        )
        return injection.items.map { it.id }.toSet()
    }

    private val identity = mem("id", MemoryKind.FACT, "user", "老大是大学生")
    private val pet = mem("pet", MemoryKind.FACT, "user", "老大养了一只猫")
    private val coffee = mem("coffee", MemoryKind.PREFERENCE, "user", "老大喜欢喝美式咖啡")
    private val wechatFact = mem("wx", MemoryKind.FACT, "app:微信", "微信里有个工作群")
    private val wechatRule = mem("wxr", MemoryKind.CONSTRAINT, "app:微信", "微信里不要发长语音")
    private val lessonRule = mem("lesson", MemoryKind.AUTHORIZATION, "app:日历", "可以代为创建日程")
    private val tabooJob = mem("tj", MemoryKind.TABOO, "topic:工作", "不要主动提工作")
    private val jobFact = mem("jf", MemoryKind.FACT, "topic:工作", "老大最近工作压力很大")
    private val cacheFact = mem("cache", MemoryKind.FACT, "topic:缓存", "缓存策略分三层")
    private val chengdu = mem("cd", MemoryKind.FACT, "place:合川", "老大住在合川")
    private val zhang = mem("zh", MemoryKind.PREFERENCE, "person:张三", "张三喜欢喝美式")

    private val cases = listOf(
        Case("身份事实无问法也常驻", listOf(identity), present = listOf("id")),
        Case("偏好无问法也常驻", listOf(coffee), present = listOf("coffee")),
        Case("关于联系人的偏好常驻", listOf(zhang), present = listOf("zh")),
        Case("app 事实无问法不注入", listOf(wechatFact), absent = listOf("wx")),
        Case("app 事实被问到时注入", listOf(wechatFact), query = "帮我在微信里回消息", present = listOf("wx")),
        Case("app 事实靠全文候选注入", listOf(wechatFact), query = "那个群", candidates = listOf("wx"), present = listOf("wx")),
        Case("规矩无问法也常驻", listOf(wechatRule), present = listOf("wxr")),
        Case("授权无问法也常驻", listOf(lessonRule), present = listOf("lesson")),
        Case("禁忌本身不展示", listOf(tabooJob), absent = listOf("tj")),
        Case("禁忌挡掉相关内容", listOf(tabooJob, jobFact), absent = listOf("jf")),
        Case("禁忌不影响无关条目", listOf(tabooJob, identity), present = listOf("id")),
        Case("话题事实被问到时注入", listOf(cacheFact), query = "缓存怎么做的", present = listOf("cache")),
        Case("话题事实无关时不注入", listOf(cacheFact), query = "今天天气怎么样", absent = listOf("cache")),
        Case("全文候选带来话题事实", listOf(cacheFact), query = "上次那个", candidates = listOf("cache"), present = listOf("cache")),
        Case("地点事实被问到时注入", listOf(chengdu), query = "合川下雨了吗", present = listOf("cd")),
        Case("地点事实无关时不注入", listOf(chengdu), query = "今天吃什么", absent = listOf("cd")),
        Case("过期条目不再注入", listOf(mem("old", MemoryKind.FACT, "user", "下周三开会", expiresAt = now - oneDay)), absent = listOf("old")),
        Case("未过期条目照常注入", listOf(mem("soon", MemoryKind.FACT, "user", "下周开会", expiresAt = now + oneDay)), present = listOf("soon")),
        Case(
            "陈旧的推断不再注入",
            listOf(mem("guess", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4, importance = 0.4, source = MemorySource.MODEL, ageDays = 400)),
            query = "口味",
            candidates = listOf("guess"),
            absent = listOf("guess"),
        ),
        Case(
            "新鲜的推断被召回时标注",
            listOf(mem("fresh", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4, importance = 0.4, source = MemorySource.MODEL)),
            query = "口味",
            candidates = listOf("fresh"),
            present = listOf("fresh"),
        ),
        Case("锁定的推断永不淡出", listOf(mem("pin", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4, importance = 0.4, source = MemorySource.MODEL, pinned = 1, ageDays = 400)), query = "口味", candidates = listOf("pin"), present = listOf("pin")),
        Case("规矩一年后仍然注入", listOf(mem("oldrule", MemoryKind.CONSTRAINT, "topic:夜间", "晚上十一点后不要提醒", ageDays = 365)), present = listOf("oldrule")),
        Case("事实一年后仍然注入", listOf(mem("oldfact", MemoryKind.FACT, "user", "老大是大学生", ageDays = 365)), present = listOf("oldfact")),
        Case("两条同主体事实同时存在", listOf(identity, pet), present = listOf("id", "pet")),
        Case("无关问法不会把话题事实一并带出", listOf(cacheFact, wechatFact), query = "今天天气怎么样", absent = listOf("cache", "wx")),
        Case("subject 匹配忽略大小写", listOf(mem("wc", MemoryKind.FACT, "app:wechat", "WeChat 里有工作群")), query = "wechat 怎么设置", present = listOf("wc")),
        Case("空白问法只留常驻段", listOf(identity, cacheFact), query = "   ", present = listOf("id"), absent = listOf("cache")),
        Case("空库输出为空", emptyList()),
        Case("只有禁忌时输出为空", listOf(tabooJob), query = "随便聊聊"),
        Case("候选里混入已过期条目也不会出现", listOf(mem("gone", MemoryKind.FACT, "topic:x", "临时安排", expiresAt = now - oneDay)), query = "临时安排", candidates = listOf("gone"), absent = listOf("gone")),
    )

    @Test
    fun `golden set`() {
        val failures = mutableListOf<String>()
        var expected = 0
        var hit = 0
        cases.forEach { case ->
            val ids = run(case)
            case.present.forEach { id ->
                expected++
                if (id in ids) hit++ else failures += "${case.name}：缺少 $id"
            }
            case.absent.forEach { id ->
                if (id in ids) failures += "${case.name}：不该出现 $id"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
        val recall = hit.toDouble() / expected
        assertTrue("recall@k = $recall", recall >= 0.8)
    }

    @Test
    fun `identity section is capped at twelve`() {
        val many = (1..20).map {
            mem("f$it", MemoryKind.FACT, "user", "第 $it 条关于老大的事实")
        }
        val injection = MemoryInjectionBuilder.assemble(many, emptyList(), 128_000, now)
        assertEquals(12, injection.items.size)
    }

    @Test
    fun `budget truncates and flags`() {
        // 预算有下限（500 会被夹到 MIN_CORE_CHARS = 4000），所以要塞得足够多。
        val many = (1..40).map {
            mem("r$it", MemoryKind.CONSTRAINT, "topic:规则$it", "第 $it 条很长的约束内容".padEnd(200, '。'))
        }
        val injection = MemoryInjectionBuilder.assemble(many, emptyList(), 8_000, now)
        assertTrue(injection.context.coreTruncated)
        assertTrue(injection.context.coreContent.length <= injection.context.coreBudgetChars)
    }

    @Test
    fun `revision changes when entries change`() {
        val a = MemoryInjectionBuilder.assemble(listOf(identity), emptyList(), 128_000, now)
        val b = MemoryInjectionBuilder.assemble(listOf(identity, pet), emptyList(), 128_000, now)
        assertTrue(a.context.revision != b.context.revision)
    }
}
