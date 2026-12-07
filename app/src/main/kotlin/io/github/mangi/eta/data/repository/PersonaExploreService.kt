package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaDigest
import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.agent.web.AgentWebTools
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaNoteEntity
import org.json.JSONArray
import org.json.JSONObject

/**
 * 它自己的事：挑一个话题、搜、真读一篇、写一句自己的感受。
 *
 * 三条硬要求（照 nook 的做法）：
 * 1. **只写读到的**。搜索失败、抓不到正文，都只落一条失败记录，绝不"假装读过"。
 * 2. 失败也留痕：生活区里能看到"想查 X，没搜到"，这是它不编的证据。
 * 3. 为对方查的事不提升它自己的兴趣：不养猫了，就不该继续追猫的攻略。
 */
internal class PersonaExploreService(
    private val dao: PersonaDao,
    private val web: AgentWebTools,
    private val client: PersonaLifeClient,
    private val memories: PersonaMemoryBridge,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Outcome(val note: PersonaNoteEntity?, val skipped: String = "")

    suspend fun run(topicOverride: String? = null): Outcome {
        val now = clock()
        val topic = topicOverride ?: pickTopic() ?: return Outcome(null, "没有可追的事")
        val results = search(topic)
        if (results.isEmpty()) {
            return record(topic, ok = false, why = "没搜到靠谱的内容", now = now)
        }
        for (candidate in results.take(2)) {
            val page = fetch(candidate.url) ?: continue
            if (page.text.length < 300) continue
            val note = runCatching { client.note(topic, page.title, page.text) }.getOrNull() ?: continue
            val entity = PersonaNoteEntity(
                id = idFor(topic, candidate.url, now),
                topic = topic,
                title = note.title,
                url = candidate.url,
                feeling = note.feeling,
                share = note.share,
                why = note.why,
                ok = 1,
                createdAt = now,
            )
            dao.upsertNote(entity)
            memories.apply(
                listOf(
                    PersonaDigest.MemoryOp(
                        op = "add",
                        kind = "self",
                        content = "读了《${page.title.take(40)}》：${note.feeling.ifBlank { note.title }}",
                        source = "self",
                        importance = 0.6,
                    ),
                ),
            )
            pushThread(topic, note.title, now)
            return Outcome(entity)
        }
        return record(topic, ok = false, why = "打开页面失败，没读到正文", now = now)
    }

    private suspend fun record(topic: String, ok: Boolean, why: String, now: Long): Outcome {
        val entity = PersonaNoteEntity(
            id = idFor(topic, why, now),
            topic = topic,
            title = if (ok) "" else "想查 $topic",
            feeling = why,
            ok = if (ok) 1 else 0,
            createdAt = now,
        )
        dao.upsertNote(entity)
        return Outcome(entity)
    }

    /** 先看它自己在追的事，再看对方的事；都不碰最近查过的话题。 */
    private suspend fun pickTopic(): String? {
        val recent = dao.notes(5).map { it.topic }.toSet()
        val self = dao.openThreads("self").map { it.title }
        val user = dao.openThreads("user").map { it.title }
        // 没有进行中的事时，退到人格卡里「在意」的那几件——否则刚装完永远没话题。
        val fallback = runCatching {
            val raw = dao.profile()?.json
            val merged = raw?.let { PersonaProfile.upgrade(it) } ?: raw
            PersonaProfile.card(merged ?: PersonaProfile.DEFAULT_JSON).topics
        }.getOrDefault(emptyList())
        return (self + user + fallback).firstOrNull { it !in recent && it.isNotBlank() }
    }

    private data class Hit(val title: String, val url: String)

    private data class Page(val title: String, val text: String)

    private fun search(topic: String): List<Hit> = runCatching {
        val raw = web.execute(
            "web_search",
            JSONObject().put("query", topic).put("max_results", 5),
        )
        val json = JSONObject(raw)
        val results = json.optJSONArray("results") ?: JSONArray()
        (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val url = item.optString("url").trim()
            if (url.isBlank()) return@mapNotNull null
            Hit(item.optString("title").trim().take(80), url)
        }
    }.getOrDefault(emptyList())

    private fun fetch(url: String): Page? = runCatching {
        val raw = web.execute(
            "fetch_url",
            JSONObject().put("url", url).put("max_chars", 6000),
        )
        val json = JSONObject(raw)
        val text = json.optString("content").ifBlank { json.optString("text") }
        if (text.isBlank()) return@runCatching null
        Page(json.optString("title").trim().take(80).ifBlank { url }, text)
    }.getOrNull()

    /** 它自己在追这件事时，推一下下次该问的时间，别天天念叨。 */
    private suspend fun pushThread(topic: String, title: String, now: Long) {
        val thread = dao.openThreads("self").firstOrNull {
            io.github.mangi.eta.agent.persona.PersonaHints.similarTitle(it.title, topic)
        } ?: return
        dao.upsertThread(
            thread.copy(
                stage = title.take(60),
                nextCheckAt = now + 3L * 24 * 60 * 60 * 1000,
                updatedAt = now,
            ),
        )
    }

    private fun idFor(topic: String, url: String, now: Long): String {
        var hash = now.hashCode()
        for (char in topic + url) hash = hash * 31 + char.code
        return "n-" + (hash.toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0')
    }
}
