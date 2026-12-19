package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.project.ProjectInstructionLoader
import io.github.mangi.eta.agent.terminal.files.FileToolException
import io.github.mangi.eta.agent.terminal.files.LocalFileToolBackend
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceFileStoreRootTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun storeAt(root: File): WorkspaceFileStore = WorkspaceFileStore(
        rootDirectory = root,
        backendFor = { LocalFileToolBackend(it) },
    )

    @Test
    fun listBrowsesGivenProjectRootNotPrivateWorkspace() = runBlocking {
        val root = tempFolder.newFolder("project")
        File(root, "notes.md").writeText("hello")
        File(root, "src").mkdirs()

        val store = storeAt(root)

        val top = store.list("")
        assertEquals(listOf("src", "notes.md"), top.map { it.name })
        assertTrue(top.first().directory)
        assertFalse(top.last().directory)
        assertEquals("notes.md", store.list("").last().path)
        assertEquals("hello", File(root, "notes.md").readText())
    }

    @Test
    fun listRejectsPathOutsideRoot() = runBlocking {
        val root = tempFolder.newFolder("project")
        val store = storeAt(root)

        try {
            store.list("../outside")
            fail("expected traversal to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("WORKSPACE_PATH_OUTSIDE_ROOT"))
        }
    }

    @Test
    fun readGuidePrefersAgentsOverClaudeAndFallsBackToEmptySnapshot() = runBlocking {
        val root = tempFolder.newFolder("project")
        val store = storeAt(root)

        val empty = store.readGuide()
        assertFalse(empty.exists)
        assertEquals("AGENTS.md", empty.fileName)
        assertNull(empty.revision)
        assertEquals("", empty.content)

        File(root, "CLAUDE.md").writeText("from claude")
        val claude = store.readGuide()
        assertTrue(claude.exists)
        assertEquals("CLAUDE.md", claude.fileName)
        assertEquals("from claude", claude.content)
        assertFalse(claude.truncated)

        File(root, "AGENTS.md").writeText("from agents")
        val agents = store.readGuide()
        assertEquals("AGENTS.md", agents.fileName)
        assertEquals("from agents", agents.content)
    }

    @Test
    fun saveGuideCreatesFileAndRejectsStaleRevision() = runBlocking {
        val root = tempFolder.newFolder("project")
        val store = storeAt(root)

        assertTrue(store.saveGuide("AGENTS.md", "第一版", expectedRevision = null))
        assertEquals("第一版", File(root, "AGENTS.md").readText())

        val snapshot = store.readGuide()
        assertTrue(snapshot.exists)
        assertEquals("第一版", snapshot.content)
        assertTrue(snapshot.revision != null)

        // 外部改动后，用旧 revision 保存必须失败，不能覆盖外部内容。
        File(root, "AGENTS.md").writeText("external edit")
        try {
            store.saveGuide("AGENTS.md", "第二版", expectedRevision = snapshot.revision)
            fail("expected revision mismatch")
        } catch (expected: FileToolException) {
            assertEquals("FILE_CHANGED", expected.code)
        }
        assertEquals("external edit", File(root, "AGENTS.md").readText())
    }

    @Test
    fun saveGuideSkipsEmptyNewFileAndRejectsTooLongContent() = runBlocking {
        val root = tempFolder.newFolder("project")
        val store = storeAt(root)

        assertFalse(store.saveGuide("AGENTS.md", "", expectedRevision = null))
        assertFalse(File(root, "AGENTS.md").exists())

        val tooLong = "字".repeat(ProjectInstructionLoader.MAX_GUIDE_CHARS + 1)
        try {
            store.saveGuide("AGENTS.md", tooLong, expectedRevision = null)
            fail("expected length rejection")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("GUIDE_TOO_LONG"))
        }
        assertFalse(File(root, "AGENTS.md").exists())
    }

    @Test
    fun readGuideTruncatesContentBeyondInjectionLimit() = runBlocking {
        val root = tempFolder.newFolder("project")
        val content = "a".repeat(ProjectInstructionLoader.MAX_GUIDE_CHARS + 500)
        File(root, "AGENTS.md").writeText(content)
        val store = storeAt(root)

        val snapshot = store.readGuide()

        assertTrue(snapshot.exists)
        assertTrue(snapshot.truncated)
        assertEquals(ProjectInstructionLoader.MAX_GUIDE_CHARS, snapshot.content.length)
        assertEquals(content.take(ProjectInstructionLoader.MAX_GUIDE_CHARS), snapshot.content)
    }
}
