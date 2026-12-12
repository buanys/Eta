package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.MemoryDraft
import io.github.mangi.eta.data.model.MemoryForgetResult
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.MemoryUpdateResult
import io.github.mangi.eta.data.model.MemoryWriteResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRepositoryTest {

    private fun repo(dao: FakeMemoryDao = FakeMemoryDao(), scope: String = "main") =
        MemoryRepository(dao, scope)

    private fun draft(
        kind: MemoryKind = MemoryKind.FACT,
        source: MemorySource = MemorySource.USER,
        subject: String = "user",
        content: String = "老大的车是白色的",
        confidence: Double = 0.9,
        supersedes: List<String> = emptyList(),
        pinned: Boolean = false,
    ) = MemoryDraft(
        kind = kind,
        subject = subject,
        content = content,
        confidence = confidence,
        source = source,
        supersedes = supersedes,
        pinned = pinned,
    )

    @Test
    fun `entries sharing a subject are linked with a semantic edge`() = runBlocking {
        val dao = FakeMemoryDao()
        val repo = repo(dao)
        repo.add(draft(content = "老大喜欢美式", subject = "topic:咖啡"))
        repo.add(draft(content = "老大不喜欢拿铁", subject = "topic:咖啡"))
        val edge = dao.edges.values.single()
        assertEquals("semantic", edge.kind)
        assertEquals(0.7, edge.w, 1e-9)
        assertTrue(edge.a < edge.b)
    }

    @Test
    fun `model cannot write a fact directly`() = runBlocking {
        val dao = FakeMemoryDao()
        val result = repo(dao).add(draft(source = MemorySource.MODEL))
        assertTrue(result is MemoryWriteResult.Rejected)
        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun `confidence above the kind cap is rejected`() = runBlocking {
        val dao = FakeMemoryDao()
        val result = repo(dao).add(
            draft(kind = MemoryKind.INFERENCE, source = MemorySource.MODEL, confidence = 0.9),
        )
        assertTrue(result is MemoryWriteResult.Rejected)
    }

    @Test
    fun `taboo blocks matching writes`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        repository.add(
            draft(kind = MemoryKind.TABOO, source = MemorySource.USER, subject = "topic:工作", content = "工作"),
        )
        val blocked = repository.add(draft(content = "老大在工作的压力很大"))
        assertTrue(blocked is MemoryWriteResult.Rejected)
    }

    @Test
    fun `duplicate content merges instead of adding`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        repository.add(draft(content = "老大喜欢喝美式咖啡"))
        val second = repository.add(draft(content = "老大喜欢喝美式咖啡"))
        assertTrue(second is MemoryWriteResult.Updated)
        assertEquals(1, dao.entries.size)
    }

    @Test
    fun `two facts on the same subject coexist`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        repository.add(draft(content = "老大住在合川"))
        repository.add(draft(content = "老大用小米手机"))
        assertEquals(2, dao.entries.size)
        assertTrue(dao.entries.values.all { it.status == "active" })
    }

    @Test
    fun `explicit supersedes retires the old entry`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val first = repository.add(draft(content = "老大住在合川")) as MemoryWriteResult.Added
        repository.add(draft(content = "老大搬到了渝北", supersedes = listOf(first.entry.id)))
        val old = dao.entries[first.entry.id]
        assertNotNull(old)
        assertEquals("superseded", old!!.status)
        assertNotNull(old.validTo)
        assertNotNull(old.supersededBy)
        val replacement = dao.entries[old.supersededBy]
        assertNotNull(replacement)
        assertTrue(replacement!!.content.contains("渝北"))
        assertEquals(2, dao.entries.size)
    }

    @Test
    fun `only the user can retire a rule`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val rule = repository.add(
            draft(kind = MemoryKind.CONSTRAINT, content = "工作日九点到六点不打扰"),
        ) as MemoryWriteResult.Added
        val byModel = repository.add(
            draft(
                kind = MemoryKind.INFERENCE,
                source = MemorySource.MODEL,
                confidence = 0.4,
                content = "老大最近好像不想说话",
                supersedes = listOf(rule.entry.id),
            ),
        )
        assertTrue(byModel is MemoryWriteResult.Rejected)
        assertEquals("active", dao.entries[rule.entry.id]!!.status)
    }

    @Test
    fun `update with stale revision reports who changed it`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(draft()) as MemoryWriteResult.Added
        repository.update(added.entry.id, added.entry.revision, content = "改一次")
        val conflict = repository.update(added.entry.id, added.entry.revision, content = "再改一次")
        assertTrue(conflict is MemoryUpdateResult.Conflict)
        conflict as MemoryUpdateResult.Conflict
        assertEquals("model", conflict.lastActor)
    }

    @Test
    fun `confirm promotes inference to fact and switches source to user`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(
            draft(kind = MemoryKind.INFERENCE, source = MemorySource.MODEL, confidence = 0.4),
        ) as MemoryWriteResult.Added
        val promoted = repository.confirm(added.entry.id) as MemoryUpdateResult.Ok
        assertEquals(MemoryKind.FACT, promoted.entry.kind)
        assertEquals(MemorySource.USER, promoted.entry.source)
        assertTrue(promoted.entry.confidence >= 0.9)
    }

    @Test
    fun `forget clears content but keeps the audit trail`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(draft()) as MemoryWriteResult.Added
        repository.forget(added.entry.id, "用户要求删除")
        val row = dao.entries[added.entry.id]!!
        assertEquals("deleted", row.status)
        assertEquals("", row.content)
        assertTrue(dao.audits.any { it.entryId == added.entry.id && it.action == "deleted" })
    }

    @Test
    fun `usage recording is separate from reads`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(draft()) as MemoryWriteResult.Added
        assertTrue(dao.touched.isEmpty())
        repository.recordUsage(listOf(added.entry.id))
        assertTrue(dao.touched.contains(added.entry.id))
    }

    @Test
    fun `subject outside the controlled vocabulary is rejected`() = runBlocking {
        val dao = FakeMemoryDao()
        val result = repo(dao).add(draft(subject = "微信"))
        assertTrue(result is MemoryWriteResult.Rejected)
        assertTrue(dao.entries.isEmpty())

        val empty = repo(dao).add(draft(subject = "app:"))
        assertTrue(empty is MemoryWriteResult.Rejected)

        val ok = repo(dao).add(draft(subject = "app:微信"))
        assertTrue(ok is MemoryWriteResult.Added)
    }

    @Test
    fun `pinned entry cannot be updated by the model`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(draft(pinned = true)) as MemoryWriteResult.Added
        val byModel = repository.update(added.entry.id, added.entry.revision, content = "改一下")
        assertTrue(byModel is MemoryUpdateResult.Locked)
        val byUser = repository.update(
            added.entry.id,
            added.entry.revision,
            content = "用户自己改",
            actor = MemorySource.USER,
        )
        assertTrue(byUser is MemoryUpdateResult.Ok)
    }

    @Test
    fun `inference expires by default`() = runBlocking {
        val dao = FakeMemoryDao()
        val added = repo(dao).add(
            draft(kind = MemoryKind.INFERENCE, source = MemorySource.MODEL, confidence = 0.4),
        ) as MemoryWriteResult.Added
        assertNotNull(added.entry.expiresAt)
        val fact = repo(dao).add(draft(content = "老大用小米手机")) as MemoryWriteResult.Added
        assertEquals(null, fact.entry.expiresAt)
    }

    @Test
    fun `pinned inference cannot be confirmed or forgotten by the model`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(
            draft(kind = MemoryKind.INFERENCE, source = MemorySource.MODEL, confidence = 0.4, pinned = true),
        ) as MemoryWriteResult.Added
        assertTrue(repository.confirm(added.entry.id) is MemoryUpdateResult.Locked)
        assertTrue(repository.forget(added.entry.id, "模型想删") is MemoryForgetResult.Locked)
        assertEquals("active", dao.entries[added.entry.id]!!.status)

        assertTrue(repository.confirm(added.entry.id, MemorySource.USER) is MemoryUpdateResult.Ok)
        assertTrue(repository.forget(added.entry.id, "用户删", MemorySource.USER) is MemoryForgetResult.Ok)
    }

    @Test
    fun `taboo blocks writes by topic keyword`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        repository.add(draft(kind = MemoryKind.TABOO, subject = "topic:工作", content = "不要主动提工作"))
        val blocked = repository.add(
            draft(kind = MemoryKind.FACT, subject = "app:企业微信", content = "工作群里有个项目"),
        )
        assertTrue(blocked is MemoryWriteResult.Rejected)
    }

    @Test
    fun `rules can only be changed by the user`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val rule = repository.add(
            draft(kind = MemoryKind.CONSTRAINT, content = "晚上十一点后不要提醒"),
        ) as MemoryWriteResult.Added
        assertTrue(
            repository.update(rule.entry.id, rule.entry.revision, content = "改成十二点")
                is MemoryUpdateResult.Locked,
        )
        assertTrue(repository.forget(rule.entry.id, "模型想删") is MemoryForgetResult.Locked)
        assertEquals("active", dao.entries[rule.entry.id]!!.status)
        assertEquals(
            "晚上十一点后不要提醒",
            dao.entries[rule.entry.id]!!.content,
        )
        assertTrue(
            repository.update(
                rule.entry.id,
                rule.entry.revision,
                content = "改成十二点",
                actor = MemorySource.USER,
            ) is MemoryUpdateResult.Ok,
        )
    }

    @Test
    fun `superseded entries stay searchable with their status`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val first = repository.add(draft(content = "老大住在合川")) as MemoryWriteResult.Added
        repository.add(draft(content = "老大搬到了渝北", supersedes = listOf(first.entry.id)))
        dao.searchResult = listOf(dao.entries.getValue(first.entry.id))
        val found = repository.search("合川")
        assertEquals(1, found.size)
        assertEquals("superseded", found.first().status)
    }

    @Test
    fun `reworded duplicate still merges`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        repository.add(draft(content = "老大喜欢喝美式咖啡"))
        val second = repository.add(draft(content = "老大喜欢喝美式咖啡的"))
        assertTrue(second is MemoryWriteResult.Updated)
        assertEquals(1, dao.entries.size)
    }
}
