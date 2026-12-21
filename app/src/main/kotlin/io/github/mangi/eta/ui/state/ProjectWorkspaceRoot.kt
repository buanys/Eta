package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.project.ProjectWorkingDirResolver
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.data.repository.ProjectRepository

/** 项目工作目录解析结果（供项目文件页与项目空间共用）。 */
internal sealed interface ProjectWorkspaceRootState {
    data object Missing : ProjectWorkspaceRootState
    data object Unbound : ProjectWorkspaceRootState
    data object Unreadable : ProjectWorkspaceRootState
    data class Ready(val projectName: String, val rootPath: String) : ProjectWorkspaceRootState
}

/** 在 IO 上解析项目绑定目录的宿主可访问路径；App 进程读不到时退回 androidCwd 交给 Root 后端。 */
internal suspend fun resolveProjectWorkspaceRoot(context: Context, projectId: String): ProjectWorkspaceRootState {
    val project = runCatching { ProjectRepository.get(context, projectId) }.getOrNull()
        ?: return ProjectWorkspaceRootState.Missing
    if (!project.hasWorkingDirectory) return ProjectWorkspaceRootState.Unbound
    val resolved = runCatching {
        ProjectWorkingDirResolver.resolve(project, TerminalExecutionContext.capture(context))
    }.getOrNull()
    val rootPath = resolved?.readableHostDir?.absolutePath?.takeIf { it.isNotBlank() }
        ?: resolved?.androidCwd?.takeIf { it.isNotBlank() }
        ?: return ProjectWorkspaceRootState.Unreadable
    return ProjectWorkspaceRootState.Ready(project.name, rootPath)
}
