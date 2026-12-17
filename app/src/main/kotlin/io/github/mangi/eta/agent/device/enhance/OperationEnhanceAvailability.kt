package io.github.mangi.eta.agent.device.enhance

import android.content.Context
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.datastore.SettingsDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Tool-catalog availability probe: reports whether the module silent channel can replace
 * accessibility for the module-supported GUI tools right now.
 */
internal object OperationEnhanceAvailability {
    /**
     * Cheap, non-blocking check used by tool-catalog projection: only the persisted switch.
     * The catalog must not depend on a live daemon probe — a probe timeout would silently
     * drop tools mid-conversation and invalidate the prompt prefix cache.
     */
    fun isSwitchOn(context: Context): Boolean =
        SettingsDataStore.cachedSettingsOrNull()?.operationEnhance?.enabled == true

    fun isModuleReady(context: Context): Boolean {
        val settings = SettingsDataStore.cachedSettingsOrNull()?.operationEnhance ?: return false
        if (!settings.enabled || !RootAccess.isGranted) return false
        val manifest = runCatching {
            context.assets.open(OPERATION_ENHANCE_MANIFEST_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()?.let { OperationEnhanceContract.parseManifest(it) } as? EnhanceResult.Success
            ?: return false
        val executor = BoundedRootCommandExecutor(AndroidAgentLogger, rootAvailable = { RootAccess.isGranted })
        return try {
            val client = ModuleDaemonClient(manifest.value, ExecutorRootCommandRunner(executor))
            val status = runBlocking(Dispatchers.IO) { client.status(800L) }
            status is EnhanceResult.Success && status.value.isReadyFor(manifest.value)
        } catch (_: Throwable) {
            false
        } finally {
            executor.close()
        }
    }
}
