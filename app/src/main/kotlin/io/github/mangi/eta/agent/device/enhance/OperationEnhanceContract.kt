package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.data.model.OperationEnhanceSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

internal const val OPERATION_ENHANCE_MANIFEST_ASSET = "operation_enhance/manifest.json"
internal const val OPERATION_ENHANCE_ZIP_ASSET = "operation_enhance/module.zip"

internal sealed interface EnhanceResult<out T> {
    data class Success<T>(val value: T) : EnhanceResult<T>
    data class Failure(val code: String, val message: String? = null) : EnhanceResult<Nothing>
}

@Serializable
internal data class OperationEnhanceManifest(
    val moduleId: String,
    val moduleName: String,
    val versionName: String,
    val versionCode: Int,
    val protocolVersion: Int,
    val daemonClass: String,
    val socketRelativePath: String,
    val logRelativePath: String,
    val zipAssetName: String,
    val zipSha256: String,
) {
    val moduleRootPath: String get() = "/data/adb/modules/$moduleId"
    val modulePropPath: String get() = "$moduleRootPath/module.prop"
    val socketPath: String get() = "$moduleRootPath/$socketRelativePath"
    val logPath: String get() = "$moduleRootPath/$logRelativePath"
    val zipAssetPath: String get() = "operation_enhance/$zipAssetName"

    fun validate(): Boolean {
        if (!moduleId.matches(Regex("[A-Za-z0-9._-]+"))) return false
        if (versionName.isBlank() || versionCode <= 0 || protocolVersion <= 0) return false
        if (daemonClass.isBlank()) return false
        if (!isSafeRelativePath(socketRelativePath) || !isSafeRelativePath(logRelativePath)) return false
        if (!zipAssetName.matches(Regex("[A-Za-z0-9._-]+"))) return false
        return zipSha256.matches(Regex("[0-9a-fA-F]{64}"))
    }

    private fun isSafeRelativePath(value: String): Boolean =
        value.isNotBlank() && !value.startsWith('/') && value.split('/').none { it == ".." || it.isEmpty() }
}

internal enum class ModuleFileState {
    NotInstalled,
    InstalledSameVersion,
    InstalledOlder,
    InstalledNewer,
    Invalid,
}

internal data class InstalledModuleInfo(
    val versionName: String,
    val versionCode: Int,
    val fileState: ModuleFileState,
)

internal object OperationEnhanceContract {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(raw: String): EnhanceResult<OperationEnhanceManifest> {
        val manifest = runCatching {
            json.decodeFromString<OperationEnhanceManifest>(raw)
        }.getOrNull() ?: return EnhanceResult.Failure("MANIFEST_INVALID", "manifest json invalid")
        if (!manifest.validate()) return EnhanceResult.Failure("MANIFEST_INVALID", "manifest fields invalid")
        return EnhanceResult.Success(manifest)
    }

    /** Returns null when module.prop is absent or lacks a usable version pair. */
    fun parseModuleProp(raw: String?): Pair<String, Int>? {
        if (raw == null) return null
        var version: String? = null
        var code: Int? = null
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) return@forEach
            val index = trimmed.indexOf('=')
            if (index <= 0) return@forEach
            val key = trimmed.substring(0, index).trim()
            val value = trimmed.substring(index + 1).trim()
            when (key) {
                "version" -> version = value
                "versionCode" -> code = value.toIntOrNull()
            }
        }
        val name = version ?: return null
        val versionCode = code ?: return null
        if (name.isBlank() || versionCode <= 0) return null
        return name to versionCode
    }

    fun evaluateFileState(manifest: OperationEnhanceManifest, versionCode: Int): ModuleFileState =
        when {
            versionCode == manifest.versionCode -> ModuleFileState.InstalledSameVersion
            versionCode < manifest.versionCode -> ModuleFileState.InstalledOlder
            else -> ModuleFileState.InstalledNewer
        }

    fun installedInfo(manifest: OperationEnhanceManifest, rawProp: String?): EnhanceResult<InstalledModuleInfo> {
        val parsed = parseModuleProp(rawProp)
            ?: return EnhanceResult.Failure("MODULE_INVALID", "module.prop missing version")
        return EnhanceResult.Success(
            InstalledModuleInfo(
                versionName = parsed.first,
                versionCode = parsed.second,
                fileState = evaluateFileState(manifest, parsed.second),
            ),
        )
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }
}

internal enum class EffectiveChannel {
    Off,
    Module,
    AccessibilityFallback,
    Unavailable,
}

internal data class OperationEnhanceResolution(
    val effectiveChannel: EffectiveChannel,
    val canEnableFeature: Boolean,
    val degraded: Boolean,
)

internal fun resolveOperationEnhance(
    settings: OperationEnhanceSettings,
    daemonReady: Boolean,
): OperationEnhanceResolution {
    val canEnable = daemonReady || settings.rootFallbackEnabled
    return when {
        !settings.enabled -> OperationEnhanceResolution(
            effectiveChannel = EffectiveChannel.Off,
            canEnableFeature = canEnable,
            degraded = false,
        )
        daemonReady -> OperationEnhanceResolution(
            effectiveChannel = EffectiveChannel.Module,
            canEnableFeature = true,
            degraded = false,
        )
        settings.rootFallbackEnabled -> OperationEnhanceResolution(
            effectiveChannel = EffectiveChannel.AccessibilityFallback,
            canEnableFeature = true,
            degraded = true,
        )
        else -> OperationEnhanceResolution(
            effectiveChannel = EffectiveChannel.Unavailable,
            canEnableFeature = false,
            degraded = false,
        )
    }
}

internal data class ModuleChannelStates(
    val evdev: String = "unavailable",
    val uiTree: String = "unavailable",
    val screencap: String = "unavailable",
)

internal data class ModuleDaemonStatus(
    val daemon: String,
    val moduleVersion: String,
    val protocolVersion: Int,
    val channels: ModuleChannelStates,
    val lastError: String?,
) {
    fun isReadyFor(manifest: OperationEnhanceManifest): Boolean =
        daemon == "running" &&
            protocolVersion == manifest.protocolVersion &&
            moduleVersion == manifest.versionName
}

internal enum class ModuleRuntimeState {
    NotInstalled,
    NeedsReboot,
    VersionMismatch,
    Running,
    DaemonDown,
    Invalid,
}

internal fun deriveModuleRuntimeState(
    manifest: OperationEnhanceManifest?,
    installed: InstalledModuleInfo?,
    status: ModuleDaemonStatus?,
    installedNeedsReboot: Boolean,
): ModuleRuntimeState {
    if (installedNeedsReboot) return ModuleRuntimeState.NeedsReboot
    if (manifest == null || installed == null) return ModuleRuntimeState.NotInstalled
    if (installed.fileState == ModuleFileState.Invalid) return ModuleRuntimeState.Invalid
    val daemonRunning = status?.daemon == "running"
    if (daemonRunning) {
        return if (status.protocolVersion == manifest.protocolVersion &&
            status.moduleVersion == manifest.versionName
        ) ModuleRuntimeState.Running else ModuleRuntimeState.VersionMismatch
    }
    return when (installed.fileState) {
        ModuleFileState.InstalledNewer, ModuleFileState.InstalledOlder -> ModuleRuntimeState.DaemonDown
        else -> ModuleRuntimeState.DaemonDown
    }
}
