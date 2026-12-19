package io.github.mangi.eta.ui.screens.terminal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.project.ProjectWorkingDirResolver
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.data.repository.ProjectRepository
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.state.GuideFileSnapshot
import io.github.mangi.eta.ui.state.WorkspaceEntry
import io.github.mangi.eta.ui.state.WorkspaceFileStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 文件页。projectId 为空时是 App 私有工作区；非空时浏览该项目绑定的工作目录，
 * 并在页内编辑项目根目录的项目提示词（AGENTS.md / CLAUDE.md）。
 */
@Composable
internal fun WorkspaceScreen(projectId: String? = null, onBack: () -> Unit) {
    if (projectId != null) {
        ProjectWorkspaceScreen(projectId = projectId, onBack = onBack)
    } else {
        PrivateWorkspaceScreen(onBack = onBack)
    }
}

@Composable
private fun PrivateWorkspaceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = remember(context.applicationContext) { WorkspaceFileStore(context) }
    val scope = rememberCoroutineScope()
    var path by rememberSaveable { mutableStateOf("") }
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<WorkspaceEntry>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<WorkspaceMessage?>(null) }
    var publicAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        publicAccess = Environment.isExternalStorageManager()
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            try {
                var succeeded = 0
                uris.forEach { if (store.importFile(it)) succeeded++ }
                message = if (succeeded == uris.size) {
                    WorkspaceMessage(resources.getString(R.string.capability_workspace_imported), isError = false)
                } else {
                    WorkspaceMessage(
                        resources.getQuantityString(R.plurals.capability_workspace_partial_import, succeeded, succeeded),
                        isError = true,
                    )
                }
                if (succeeded > 0) path = "imports"
                revision++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
            } finally {
                busy = false
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val source = pendingExport
        pendingExport = null
        if (uri != null && source != null) scope.launch {
            busy = true
            try {
                store.exportFile(source, uri)
                message = WorkspaceMessage(resources.getString(R.string.capability_workspace_exported), isError = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(path) { entries = null }
    LaunchedEffect(path, revision) {
        try {
            entries = store.list(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entries = emptyList()
            message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
        }
    }
    val onOpenPublicAccess: () -> Unit = {
        try {
            accessLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        } catch (_: android.content.ActivityNotFoundException) {
            message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.capability_workspace),
        onBack = onBack,
    ) {
        item(key = "workspace-info") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp, bottom = 12.dp),
            ) {
                BasicComponent(
                    title = stringResource(R.string.capability_workspace_private),
                    summary = stringResource(R.string.capability_workspace_private_summary),
                )
            }
        }
        item(key = "actions") {
            val publicSummary = if (publicAccess) {
                stringResource(R.string.capability_workspace_public_granted)
            } else {
                stringResource(R.string.capability_workspace_public_summary)
            }
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.capability_workspace_import),
                    enabled = !busy,
                    endActions = {
                        if (busy) {
                            InfiniteProgressIndicator(size = 20.dp)
                        }
                    },
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                )
                ArrowPreference(
                    title = stringResource(R.string.capability_workspace_public),
                    summary = publicSummary,
                    onClick = onOpenPublicAccess,
                )
            }
        }
        message?.let { current ->
            item(key = "message") {
                WorkspaceMessageCard(current, onDismiss = { message = null })
            }
        }
        item(key = "path") {
            val sectionText = if (path.isBlank()) stringResource(R.string.capability_workspace_files) else path
            SmallTitle(sectionText)
        }
        val currentEntries = entries
        val hasParent = path.isNotBlank()
        if (hasParent) {
            item(key = "parent") {
                ParentDirectoryRow(emptyParent = currentEntries.isNullOrEmpty(), onUp = { path = path.substringBeforeLast('/', "") })
            }
        }
        when {
            currentEntries == null -> item(key = "loading") { LoadingBox() }
            currentEntries.isEmpty() -> item(key = "empty") {
                ListEmptyState(
                    title = stringResource(R.string.capability_workspace_empty),
                    summary = stringResource(R.string.capability_workspace_empty_summary),
                    icon = MiuixIcons.Symbol.Folder,
                )
            }
            else -> itemsIndexed(currentEntries, key = { _, entry -> entry.path }) { index, entry ->
                val summary = if (entry.directory) stringResource(R.string.capability_workspace_directory)
                else stringResource(
                    R.string.capability_workspace_file_export,
                    Formatter.formatShortFileSize(context, entry.size),
                )
                FileEntryRow(
                    entry = entry,
                    summary = summary,
                    isFirst = index == 0 && !hasParent,
                    isLast = index == currentEntries.lastIndex,
                    enabled = !busy,
                    onClick = {
                        if (entry.directory) {
                            path = entry.path
                        } else {
                            pendingExport = entry.path
                            exportLauncher.launch(entry.name)
                        }
                    },
                )
            }
        }
    }
}

