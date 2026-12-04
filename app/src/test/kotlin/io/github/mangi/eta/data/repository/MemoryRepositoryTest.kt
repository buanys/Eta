package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.MemoryDraft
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
    ) = MemoryDraft(
        kind = kind,
        subject = subject,
        content = content,
        confidence = confidence,
        source = source,
    )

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
    fun `conflicting entry is superseded not deleted`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val first = repository.add(draft(content = "老大住在合川")) as MemoryWriteResult.Added
        repository.add(draft(content = "老大搬到了渝北"))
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
    fun `hit flush is separate from reads`() = runBlocking {
        val dao = FakeMemoryDao()
        val repository = repo(dao)
        val added = repository.add(draft()) as MemoryWriteResult.Added
        assertTrue(dao.touched.isEmpty())
        repository.flushHits(listOf(added.entry.id))
        assertTrue(dao.touched.contains(added.entry.id))
    }
}
