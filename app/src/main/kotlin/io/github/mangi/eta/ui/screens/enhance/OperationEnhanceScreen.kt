package io.github.mangi.eta.ui.screens.enhance

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.agent.device.enhance.EffectiveChannel
import io.github.mangi.eta.agent.device.enhance.EnhanceResult
import io.github.mangi.eta.agent.device.enhance.ExecutorRootCommandRunner
import io.github.mangi.eta.agent.device.enhance.InstallPhase
import io.github.mangi.eta.agent.device.enhance.InstalledModuleInfo
import io.github.mangi.eta.agent.device.enhance.ModuleChannelStates
import io.github.mangi.eta.agent.device.enhance.ModuleDaemonClient
import io.github.mangi.eta.agent.device.enhance.ModuleDaemonStatus
import io.github.mangi.eta.agent.device.enhance.ModuleFileState
import io.github.mangi.eta.agent.device.enhance.ModuleInstallRepository
import io.github.mangi.eta.agent.device.enhance.ModuleRuntimeState
import io.github.mangi.eta.agent.device.enhance.OPERATION_ENHANCE_MANIFEST_ASSET
import io.github.mangi.eta.agent.device.enhance.OperationEnhanceManifest
import io.github.mangi.eta.agent.device.enhance.resolveOperationEnhance
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.OperationEnhanceSettings
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.state.description
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.io.File

private enum class MonitorPhase { Loading, Ready, Unavailable }

private data class PageMonitorState(
    val phase: MonitorPhase,
    val lastUpdatedElapsedMs: Long? = null,
    val moduleVersion: String? = null,
    val daemonRunning: Boolean = false,
    val channels: ModuleChannelStates? = null,
    val lastError: String? = null,
    val unavailableReason: String? = null,
)

private sealed interface InstallUiState {
    data object Idle : InstallUiState
    data object Preparing : InstallUiState
    data object Installing : InstallUiState
    data object InstalledNeedsReboot : InstallUiState
    data class Failed(val code: String, val detail: String?) : InstallUiState
}

