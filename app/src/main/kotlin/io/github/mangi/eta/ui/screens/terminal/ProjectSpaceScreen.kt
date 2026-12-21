package io.github.mangi.eta.ui.screens.terminal

import android.content.Context
import android.graphics.Color as AndroidColor
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.project.ProjectSpaceFileBridge
import io.github.mangi.eta.agent.project.ProjectSpaceSpec
import io.github.mangi.eta.agent.project.ProjectSpaceWriteResult
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.state.ProjectWorkspaceRootState
import io.github.mangi.eta.ui.state.resolveProjectWorkspaceRoot
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface ProjectSpacePageState {
    data object Loading : ProjectSpacePageState
    data object Missing : ProjectSpacePageState
    data object Unbound : ProjectSpacePageState
    data object Unreadable : ProjectSpacePageState
    data class Ready(val projectName: String, val rootPath: String, val htmlFile: File?) : ProjectSpacePageState
}

private suspend fun resolveProjectSpacePage(context: Context, projectId: String): ProjectSpacePageState =
    when (val root = resolveProjectWorkspaceRoot(context, projectId)) {
        ProjectWorkspaceRootState.Missing -> ProjectSpacePageState.Missing
        ProjectWorkspaceRootState.Unbound -> ProjectSpacePageState.Unbound
        ProjectWorkspaceRootState.Unreadable -> ProjectSpacePageState.Unreadable
        is ProjectWorkspaceRootState.Ready -> {
            val html = File(File(root.rootPath, ProjectSpaceSpec.DIR_NAME), ProjectSpaceSpec.WEB_ENTRY)
            val readable = runCatching { html.isFile && html.canRead() }.getOrDefault(false)
            ProjectSpacePageState.Ready(
                projectName = root.projectName,
                rootPath = root.rootPath,
                htmlFile = html.takeIf { readable },
            )
        }
    }

/**
 * 项目空间页：只对绑定了工作目录的项目开放。页面本体在 `<项目目录>/.eta/web/index.html`，
 * 由项目里的 agent 生成和改造；App 只做只读映射 + 刷新。
 */
