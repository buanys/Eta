package io.github.mangi.eta.ui.state

import android.content.Context
import android.net.Uri
import io.github.mangi.eta.agent.device.AgentFileReferenceGateway
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.project.ProjectInstructionLoader
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.files.FileToolBackend
import io.github.mangi.eta.agent.terminal.files.FileToolKind
import io.github.mangi.eta.agent.terminal.files.LocalFileToolBackend
import io.github.mangi.eta.agent.terminal.files.ShellFileToolBackend
import io.github.mangi.eta.agent.terminal.runOneShotShell
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class WorkspaceEntry(val path: String, val name: String, val directory: Boolean, val size: Long)

/** 项目根目录提示词文件的一次读取快照。 */
internal data class GuideFileSnapshot(
    val fileName: String,
    val exists: Boolean,
    val content: String,
    val truncated: Boolean,
    val revision: String?,
)

/**
 * 文件列表与导出。rootDirectory 是当前浏览的根目录：App 私有工作区或项目工作目录。
 */
internal class WorkspaceFileStore(
    private val rootDirectory: File,
    private val backendFor: (File) -> FileToolBackend = ::workspaceBackend,
    private val appContext: Context? = null,
) {
    /** App 私有工作区（`filesDir/terminal-user/workspace`）。 */
    constructor(
        context: Context,
        backendFor: (File) -> FileToolBackend = ::workspaceBackend,
    ) : this(
        rootDirectory = TerminalPrivateStorage.workspace(context.applicationContext.filesDir),
        backendFor = backendFor,
        appContext = context.applicationContext,
    )

    private val root: File get() = rootDirectory.canonicalFile

    suspend fun list(path: String): List<WorkspaceEntry> = withContext(Dispatchers.IO) {
        if (!rootDirectory.mkdirs() && !rootDirectory.isDirectory) throw IOException("WORKSPACE_DIRECTORY_UNAVAILABLE")
        val root = root
        val backend = backendFor(root)
        val directory = resolve(backend, path)
        val entries = mutableListOf<WorkspaceEntry>()
        var offset = 0
        var revision: String? = null
        do {
            ensureActive()
            val page = backend.list(directory, offset, 200, revision)
            revision = page.revision
            page.entries.forEach { entry ->
                val target = if (entry.kind == FileToolKind.SYMLINK) backend.stat(backend.resolve(entry.path)) else entry
                if (File(target.path).toPath().startsWith(root.toPath()) && target.kind in setOf(FileToolKind.FILE, FileToolKind.DIRECTORY)) {
                    entries += WorkspaceEntry(File(entry.path).relativeTo(root).path, entry.name,
                        target.kind == FileToolKind.DIRECTORY, target.sizeBytes)
                }
            }
            if (!page.hasMore) break
            check(page.nextOffset > offset) { "WORKSPACE_INVALID_PAGE" }
            offset = page.nextOffset
        } while (true)
        entries.sortedWith(compareByDescending<WorkspaceEntry> { it.directory }.thenBy { it.name.lowercase() })
    }

    suspend fun importFile(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val context = checkNotNull(appContext) { "WORKSPACE_CONTEXT_UNAVAILABLE" }
        AgentFileReferenceGateway.importDocumentUri(context, uri) is AgentFileReferenceGateway.Resolution.Success
    }

    suspend fun exportFile(path: String, destination: Uri) = withContext(Dispatchers.IO) {
        val root = root
        val backend = backendFor(root)
        val source = resolve(backend, path)
        val stat = backend.stat(source)
        check(stat.kind == FileToolKind.FILE) { "WORKSPACE_NOT_FILE" }
        val output = checkNotNull(appContext) { "WORKSPACE_CONTEXT_UNAVAILABLE" }
            .contentResolver.openOutputStream(destination, "wt")
            ?: throw IOException("EXPORT_UNAVAILABLE")
        output.use {
            val file = File(source)
            if (file.canRead()) {
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            } else {
                var offset = 0L
                while (offset < stat.sizeBytes) {
                    ensureActive()
                    val bytes = backend.readBytes(source, offset, 16 * 1024)
                    check(bytes.isNotEmpty()) { "WORKSPACE_FILE_CHANGED" }
                    output.write(bytes)
                    offset += bytes.size
                }
            }
        }
    }

    /**
     * 读取根目录的项目提示词文件：已有 AGENTS.md 读它，否则有 CLAUDE.md 读它，都没有返回空快照（目标 AGENTS.md）。
     * 只读注入上限内的内容（64KB / 16000 字），超过时 truncated 为 true。
     */
    suspend fun readGuide(): GuideFileSnapshot = withContext(Dispatchers.IO) {
        val backend = backendFor(root)
        var found: Triple<String, String, io.github.mangi.eta.agent.terminal.files.FileToolStat>? = null
        for (fileName in ProjectInstructionLoader.CANDIDATE_FILES) {
            ensureActive()
            val resolved = runCatching { backend.resolve(fileName) }.getOrNull() ?: continue
            val stat = runCatching { backend.stat(resolved) }.getOrNull() ?: continue
            if (stat.kind == FileToolKind.FILE) {
                found = Triple(fileName, resolved, stat)
                break
            }
        }
        if (found == null) {
            return@withContext GuideFileSnapshot(
                fileName = ProjectInstructionLoader.CANDIDATE_FILES.first(),
                exists = false,
                content = "",
                truncated = false,
                revision = null,
            )
        }
        val (fileName, resolvedPath, stat) = found
        val maxBytes = ProjectInstructionLoader.MAX_GUIDE_BYTES
        val byteLimit = minOf(stat.sizeBytes, (maxBytes + 1).toLong()).toInt()
        val collected = ByteArrayOutputStream()
        var offset = 0L
        while (offset < byteLimit) {
            ensureActive()
            val want = minOf(READ_CHUNK_BYTES.toLong(), byteLimit - offset).toInt()
            val bytes = backend.readBytes(resolvedPath, offset, want)
            if (bytes.isEmpty()) break
            collected.write(bytes)
            offset += bytes.size
        }
        val raw = collected.toByteArray()
        val bytesTruncated = stat.sizeBytes > maxBytes || raw.size > maxBytes
        val bounded = if (raw.size > maxBytes) raw.copyOf(maxBytes) else raw
        val decoded = bounded.toString(Charsets.UTF_8)
        val charsTruncated = decoded.length > ProjectInstructionLoader.MAX_GUIDE_CHARS
        val content = if (charsTruncated) {
            decoded.take(ProjectInstructionLoader.MAX_GUIDE_CHARS)
        } else {
            decoded
        }
        GuideFileSnapshot(
            fileName = fileName,
            exists = true,
            content = content,
            truncated = bytesTruncated || charsTruncated,
            revision = stat.revision,
        )
    }

    /**
     * 把项目提示词写回根目录。expectedRevision 非空时要求文件未被外部改动；
     * 新建文件且内容为空时不落盘，返回 false。
     */
    suspend fun saveGuide(
        fileName: String,
        content: String,
        expectedRevision: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        require(fileName in ProjectInstructionLoader.CANDIDATE_FILES) { "INVALID_GUIDE_FILE" }
        require(content.length <= ProjectInstructionLoader.MAX_GUIDE_CHARS) { "GUIDE_TOO_LONG" }
        if (content.isEmpty() && expectedRevision == null) return@withContext false
        val backend = backendFor(root)
        val path = backend.resolve(fileName)
        backend.write(
            path = path,
            bytes = content.toByteArray(Charsets.UTF_8),
            append = false,
            expectedRevision = expectedRevision,
        )
        true
    }

    private fun resolve(backend: FileToolBackend, path: String): String = backend.resolve(path).also {
        require(File(it).toPath().startsWith(root.toPath())) { "WORKSPACE_PATH_OUTSIDE_ROOT" }
    }

    private companion object {
        const val READ_CHUNK_BYTES = 16_384
    }
}

private fun workspaceBackend(root: File): FileToolBackend {
    if (!RootAccess.isGranted) return LocalFileToolBackend(root)
    val supervisor = ShellProcessSupervisor()
    return ShellFileToolBackend("android", "root", root.path, root.path) { command, input, limit ->
        runOneShotShell(supervisor, "root", command, timeoutSeconds = 20, stdin = input, maxOutputBytes = limit)
    }
}