@Composable
fun OperationEnhanceScreen(
    onBack: () -> Unit,
    onOpenSystemEnhance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val settingsFlow = remember { SettingsDataStore.operationEnhanceSettingsFlow() }
    val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = OperationEnhanceSettings())
    val root by RootAccess.state.collectAsStateWithLifecycle()

    val executor = remember { BoundedRootCommandExecutor(AndroidAgentLogger) }
    DisposableEffect(executor) {
        onDispose { executor.close() }
    }
    val runner = remember(executor) { ExecutorRootCommandRunner(executor) }
    val repository = remember(context, runner) {
        ModuleInstallRepository(
            runner = runner,
            manifestLoader = {
                context.assets.open(OPERATION_ENHANCE_MANIFEST_ASSET).use { it.readBytes() }
            },
            zipLoader = { manifest ->
                context.assets.open(manifest.zipAssetPath).use { it.readBytes() }
            },
            workingZipFile = File(context.cacheDir, "operation_enhance/module.zip"),
        )
    }

    var manifest by remember { mutableStateOf<OperationEnhanceManifest?>(null) }
    var manifestFailure by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf<InstalledModuleInfo?>(null) }
    var installedNeedsReboot by remember { mutableStateOf(false) }
    var monitor by remember { mutableStateOf<PageMonitorState?>(null) }
    var lastStatus by remember { mutableStateOf<ModuleDaemonStatus?>(null) }
    var installState by remember { mutableStateOf<InstallUiState>(InstallUiState.Idle) }
    var settingFailure by remember { mutableStateOf(false) }
    var settingBusy by remember { mutableStateOf(false) }
    val refreshChannel = remember { Channel<Unit>(Channel.CONFLATED) }

    LaunchedEffect(repository) {
        when (val result = repository.loadManifest()) {
            is EnhanceResult.Success -> {
                manifest = result.value
                manifestFailure = null
            }
            is EnhanceResult.Failure -> {
                manifest = null
                manifestFailure = result.code
            }
        }
    }

    LaunchedEffect(lifecycleOwner, manifest, root.isGranted, installedNeedsReboot, runner) {
        val currentManifest = manifest ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                monitor = null
                lastStatus = null
                installed = null
                while (refreshChannel.tryReceive().isSuccess) {
                    // drop stale manual-refresh signals from a previous page visit
                }
                if (!root.isGranted) return@repeatOnLifecycle
                if (installedNeedsReboot) return@repeatOnLifecycle

                when (val probe = repository.probeInstalled(currentManifest)) {
                    is EnhanceResult.Success -> installed = probe.value
                    is EnhanceResult.Failure -> {
                        monitor = PageMonitorState(
                            phase = MonitorPhase.Unavailable,
                            unavailableReason = probe.code,
                        )
                        return@repeatOnLifecycle
                    }
                }
                if (installed == null) return@repeatOnLifecycle

                val client = ModuleDaemonClient(currentManifest, runner)
                monitor = PageMonitorState(phase = MonitorPhase.Loading)
                while (isActive) {
                    val startedAt = SystemClock.elapsedRealtime()
                    when (val result = client.status(STATUS_TIMEOUT_MS)) {
                        is EnhanceResult.Success -> {
                            val status = result.value
                            lastStatus = status
                            val updatedAt = SystemClock.elapsedRealtime()
                            monitor = if (status.isReadyFor(currentManifest)) {
                                PageMonitorState(
                                    phase = MonitorPhase.Ready,
                                    lastUpdatedElapsedMs = updatedAt,
                                    moduleVersion = status.moduleVersion,
                                    daemonRunning = true,
                                    channels = status.channels,
                                    lastError = status.lastError,
                                )
                            } else {
                                PageMonitorState(
                                    phase = MonitorPhase.Unavailable,
                                    lastUpdatedElapsedMs = updatedAt,
                                    moduleVersion = status.moduleVersion,
                                    daemonRunning = status.daemon == "running",
                                    channels = status.channels,
                                    lastError = status.lastError,
                                    unavailableReason = if (status.daemon == "running") {
                                        "VERSION_MISMATCH"
                                    } else {
                                        "DAEMON_DOWN"
                                    },
                                )
                            }
                        }
                        is EnhanceResult.Failure -> {
                            val previous = monitor
                            monitor = PageMonitorState(
                                phase = MonitorPhase.Unavailable,
                                lastUpdatedElapsedMs = previous?.lastUpdatedElapsedMs,
                                moduleVersion = previous?.moduleVersion,
                                daemonRunning = false,
                                channels = previous?.channels,
                                lastError = when (result.code) {
                                    "DAEMON_UNAVAILABLE" -> "DAEMON_DOWN"
                                    else -> result.code
                                },
                                unavailableReason = when (result.code) {
                                    "DAEMON_UNAVAILABLE" -> "DAEMON_DOWN"
                                    else -> result.code
                                },
                            )
                        }
                    }
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    val waitMs = (POLL_INTERVAL_MS - elapsed).coerceAtLeast(MIN_POLL_GAP_MS)
                    withTimeoutOrNull(waitMs) { refreshChannel.receive() }
                }
            } finally {
                monitor = null
                lastStatus = null
                installed = null
            }
        }
    }

    val daemonReady = monitor?.phase == MonitorPhase.Ready
    val resolution = resolveOperationEnhance(settings, daemonReady)
    val runtimeState = deriveRuntimeState(
        manifest = manifest,
        installed = installed,
        monitor = monitor,
        installedNeedsReboot = installedNeedsReboot,
    )
    val installing = installState is InstallUiState.Preparing || installState is InstallUiState.Installing
    val installAllowed = root.isGranted && manifest != null && !installing &&
        !installedNeedsReboot && when (installed?.fileState) {
            ModuleFileState.InstalledSameVersion, ModuleFileState.InstalledNewer -> false
            else -> true
        }
    val switchEnabled = settings.enabled || resolution.canEnableFeature

    fun writeSetting(block: suspend () -> Unit) {
        if (settingBusy) return
        scope.launch {
            settingBusy = true
            val result = runCatching { block() }
            settingFailure = result.isFailure
            settingBusy = false
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.operation_enhance_title),
        onBack = onBack,
        modifier = modifier,
    ) {
        item(key = "operation-enhance-switch") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp, bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.operation_enhance_switch_title),
                    summary = stringResource(R.string.operation_enhance_switch_summary),
                    checked = settings.enabled,
                    onCheckedChange = { enabled ->
                        writeSetting { SettingsDataStore.setOperationEnhanceEnabled(enabled) }
                    },
                    enabled = !settingBusy && (settings.enabled || resolution.canEnableFeature),
                )
                BasicComponent(
                    title = stringResource(R.string.operation_enhance_effective_title),
                    summary = effectiveChannelText(resolution.effectiveChannel),
                )
                if (!switchEnabled && !settings.enabled) {
                    FooterHint(
                        text = stringResource(R.string.operation_enhance_switch_unavailable),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (resolution.degraded) {
                    FooterHint(
                        text = stringResource(R.string.operation_enhance_fallback_active),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (settingFailure) {
                    FooterHint(
                        text = stringResource(R.string.operation_enhance_setting_failed),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        item(key = "operation-enhance-module-title") {
            SmallTitle(stringResource(R.string.operation_enhance_module_title))
        }
        item(key = "operation-enhance-module") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                BasicComponent(
                    title = stringResource(R.string.operation_enhance_module_status_title),
                    summary = moduleStatusText(
                        rootGranted = root.isGranted,
                        rootStatus = root.status,
                        manifestFailure = manifestFailure,
                        manifestLoaded = manifest != null,
                        installed = installed,
                        runtimeState = runtimeState,
                        installedNeedsReboot = installedNeedsReboot,
                    ),
                    endActions = {
                        val actionText = installActionText(
                            installed = installed,
                            installedNeedsReboot = installedNeedsReboot,
                            installState = installState,
                        )
                        if (actionText != null) {
                            TextButton(
                                text = actionText,
                                enabled = installAllowed,
                                minWidth = 0.dp,
                                minHeight = 32.dp,
                                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = {
                                    val currentManifest = manifest ?: return@TextButton
                                    scope.launch {
                                        installState = InstallUiState.Preparing
                                        val result = repository.installOrUpdate(currentManifest) { phase ->
                                            scope.launch(Dispatchers.Main.immediate) {
                                                installState = when (phase) {
                                                    InstallPhase.PreparingZip -> InstallUiState.Preparing
                                                    InstallPhase.Installing -> InstallUiState.Installing
                                                }
                                            }
                                        }
                                        installState = when (result) {
                                            is EnhanceResult.Success -> {
                                                installedNeedsReboot = true
                                                InstallUiState.InstalledNeedsReboot
                                            }
                                            is EnhanceResult.Failure -> InstallUiState.Failed(result.code, result.message)
                                        }
                                    }
                                },
                            )
                        }
                    },
                )
                if (!root.isGranted) {
                    BasicComponent(
                        title = stringResource(R.string.operation_enhance_root_required),
                        summary = rootStatusText(root.status),
                    )
                }
                when (val state = installState) {
                    is InstallUiState.Failed -> {
                        FooterHint(
                            text = installFailureText(state.code, state.detail),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    InstallUiState.InstalledNeedsReboot -> {
                        FooterHint(
                            text = stringResource(R.string.operation_enhance_install_needs_reboot),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    else -> Unit
                }
                if (installed?.fileState == ModuleFileState.InstalledNewer) {
                    FooterHint(
                        text = stringResource(R.string.operation_enhance_module_newer),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (!root.isGranted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        text = stringResource(R.string.operation_enhance_open_system_enhance),
                        onClick = onOpenSystemEnhance,
                        minWidth = 0.dp,
                        minHeight = 32.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        item(key = "operation-enhance-root-title") {
            SmallTitle(stringResource(R.string.operation_enhance_root_title))
        }
        item(key = "operation-enhance-root") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.operation_enhance_root_fallback_title),
                    summary = stringResource(R.string.operation_enhance_root_fallback_summary),
                    checked = settings.rootFallbackEnabled,
                    onCheckedChange = { enabled ->
                        writeSetting {
                            SettingsDataStore.setOperationRootFallbackEnabled(enabled)
                        }
                    },
                    enabled = !settingBusy,
                )
                BasicComponent(
                    title = stringResource(R.string.operation_enhance_root_status_title),
                    summary = rootStatusText(root.status),
                )
                BasicComponent(
                    title = stringResource(R.string.operation_enhance_effective_title),
                    summary = if (resolution.degraded) {
                        stringResource(R.string.operation_enhance_effective_accessibility)
                    } else {
                        effectiveChannelText(resolution.effectiveChannel)
                    },
                )
            }
        }

        item(key = "operation-enhance-monitor-title") {
            SmallTitle(stringResource(R.string.operation_enhance_monitor_title))
        }
        item(key = "operation-enhance-monitor") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                BasicComponent(
                    title = stringResource(R.string.operation_enhance_monitor_status_title),
                    summary = monitorSummaryText(
                        rootGranted = root.isGranted,
                        installed = installed,
                        installedNeedsReboot = installedNeedsReboot,
                        monitor = monitor,
                    ),
                    endActions = {
                        if (root.isGranted && installed != null && !installedNeedsReboot) {
                            TextButton(
                                text = stringResource(R.string.operation_enhance_refresh),
                                minWidth = 0.dp,
                                minHeight = 32.dp,
                                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = { refreshChannel.trySend(Unit) },
                            )
                        }
                    },
                )
                val snapshot = monitor
                if (snapshot?.channels != null) {
                    BasicComponent(
                        title = stringResource(R.string.operation_enhance_channel_evdev),
                        summary = channelStateText(snapshot.channels.evdev),
                    )
                    BasicComponent(
                        title = stringResource(R.string.operation_enhance_channel_ui_tree),
                        summary = channelStateText(snapshot.channels.uiTree),
                    )
                    BasicComponent(
                        title = stringResource(R.string.operation_enhance_channel_screencap),
                        summary = channelStateText(snapshot.channels.screencap),
                    )
                }
                if (snapshot?.lastUpdatedElapsedMs != null) {
                    val elapsed = (SystemClock.elapsedRealtime() - snapshot.lastUpdatedElapsedMs).coerceAtLeast(0L)
                    FooterHint(
                        text = stringResource(
                            R.string.operation_enhance_monitor_updated,
                            elapsed,
                        ) + if (snapshot.phase == MonitorPhase.Unavailable && snapshot.channels != null) {
                            " · " + stringResource(R.string.operation_enhance_monitor_stale)
                        } else {
                            ""
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (!snapshot?.lastError.isNullOrBlank() && snapshot?.phase == MonitorPhase.Ready) {
                    FooterHint(
                        text = stringResource(R.string.operation_enhance_monitor_last_error, snapshot?.lastError.orEmpty()),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            FooterHint(
                text = stringResource(R.string.operation_enhance_monitor_hint),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

private fun deriveRuntimeState(
    manifest: OperationEnhanceManifest?,
    installed: InstalledModuleInfo?,
    monitor: PageMonitorState?,
    installedNeedsReboot: Boolean,
): ModuleRuntimeState = when {
    installedNeedsReboot -> ModuleRuntimeState.NeedsReboot
    manifest == null || installed == null -> ModuleRuntimeState.NotInstalled
    installed.fileState == ModuleFileState.Invalid -> ModuleRuntimeState.Invalid
    monitor?.phase == MonitorPhase.Ready -> ModuleRuntimeState.Running
    monitor?.unavailableReason == "VERSION_MISMATCH" -> ModuleRuntimeState.VersionMismatch
    else -> ModuleRuntimeState.DaemonDown
}

@Composable
private fun effectiveChannelText(channel: EffectiveChannel): String = stringResource(
    when (channel) {
        EffectiveChannel.Off -> R.string.operation_enhance_effective_off
        EffectiveChannel.Module -> R.string.operation_enhance_effective_module
        EffectiveChannel.AccessibilityFallback -> R.string.operation_enhance_effective_accessibility
        EffectiveChannel.Unavailable -> R.string.operation_enhance_effective_unavailable
    },
)

@Composable
private fun rootStatusText(status: RootAccessStatus): String = when (status) {
    RootAccessStatus.UNKNOWN -> stringResource(R.string.operation_enhance_root_unknown)
    else -> {
        val context = LocalContext.current
        val root = RootAccess.state.collectAsStateWithLifecycle().value
        root.description(context)
    }
}

@Composable
private fun moduleStatusText(
    rootGranted: Boolean,
    rootStatus: RootAccessStatus,
    manifestFailure: String?,
    manifestLoaded: Boolean,
    installed: InstalledModuleInfo?,
    runtimeState: ModuleRuntimeState,
    installedNeedsReboot: Boolean,
): String = when {
    manifestFailure != null -> stringResource(R.string.operation_enhance_manifest_failed, manifestFailure)
    !manifestLoaded -> stringResource(R.string.operation_enhance_loading)
    !rootGranted -> stringResource(R.string.operation_enhance_module_root_required)
    installedNeedsReboot -> stringResource(R.string.operation_enhance_needs_reboot)
    runtimeState == ModuleRuntimeState.Invalid -> stringResource(R.string.operation_enhance_module_invalid)
    runtimeState == ModuleRuntimeState.NeedsReboot -> stringResource(R.string.operation_enhance_needs_reboot)
    runtimeState == ModuleRuntimeState.Running -> stringResource(
        R.string.operation_enhance_module_running,
        installed?.versionName.orEmpty(),
    )
    runtimeState == ModuleRuntimeState.VersionMismatch -> stringResource(R.string.operation_enhance_version_mismatch)
    runtimeState == ModuleRuntimeState.DaemonDown && installed != null -> stringResource(
        R.string.operation_enhance_daemon_down,
        installed.versionName,
    )
    installed == null -> stringResource(R.string.operation_enhance_not_installed)
    else -> stringResource(R.string.operation_enhance_not_installed)
}

@Composable
private fun installActionText(
    installed: InstalledModuleInfo?,
    installedNeedsReboot: Boolean,
    installState: InstallUiState,
): String? = when {
    installedNeedsReboot || installState is InstallUiState.InstalledNeedsReboot -> null
    installState is InstallUiState.Preparing || installState is InstallUiState.Installing ->
        stringResource(R.string.operation_enhance_installing)
    installed == null || installed.fileState == ModuleFileState.Invalid ->
        stringResource(R.string.operation_enhance_install_button)
    installed.fileState == ModuleFileState.InstalledOlder ->
        stringResource(R.string.operation_enhance_update_button)
    installed.fileState == ModuleFileState.InstalledSameVersion -> null
    installed.fileState == ModuleFileState.InstalledNewer -> null
    else -> null
}

@Composable
private fun installFailureText(code: String, detail: String?): String {
    val prefix = stringResource(R.string.operation_enhance_install_failed)
    val mapped = when {
        code == "NO_ROOT" -> stringResource(R.string.operation_enhance_install_no_root)
        code == "ZIP_MISSING" -> stringResource(R.string.operation_enhance_install_zip_missing)
        code == "HASH_MISMATCH" -> stringResource(R.string.operation_enhance_install_hash_mismatch)
        code == "INSTALLER_UNAVAILABLE" -> stringResource(R.string.operation_enhance_installer_unavailable)
        code == "TIMEOUT" -> stringResource(R.string.operation_enhance_install_timeout)
        code == "IO_ERROR" -> stringResource(R.string.operation_enhance_install_io_error)
        code == "INSTALLED_NEWER" -> stringResource(R.string.operation_enhance_module_newer)
        else -> code
    }
    return "$prefix：$mapped" + if (!detail.isNullOrBlank() && mapped == code) "（$detail）" else ""
}

@Composable
private fun monitorSummaryText(
    rootGranted: Boolean,
    installed: InstalledModuleInfo?,
    installedNeedsReboot: Boolean,
    monitor: PageMonitorState?,
): String = when {
    installedNeedsReboot -> stringResource(R.string.operation_enhance_monitor_waiting_reboot)
    installed == null -> stringResource(R.string.operation_enhance_monitor_not_installed)
    !rootGranted -> stringResource(R.string.operation_enhance_monitor_root_required)
    monitor == null || monitor.phase == MonitorPhase.Loading ->
        stringResource(R.string.operation_enhance_monitor_loading)
    monitor.phase == MonitorPhase.Ready -> stringResource(
        R.string.operation_enhance_monitor_ready,
        monitor.moduleVersion.orEmpty(),
    )
    else -> when (monitor.unavailableReason) {
        "DAEMON_DOWN" -> stringResource(R.string.operation_enhance_monitor_daemon_down)
        "VERSION_MISMATCH" -> stringResource(R.string.operation_enhance_version_mismatch)
        "DAEMON_TIMEOUT" -> stringResource(R.string.operation_enhance_monitor_timeout)
        "ROOT_REQUIRED" -> stringResource(R.string.operation_enhance_root_required)
        "PROTOCOL_ERROR" -> stringResource(R.string.operation_enhance_monitor_protocol_error)
        else -> stringResource(
            R.string.operation_enhance_monitor_unavailable_reason,
            monitor.unavailableReason.orEmpty(),
        )
    }
}

@Composable
private fun channelStateText(state: String): String = stringResource(
    when (state) {
        "ready" -> R.string.operation_enhance_channel_ready
        "busy" -> R.string.operation_enhance_channel_busy
        else -> R.string.operation_enhance_channel_unavailable
    },
)

private const val POLL_INTERVAL_MS = 1_000L
private const val STATUS_TIMEOUT_MS = 800L
private const val MIN_POLL_GAP_MS = 100L