@Composable
internal fun ProjectSpaceScreen(projectId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    var pageState by remember(projectId) { mutableStateOf<ProjectSpacePageState>(ProjectSpacePageState.Loading) }
    var reloadTick by remember(projectId) { mutableIntStateOf(0) }
    LaunchedEffect(projectId, reloadTick) {
        pageState = withContext(Dispatchers.IO) { resolveProjectSpacePage(appContext, projectId) }
    }
    PageScaffold(
        title = stringResource(R.string.project_space_title),
        onBack = onBack,
        compactTitle = true,
        actions = {
            IconButton(onClick = { reloadTick++ }) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh),
                    contentDescription = stringResource(R.string.project_space_refresh),
                )
            }
        },
    ) { paddingValues, _, _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            when (val state = pageState) {
                ProjectSpacePageState.Loading -> InfiniteProgressIndicator(
                    modifier = Modifier.align(Alignment.Center).size(24.dp),
                )
                ProjectSpacePageState.Missing -> SpaceNoticeCard(
                    title = stringResource(R.string.project_files_missing_title),
                    summary = stringResource(R.string.project_files_missing_summary),
                )
                ProjectSpacePageState.Unbound -> SpaceNoticeCard(
                    title = stringResource(R.string.project_files_unbound_title),
                    summary = stringResource(R.string.project_files_unbound_summary),
                )
                ProjectSpacePageState.Unreadable -> SpaceNoticeCard(
                    title = stringResource(R.string.project_files_unreadable_title),
                    summary = stringResource(R.string.project_files_unreadable_summary),
                )
                is ProjectSpacePageState.Ready -> {
                    val html = state.htmlFile
                    if (html == null) {
                        SpaceNoticeCard(
                            title = stringResource(R.string.project_space_missing_page_title),
                            summary = stringResource(R.string.project_space_missing_page_summary),
                            extra = stringResource(R.string.project_space_expected_path, state.rootPath),
                        )
                    } else {
                        ProjectSpaceWebView(
                            etaDir = File(state.rootPath, ProjectSpaceSpec.DIR_NAME),
                            reloadTick = reloadTick,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpaceNoticeCard(title: String, summary: String, extra: String? = null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            BasicComponent(title = title, summary = summary)
        }
        if (extra != null) {
            Text(
                text = extra,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun ProjectSpaceWebView(etaDir: File, reloadTick: Int, modifier: Modifier = Modifier) {
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val loader = WebViewAssetLoader.Builder()
                .addPathHandler(PROJECT_SPACE_PATH_PREFIX, ProjectSpaceAssetPathHandler(etaDir, context.applicationContext))
                .build()
            WebView(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                addJavascriptInterface(ProjectSpaceJsBridge(etaDir), "EtaSpace")
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse {
                        val url = request.url
                        if (url.scheme == "https" && url.host == PROJECT_SPACE_HOST) {
                            loader.shouldInterceptRequest(url)?.let { return it }
                        }
                        return blockedResponse()
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        return !(url.scheme == "https" && url.host == PROJECT_SPACE_HOST)
                    }
                }
                loadUrl(projectSpaceEntryUrl())
            }.also { webViewRef.value = it }
        },
        update = { },
        onRelease = { view ->
            webViewRef.value = null
            view.stopLoading()
            view.destroy()
        },
    )
    LaunchedEffect(reloadTick) {
        if (reloadTick > 0) webViewRef.value?.reload()
    }
}

private const val PROJECT_SPACE_HOST = "appassets.androidplatform.net"
private const val PROJECT_SPACE_PATH_PREFIX = "/space/"
private const val BUILTIN_RESOURCE_PREFIX = "__eta/"
private const val BUILTIN_BASE_CSS_PATH = "__eta/base.css"
private const val BUILTIN_MD_JS_PATH = "__eta/md.js"
private const val BUILTIN_BASE_CSS_ASSET = "project_space/base.css"
private const val BUILTIN_MD_JS_ASSET = "project_space/md.js"

/** 暴露给项目空间页面的唯一原生写入口：`window.EtaSpace.writeFile(path, content)`。 */
private class ProjectSpaceJsBridge(private val etaDir: File) {
    @JavascriptInterface
    fun writeFile(path: String, content: String): String =
        when (val result = ProjectSpaceFileBridge.write(etaDir, path, content)) {
            ProjectSpaceWriteResult.Ok -> """{"ok":true}"""
            is ProjectSpaceWriteResult.Rejected -> """{"ok":false,"error":"${result.code}"}"""
        }
}

private fun projectSpaceEntryUrl(): String =
    "https://$PROJECT_SPACE_HOST$PROJECT_SPACE_PATH_PREFIX${ProjectSpaceSpec.WEB_ENTRY}"

private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

/**
 * 把 `/space/…` 只读映射到 `.eta/…`；任何越出 `.eta` 的路径一律拒绝。
 * `/space/__eta/` 下是 App 内置只读资源（当前只有 `base.css`），不允许页面覆盖。
 */
private class ProjectSpaceAssetPathHandler(
    private val etaDir: File,
    private val assetsContext: Context,
) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        return when (path) {
            BUILTIN_BASE_CSS_PATH -> builtinAsset(BUILTIN_BASE_CSS_ASSET, "text/css")
            BUILTIN_MD_JS_PATH -> builtinAsset(BUILTIN_MD_JS_ASSET, "application/javascript")
            else -> if (path.startsWith(BUILTIN_RESOURCE_PREFIX)) null else handleEtaFile(path)
        }
    }

    private fun builtinAsset(assetPath: String, mime: String): WebResourceResponse? = runCatching {
        WebResourceResponse(mime, "utf-8", assetsContext.assets.open(assetPath)).apply {
            setResponseHeaders(mapOf("Cache-Control" to "no-cache"))
        }
    }.getOrNull()

    private fun handleEtaFile(path: String): WebResourceResponse? {
        val root = runCatching { etaDir.canonicalFile }.getOrNull() ?: return null
        if (!root.isDirectory) return null
        val target = runCatching { File(root, path).canonicalFile }.getOrNull() ?: return null
        if (!target.toPath().startsWith(root.toPath()) || !target.isFile || !target.canRead()) return null
        val mime = mimeTypeFor(target.name)
        val encoding = if (
            mime.startsWith("text/") || mime == "application/javascript" ||
            mime == "application/json" || mime == "image/svg+xml"
        ) {
            "utf-8"
        } else {
            null
        }
        return runCatching { WebResourceResponse(mime, encoding, target.inputStream()) }.getOrNull()
    }

    private fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "md", "txt", "log" -> "text/plain"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "wasm" -> "application/wasm"
        else -> "application/octet-stream"
    }
}
