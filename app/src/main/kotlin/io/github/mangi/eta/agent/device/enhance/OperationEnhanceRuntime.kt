package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.data.model.OperationEnhanceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import android.view.Display

/** Result of resolving a runtime device action against operation-enhance settings. */
internal sealed interface ChannelDispatch {
    data object Disabled : ChannelDispatch
    data class Module(
        val channel: ModuleDaemonChannel,
        val fallbackAllowed: Boolean,
    ) : ChannelDispatch
    data class Fallback(val reason: String?) : ChannelDispatch
    data class Unavailable(val code: String, val message: String? = null) : ChannelDispatch
}

/**
 * Runtime-side channel selector. Reads the persisted switch on demand, probes the module
 * daemon only when enabled, and never touches accessibility when the module is healthy.
 */
internal class OperationEnhanceRuntime(
    private val manifestLoader: () -> String,
    private val runner: RootCommandRunner,
    private val settingsProvider: () -> OperationEnhanceSettings,
    private val rootAvailable: () -> Boolean,
    private val screenshotTargetProvider: () -> java.io.File? = { null },
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val manifestLock = Any()
    @Volatile private var cachedManifest: OperationEnhanceManifest? = null
    @Volatile private var manifestFailed = false

    // Probing the daemon costs a `su` process plus a socket round trip (~40-90 ms) and up to
    // the probe timeout when the daemon is wedged. Caching the verdict keeps repeated GUI
    // actions inside one run from paying that cost on every single call.
    private val daemonLock = Any()
    @Volatile private var lastVerdict: Boolean = false
    @Volatile private var lastVerdictAtMs: Long = 0L

    fun resolve(displayId: Int = Display.DEFAULT_DISPLAY): ChannelDispatch {
        val settings = settingsProvider()
        if (!settings.enabled) return ChannelDispatch.Disabled
        if (displayId != Display.DEFAULT_DISPLAY) return ChannelDispatch.Disabled
        if (!rootAvailable()) {
            return fallbackOrUnavailable(settings, null)
        }
        val manifest = loadManifest() ?: return fallbackOrUnavailable(settings, "MANIFEST_INVALID")
        val client = ModuleDaemonClient(manifest, runner)
        val ready = daemonReady(manifest, client)
        val resolution = resolveOperationEnhance(settings, ready)
        return when (resolution.effectiveChannel) {
            EffectiveChannel.Off -> ChannelDispatch.Disabled
            EffectiveChannel.Module -> ChannelDispatch.Module(
                channel = ModuleDaemonChannel(
                    manifest = manifest,
                    client = client,
                    runner = runner,
                    screenshotTarget = screenshotTargetProvider,
                ),
                fallbackAllowed = settings.rootFallbackEnabled,
            )
            EffectiveChannel.AccessibilityFallback -> ChannelDispatch.Fallback("MODULE_UNAVAILABLE")
            EffectiveChannel.Unavailable -> ChannelDispatch.Unavailable("MODULE_UNAVAILABLE")
        }
    }

    /** Records that the daemon just failed, so the next call re-probes instead of trusting the cache. */
    fun invalidateDaemonVerdict() {
        lastVerdictAtMs = 0L
    }

    private fun daemonReady(manifest: OperationEnhanceManifest, client: ModuleDaemonClient): Boolean {
        val now = clock()
        val cached = lastVerdictAtMs != 0L && now - lastVerdictAtMs < READY_CACHE_MS
        if (cached) return lastVerdict
        synchronized(daemonLock) {
            val inner = clock()
            if (lastVerdictAtMs != 0L && inner - lastVerdictAtMs < READY_CACHE_MS) return lastVerdict
            val status = runBlocking(Dispatchers.IO) { client.status(STATUS_TIMEOUT_MS) }
            val ready = status is EnhanceResult.Success && status.value.isReadyFor(manifest)
            lastVerdict = ready
            lastVerdictAtMs = clock()
            return ready
        }
    }

    fun accessibilityChannel(displayId: Int = Display.DEFAULT_DISPLAY): SilentDeviceChannel =
        AccessibilityFallbackChannel(displayId)

    fun unavailableChannel(code: String): SilentDeviceChannel = UnavailableChannel(code)

    private fun fallbackOrUnavailable(
        settings: OperationEnhanceSettings,
        reason: String?,
    ): ChannelDispatch {
        val resolution = resolveOperationEnhance(settings, daemonReady = false)
        return when (resolution.effectiveChannel) {
            EffectiveChannel.AccessibilityFallback -> ChannelDispatch.Fallback(reason)
            EffectiveChannel.Unavailable -> ChannelDispatch.Unavailable(reason ?: "MODULE_UNAVAILABLE")
            else -> ChannelDispatch.Disabled
        }
    }

    private fun loadManifest(): OperationEnhanceManifest? {
        cachedManifest?.let { return it }
        if (manifestFailed) return null
        synchronized(manifestLock) {
            cachedManifest?.let { return it }
            if (manifestFailed) return null
            val parsed = runCatching { manifestLoader() }.getOrNull()
                ?.let { OperationEnhanceContract.parseManifest(it) }
            if (parsed is EnhanceResult.Success) {
                cachedManifest = parsed.value
                return parsed.value
            }
            manifestFailed = true
            return null
        }
    }

    private companion object {
        const val STATUS_TIMEOUT_MS = 800L
        const val READY_CACHE_MS = 5_000L
    }
}
