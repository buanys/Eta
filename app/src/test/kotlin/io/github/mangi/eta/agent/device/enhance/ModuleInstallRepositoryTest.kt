package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModuleInstallRepositoryTest {
    private val zipBytes = "module-zip-bytes".toByteArray()
    private val manifestJson = """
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
          "zipSha256": "${OperationEnhanceContract.sha256Hex(zipBytes)}"
        }
    """.trimIndent()
    private val manifest = (OperationEnhanceContract.parseManifest(manifestJson) as EnhanceResult.Success).value

    private fun result(
        exitCode: Int = 0,
        stdout: String = "",
        timedOut: Boolean = false,
        errorCode: String = "",
    ) = BoundedRootCommandExecutor.Result(exitCode, stdout, "", timedOut, false, errorCode)

    private fun tempZip(): File {
        val dir = Files.createTempDirectory("eta-enhance-test").toFile()
        return File(dir, "module.zip")
    }

    private class FakeInstallerRunner(
        var installedProp: String? = null,
        var failInstall: BoundedRootCommandExecutor.Result? = null,
        var rootRequired: Boolean = false,
    ) : RootCommandRunner {
        val commands = mutableListOf<String>()
        override fun execute(
            command: String,
            timeoutMillis: Long,
            maxOutputBytes: Int,
            input: ByteArray?,
        ): BoundedRootCommandExecutor.Result {
            commands += command
            if (rootRequired) {
                return BoundedRootCommandExecutor.Result(-1, "", "", false, false, "ROOT_REQUIRED")
            }
            if (command.startsWith("if [ -f ")) {
                val prop = installedProp ?: return BoundedRootCommandExecutor.Result(3, "", "", false, false, "")
                return BoundedRootCommandExecutor.Result(0, prop, "", false, false, "")
            }
            failInstall?.let { return it }
            installedProp = "id=display_core\nversion=1.0.0\nversionCode=1\n"
            return BoundedRootCommandExecutor.Result(0, "", "", false, false, "")
        }
    }

    @Test
    fun loadManifestValidatesAsset() = runBlocking {
        val repository = ModuleInstallRepository(
            runner = FakeInstallerRunner(),
            manifestLoader = { "bad".toByteArray() },
            zipLoader = { zipBytes },
            workingZipFile = tempZip(),
        )
        val loaded = repository.loadManifest()
        assertTrue(loaded is EnhanceResult.Failure)
        assertEquals("MANIFEST_INVALID", (loaded as EnhanceResult.Failure).code)
    }

    @Test
    fun probeDistinguishesNotInstalledInvalidAndInstalled() = runBlocking {
        val repoNotInstalled = ModuleInstallRepository(
            FakeInstallerRunner(installedProp = null),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        val missing = repoNotInstalled.probeInstalled(manifest)
        assertTrue(missing is EnhanceResult.Success)
        assertEquals(null, (missing as EnhanceResult.Success).value)

        val repoInvalid = ModuleInstallRepository(
            FakeInstallerRunner(installedProp = "version=only"),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        val invalid = repoInvalid.probeInstalled(manifest)
        assertEquals("MODULE_INVALID", (invalid as EnhanceResult.Failure).code)

        val repoInstalled = ModuleInstallRepository(
            FakeInstallerRunner(installedProp = "version=1.0.0\nversionCode=1"),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        val installed = repoInstalled.probeInstalled(manifest) as EnhanceResult.Success
        assertEquals(ModuleFileState.InstalledSameVersion, installed.value?.fileState)
    }

    @Test
    fun installRejectsMissingZipAndHashMismatchBeforeRoot() = runBlocking {
        val runner = FakeInstallerRunner()
        val missingRepo = ModuleInstallRepository(
            runner,
            { manifestJson.toByteArray() },
            { throw IllegalStateException("missing") },
            tempZip(),
        )
        assertEquals("ZIP_MISSING", (missingRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)
        assertTrue(runner.commands.isEmpty())

        val mismatchRepo = ModuleInstallRepository(
            runner,
            { manifestJson.toByteArray() },
            { "different".toByteArray() },
            tempZip(),
        )
        assertEquals("HASH_MISMATCH", (mismatchRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun installSuccessUpdatesAndVerifies() = runBlocking {
        val runner = FakeInstallerRunner()
        val repo = ModuleInstallRepository(
            runner,
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        val phases = mutableListOf<InstallPhase>()
        val result = repo.installOrUpdate(manifest) { phases += it }
        assertTrue(result is EnhanceResult.Success)
        assertEquals(listOf(InstallPhase.PreparingZip, InstallPhase.Installing), phases)
        assertTrue(runner.commands.any { it.contains("ksud module install") && it.contains("module.zip") })
        assertEquals("1.0.0" to 1, OperationEnhanceContract.parseModuleProp(runner.installedProp))
        assertTrue(repo.loadManifest() is EnhanceResult.Success)
    }

    @Test
    fun installMapsRootTimeoutExitAndNewerFailures() = runBlocking {
        val rootRepo = ModuleInstallRepository(
            FakeInstallerRunner(rootRequired = true),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        assertEquals("NO_ROOT", (rootRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)

        val timeoutRepo = ModuleInstallRepository(
            FakeInstallerRunner(failInstall = result(exitCode = -2, timedOut = true)),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        assertEquals("TIMEOUT", (timeoutRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)

        val exitRepo = ModuleInstallRepository(
            FakeInstallerRunner(failInstall = result(exitCode = 7)),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        assertEquals("INSTALLER_EXIT(7)", (exitRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)

        val newerRepo = ModuleInstallRepository(
            FakeInstallerRunner(installedProp = "version=9.0.0\nversionCode=9"),
            { manifestJson.toByteArray() },
            { zipBytes },
            tempZip(),
        )
        assertEquals("INSTALLED_NEWER", (newerRepo.installOrUpdate(manifest) as EnhanceResult.Failure).code)
    }
}
