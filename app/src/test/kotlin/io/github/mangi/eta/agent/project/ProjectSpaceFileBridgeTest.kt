package io.github.mangi.eta.agent.project

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectSpaceFileBridgeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun eta(): File = tempFolder.newFolder(".eta").apply {
        File(this, "model").mkdirs()
        File(this, "web").mkdirs()
    }

    @Test
    fun writeAcceptsMarkdownAndJsonInsideSpace() {
        val eta = eta()

        assertEquals(
            ProjectSpaceWriteResult.Ok,
            ProjectSpaceFileBridge.write(eta, "model/01-upgrade.md", "# 模型\n中文内容"),
        )
        assertEquals("# 模型\n中文内容", File(eta, "model/01-upgrade.md").readText())

        val progress = """{"schema":1,"items":[]}"""
        assertEquals(ProjectSpaceWriteResult.Ok, ProjectSpaceFileBridge.write(eta, "progress.json", progress))
        assertEquals(progress, File(eta, "progress.json").readText())
        // 不留临时文件。
        assertFalse(File(eta, "model").listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun writeCreatesMissingSubdirectories() {
        val eta = eta()

        assertEquals(ProjectSpaceWriteResult.Ok, ProjectSpaceFileBridge.write(eta, "notes/ideas.md", "记一下"))
        assertEquals("记一下", File(eta, "notes/ideas.md").readText())
    }

    @Test
    fun writeRejectsPathsEscapingSpace() {
        val eta = eta()
        val outside = File(tempFolder.root, "outside.md")

        for (path in listOf(
            "../outside.md",
            "model/../../outside.md",
            outside.absolutePath,
            "model\\..\\..\\outside.md",
            "",
            "bad\u0000name.md",
        )) {
            val result = ProjectSpaceFileBridge.write(eta, path, "x")
            assertTrue("expected rejection for $path but got $result", result is ProjectSpaceWriteResult.Rejected)
        }
        assertFalse(outside.exists())
    }

    @Test
    fun writeRejectsSymlinkEscape() {
        val eta = eta()
        val outsideDir = tempFolder.newFolder("outside-dir")
        Files.createSymbolicLink(File(eta, "escape").toPath(), outsideDir.toPath())

        val result = ProjectSpaceFileBridge.write(eta, "escape/note.md", "x")

        assertEquals(ProjectSpaceWriteResult.Rejected("PATH_OUTSIDE_SPACE"), result)
        assertFalse(File(outsideDir, "note.md").exists())
    }

    @Test
    fun writeOnlyAllowsMarkdownAndJson() {
        val eta = eta()

        for (path in listOf("web/index.html", "web/app.js", "web/style.css", "run.sh", ".eta")) {
            assertEquals(
                ProjectSpaceWriteResult.Rejected("UNSUPPORTED_FILE_TYPE"),
                ProjectSpaceFileBridge.write(eta, path, "x"),
            )
        }
        File(eta, "adir.json").mkdirs()
        assertEquals(
            ProjectSpaceWriteResult.Rejected("TARGET_IS_DIRECTORY"),
            ProjectSpaceFileBridge.write(eta, "adir.json", "x"),
        )
    }

    @Test
    fun writeRejectsContentBeyondLimit() {
        val eta = eta()
        val tooLong = "a".repeat(ProjectSpaceFileBridge.MAX_WRITE_BYTES + 1)

        assertEquals(
            ProjectSpaceWriteResult.Rejected("FILE_TOO_LARGE"),
            ProjectSpaceFileBridge.write(eta, "progress.json", tooLong),
        )
        // 恰好上限可以通过。
        val atLimit = "a".repeat(ProjectSpaceFileBridge.MAX_WRITE_BYTES)
        assertEquals(ProjectSpaceWriteResult.Ok, ProjectSpaceFileBridge.write(eta, "progress.json", atLimit))
        assertEquals(atLimit.length, File(eta, "progress.json").length().toInt())
    }

    @Test
    fun writeFailsWhenEtaDirectoryMissing() {
        val missing = File(tempFolder.root, "missing-.eta")

        assertEquals(
            ProjectSpaceWriteResult.Rejected("SPACE_UNAVAILABLE"),
            ProjectSpaceFileBridge.write(missing, "progress.json", "{}"),
        )
        assertFalse(missing.exists())
    }
}
