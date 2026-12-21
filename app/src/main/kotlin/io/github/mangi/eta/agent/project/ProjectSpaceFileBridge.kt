package io.github.mangi.eta.agent.project

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

internal sealed interface ProjectSpaceWriteResult {
    data object Ok : ProjectSpaceWriteResult
    data class Rejected(val code: String) : ProjectSpaceWriteResult
}

/**
 * 项目空间网页面写回 `.eta/` 的窄口子（JS 桥 `EtaSpace.writeFile` 的实现）。
 *
 * 只接受 `.eta/` 内的相对路径、只允许 `.md` / `.json`、UTF-8 ≤ 512KB；
 * 规范化后必须仍在 `.eta/` 内（防 `..` 与符号链接逃逸）；写入走临时文件替换。
 */
internal object ProjectSpaceFileBridge {
    const val MAX_WRITE_BYTES = 512 * 1024
    val WRITABLE_EXTENSIONS = setOf("md", "json")

    fun write(etaDir: File, relativePath: String, content: String): ProjectSpaceWriteResult {
        val path = relativePath.trim()
        if (path.isEmpty() || path.length > 512 || path.indexOf('\u0000') >= 0) {
            return ProjectSpaceWriteResult.Rejected("INVALID_PATH")
        }
        if (path.startsWith("/") || path.contains('\\')) {
            return ProjectSpaceWriteResult.Rejected("INVALID_PATH")
        }
        if (path.split('/').any { it == ".." }) {
            return ProjectSpaceWriteResult.Rejected("PATH_OUTSIDE_SPACE")
        }
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in WRITABLE_EXTENSIONS) {
            return ProjectSpaceWriteResult.Rejected("UNSUPPORTED_FILE_TYPE")
        }
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_WRITE_BYTES) {
            return ProjectSpaceWriteResult.Rejected("FILE_TOO_LARGE")
        }
        val root = runCatching { etaDir.canonicalFile }.getOrNull()
            ?: return ProjectSpaceWriteResult.Rejected("SPACE_UNAVAILABLE")
        if (!root.isDirectory) return ProjectSpaceWriteResult.Rejected("SPACE_UNAVAILABLE")
        val target = runCatching { File(root, path).canonicalFile }.getOrNull()
            ?: return ProjectSpaceWriteResult.Rejected("INVALID_PATH")
        if (target == root || !target.toPath().startsWith(root.toPath())) {
            return ProjectSpaceWriteResult.Rejected("PATH_OUTSIDE_SPACE")
        }
        if (target.isDirectory) return ProjectSpaceWriteResult.Rejected("TARGET_IS_DIRECTORY")
        return try {
            val parent = target.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                return ProjectSpaceWriteResult.Rejected("WRITE_FAILED")
            }
            val temp = File.createTempFile(".eta-space-", ".tmp", parent)
            try {
                temp.writeBytes(bytes)
                try {
                    Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
            ProjectSpaceWriteResult.Ok
        } catch (_: IOException) {
            ProjectSpaceWriteResult.Rejected("WRITE_FAILED")
        } catch (_: SecurityException) {
            ProjectSpaceWriteResult.Rejected("WRITE_FAILED")
        }
    }
}