private sealed interface ProjectWorkspaceState {
    data object Loading : ProjectWorkspaceState
    data object Missing : ProjectWorkspaceState
    data object Unbound : ProjectWorkspaceState
    data object Unreadable : ProjectWorkspaceState
    data class Ready(val projectName: String, val rootPath: String) : ProjectWorkspaceState
}

private suspend fun resolveProjectWorkspace(context: Context, projectId: String): ProjectWorkspaceState {
    val project = runCatching { ProjectRepository.get(context, projectId) }.getOrNull()
        ?: return ProjectWorkspaceState.Missing
    if (!project.hasWorkingDirectory) return ProjectWorkspaceState.Unbound
    val resolved = runCatching {
        ProjectWorkingDirResolver.resolve(project, TerminalExecutionContext.capture(context))
    }.getOrNull()
    val rootPath = resolved?.readableHostDir?.absolutePath?.takeIf { it.isNotBlank() }
        ?: resolved?.androidCwd?.takeIf { it.isNotBlank() }
        ?: return ProjectWorkspaceState.Unreadable
    return ProjectWorkspaceState.Ready(project.name, rootPath)
}

@Composable
private fun ProjectWorkspaceScreen(projectId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var pageState by remember(projectId) { mutableStateOf<ProjectWorkspaceState>(ProjectWorkspaceState.Loading) }
    LaunchedEffect(projectId) {
        pageState = withContext(Dispatchers.IO) { resolveProjectWorkspace(appContext, projectId) }
    }
    val store = remember(pageState) {
        (pageState as? ProjectWorkspaceState.Ready)?.let {
            WorkspaceFileStore(rootDirectory = File(it.rootPath), appContext = appContext)
        }
    }
    var path by rememberSaveable { mutableStateOf("") }
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<WorkspaceEntry>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<WorkspaceMessage?>(null) }
    var guide by remember(projectId) { mutableStateOf<GuideFileSnapshot?>(null) }
    var guideFailed by remember(projectId) { mutableStateOf(false) }
    var guideRevision by remember(projectId) { mutableIntStateOf(0) }
    var editorOpen by remember(projectId) { mutableStateOf(false) }
    val guideSavedText = stringResource(R.string.project_guide_saved)
    val guideLoadFailedText = stringResource(R.string.project_guide_load_failed)
    val guideLoadingText = stringResource(R.string.project_guide_loading)

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val source = pendingExport
        pendingExport = null
        val activeStore = store
        if (uri != null && source != null && activeStore != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { activeStore.exportFile(source, uri) }
                message = WorkspaceMessage(resources.getString(R.string.capability_workspace_exported), isError = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
            }
        }
    }

    LaunchedEffect(store, guideRevision) {
        val activeStore = store ?: return@LaunchedEffect
        val result = runCatching { withContext(Dispatchers.IO) { activeStore.readGuide() } }
        guide = result.getOrNull()
        guideFailed = result.isFailure
    }
    LaunchedEffect(store, path, revision) {
        val activeStore = store
        if (activeStore == null) {
            entries = null
            return@LaunchedEffect
        }
        entries = null
        try {
            entries = withContext(Dispatchers.IO) { activeStore.list(path) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entries = emptyList()
            message = WorkspaceMessage(resources.getString(R.string.capability_workspace_failed), isError = true)
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.project_files_title),
        onBack = onBack,
    ) {
        message?.let { current ->
            item(key = "message") {
                WorkspaceMessageCard(current, onDismiss = { message = null })
            }
        }
        when (val state = pageState) {
            ProjectWorkspaceState.Loading -> item(key = "state-loading") { LoadingBox() }
            ProjectWorkspaceState.Missing -> item(key = "state-missing") {
                ProjectStateCard(
                    title = stringResource(R.string.project_files_missing_title),
                    summary = stringResource(R.string.project_files_missing_summary),
                )
            }
            ProjectWorkspaceState.Unbound -> item(key = "state-unbound") {
                ProjectStateCard(
                    title = stringResource(R.string.project_files_unbound_title),
                    summary = stringResource(R.string.project_files_unbound_summary),
                )
            }
            ProjectWorkspaceState.Unreadable -> item(key = "state-unreadable") {
                ProjectStateCard(
                    title = stringResource(R.string.project_files_unreadable_title),
                    summary = stringResource(R.string.project_files_unreadable_summary),
                )
            }
            is ProjectWorkspaceState.Ready -> {
                item(key = "project-guide") {
                    val snapshot = guide
                    val summary = when {
                        guideFailed -> guideLoadFailedText
                        snapshot == null -> guideLoadingText
                        snapshot.exists -> stringResource(R.string.project_guide_summary_existing, snapshot.fileName)
                        else -> stringResource(R.string.project_guide_summary_missing)
                    }
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(top = 8.dp, bottom = 12.dp),
                    ) {
                        ArrowPreference(
                            title = stringResource(R.string.project_guide_title),
                            summary = summary,
                            enabled = snapshot != null || guideFailed,
                            onClick = {
                                if (snapshot != null) editorOpen = true else guideRevision++
                            },
                        )
                    }
                }
                item(key = "path") {
                    val sectionText = if (path.isBlank()) stringResource(R.string.project_files_title) else path
                    SmallTitle(sectionText)
                }
                val currentEntries = entries
                val hasParent = path.isNotBlank()
                if (hasParent) {
                    item(key = "parent") {
                        ParentDirectoryRow(
                            emptyParent = currentEntries.isNullOrEmpty(),
                            onUp = { path = path.substringBeforeLast('/', "") },
                        )
                    }
                }
                when {
                    currentEntries == null -> item(key = "loading") { LoadingBox() }
                    currentEntries.isEmpty() -> item(key = "empty") {
                        ListEmptyState(
                            title = stringResource(R.string.project_files_empty_title),
                            summary = stringResource(R.string.project_files_empty_summary),
                            icon = MiuixIcons.Symbol.Folder,
                        )
                    }
                    else -> itemsIndexed(currentEntries, key = { _, entry -> entry.path }) { index, entry ->
                        val summary = if (entry.directory) stringResource(R.string.capability_workspace_directory)
                        else stringResource(
                            R.string.capability_workspace_file_export,
                            Formatter.formatShortFileSize(context, entry.size),
                        )
                        val snapshot = guide
                        val opensGuide = !entry.directory &&
                            path.isBlank() &&
                            snapshot?.exists == true &&
                            entry.name == snapshot.fileName
                        FileEntryRow(
                            entry = entry,
                            summary = summary,
                            isFirst = index == 0 && !hasParent,
                            isLast = index == currentEntries.lastIndex,
                            enabled = true,
                            onClick = {
                                when {
                                    entry.directory -> path = entry.path
                                    opensGuide -> editorOpen = true
                                    else -> {
                                        pendingExport = entry.path
                                        exportLauncher.launch(entry.name)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val activeGuide = guide
    val activeStore = store
    if (editorOpen && activeGuide != null && activeStore != null) {
        ProjectGuideEditorSheet(
            show = editorOpen,
            snapshot = activeGuide,
            onDismiss = { editorOpen = false },
            onSave = { content ->
                withContext(Dispatchers.IO) {
                    activeStore.saveGuide(
                        fileName = activeGuide.fileName,
                        content = content,
                        expectedRevision = activeGuide.revision.takeIf { activeGuide.exists },
                    )
                }
                Unit
            },
            onSaved = {
                editorOpen = false
                message = WorkspaceMessage(guideSavedText, isError = false)
                guideRevision++
                revision++
            },
        )
    }
}

@Composable
private fun ProjectStateCard(title: String, summary: String) {
    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 12.dp),
    ) {
        BasicComponent(title = title, summary = summary)
    }
}

@Composable
private fun WorkspaceMessageCard(message: WorkspaceMessage, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        BasicComponent(
            title = message.text,
            titleColor = BasicComponentDefaults.titleColor(
                color = if (message.isError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onBackground,
            ),
            endActions = {
                IconButton(onClick = onDismiss) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.size(18.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                    )
                }
            },
        )
    }
}

@Composable
private fun ParentDirectoryRow(emptyParent: Boolean, onUp: () -> Unit) {
    PreferenceGroupItem(
        isFirst = true,
        isLast = emptyParent,
    ) {
        ArrowPreference(
            title = stringResource(R.string.capability_workspace_parent),
            startAction = {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Folder),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(24.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
            },
            onClick = onUp,
        )
    }
}

@Composable
private fun LoadingBox() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        InfiniteProgressIndicator(size = 24.dp)
    }
}

@Composable
private fun FileEntryRow(
    entry: WorkspaceEntry,
    summary: String,
    isFirst: Boolean,
    isLast: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val icon = if (entry.directory) MiuixIcons.Symbol.Folder else MiuixIcons.Symbol.File
    PreferenceGroupItem(
        isFirst = isFirst,
        isLast = isLast,
    ) {
        ArrowPreference(
            title = entry.name,
            summary = summary,
            startAction = {
                Icon(
                    painter = rememberSymbolPainter(icon),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(24.dp),
                    tint = if (entry.directory) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
            enabled = enabled,
            onClick = onClick,
        )
    }
}

private data class WorkspaceMessage(val text: String, val isError: Boolean)
