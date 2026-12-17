package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.data.model.OperationEnhanceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationEnhanceContractTest {
    private fun manifestJson(overrides: String = ""): String {
        val base = """
            {
              "moduleId": "display_core",
              "moduleName": "Display Core",
              "versionName": "1.0.0",
              "versionCode": 1,
              "protocolVersion": 1,
              "daemonClass": "display.core.DaemonMain",
              "socketRelativePath": "run/daemon.sock",
              "logRelativePath": "var/log/daemon.log",
              "zipAssetName": "module.zip",
              "zipSha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            }
        """.trimIndent()
        return if (overrides.isBlank()) base else base.replace("\"moduleId\": \"display_core\"", overrides)
    }

    @Test
    fun parsesValidManifestAndRejectsUnsafeFields() {
        val parsed = OperationEnhanceContract.parseManifest(manifestJson())
        assertTrue(parsed is EnhanceResult.Success)
        val manifest = (parsed as EnhanceResult.Success).value
        assertEquals("/data/adb/modules/display_core", manifest.moduleRootPath)
        assertEquals("/data/adb/modules/display_core/run/daemon.sock", manifest.socketPath)

        assertTrue(OperationEnhanceContract.parseManifest("{bad") is EnhanceResult.Failure)
        assertTrue(
            OperationEnhanceContract.parseManifest(manifestJson("\"moduleId\": \"../bad\"")) is EnhanceResult.Failure,
        )
        assertTrue(
            OperationEnhanceContract.parseManifest(
                manifestJson().replace("run/daemon.sock", "../escape.sock"),
            ) is EnhanceResult.Failure,
        )
        assertTrue(
            OperationEnhanceContract.parseManifest(
                manifestJson().replace("0123456789abcdef", "not-a-sha"),
            ) is EnhanceResult.Failure,
        )
    }

    @Test
    fun parsesModulePropAndEvaluatesVersionState() {
        val manifest = (OperationEnhanceContract.parseManifest(manifestJson()) as EnhanceResult.Success).value
        assertEquals("1.0.0" to 1, OperationEnhanceContract.parseModuleProp("id=display_core\nversion=1.0.0\nversionCode=1\n"))
        assertEquals(null, OperationEnhanceContract.parseModuleProp("id=display_core\nversion=1.0.0\n"))
        assertEquals(null, OperationEnhanceContract.parseModuleProp(""))
        assertEquals(ModuleFileState.InstalledSameVersion, OperationEnhanceContract.evaluateFileState(manifest, 1))
        assertEquals(ModuleFileState.InstalledOlder, OperationEnhanceContract.evaluateFileState(manifest, 0))
        assertEquals(ModuleFileState.InstalledNewer, OperationEnhanceContract.evaluateFileState(manifest, 2))
        val info = OperationEnhanceContract.installedInfo(manifest, "version=1.0.0\nversionCode=1")
        assertTrue(info is EnhanceResult.Success)
        assertTrue(OperationEnhanceContract.installedInfo(manifest, "version=1.0.0") is EnhanceResult.Failure)
    }

    @Test
    fun hashesKnownSha256Vector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            OperationEnhanceContract.sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun defaultsAndResolverTruthTable() {
        val defaults = OperationEnhanceSettings()
        assertFalse(defaults.enabled)
        assertTrue(defaults.rootFallbackEnabled)

        val off = resolveOperationEnhance(defaults, daemonReady = true)
        assertEquals(EffectiveChannel.Off, off.effectiveChannel)
        assertTrue(off.canEnableFeature)
        assertFalse(off.degraded)

        val module = resolveOperationEnhance(
            OperationEnhanceSettings(enabled = true, rootFallbackEnabled = false),
            daemonReady = true,
        )
        assertEquals(EffectiveChannel.Module, module.effectiveChannel)
        assertFalse(module.degraded)

        val fallback = resolveOperationEnhance(
            OperationEnhanceSettings(enabled = true, rootFallbackEnabled = true),
            daemonReady = false,
        )
        assertEquals(EffectiveChannel.AccessibilityFallback, fallback.effectiveChannel)
        assertTrue(fallback.degraded)
        assertTrue(fallback.canEnableFeature)

        val unavailable = resolveOperationEnhance(
            OperationEnhanceSettings(enabled = true, rootFallbackEnabled = false),
            daemonReady = false,
        )
        assertEquals(EffectiveChannel.Unavailable, unavailable.effectiveChannel)
        assertFalse(unavailable.canEnableFeature)
        assertFalse(unavailable.degraded)
    }
}
