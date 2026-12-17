package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal class ModuleInstallRepository(
    private val runner: RootCommandRunner,
    private val manifestLoader: () -> ByteArray,
    private val zipLoader: (OperationEnhanceManifest) -> ByteArray,
    private val workingZipFile: File,
    private val installTimeoutMillis: Long = 20_000L,
) {
    suspend fun loadManifest(): EnhanceResult<OperationEnhanceManifest> = withContext(Dispatchers.IO) {
        val raw = runCatching { manifestLoader().toString(Charsets.UTF_8) }.getOrNull()
            ?: return@withContext EnhanceResult.Failure("MANIFEST_MISSING", "manifest asset unavailable")
        OperationEnhanceContract.parseManifest(raw)
    }

    suspend fun probeInstalled(manifest: OperationEnhanceManifest): EnhanceResult<InstalledModuleInfo?> =
        withContext(Dispatchers.IO) {
            if (!manifest.validate()) return@withContext EnhanceResult.Failure("MANIFEST_INVALID")
            val propPath = shellQuoteFixed(manifest.modulePropPath)
            val command = "if [ -f $propPath ]; then cat $propPath; else exit 3; fi"
            val result = runner.execute(command, timeoutMillis = 2_000L, maxOutputBytes = 16 * 1024)
            if (result.errorCode == "ROOT_REQUIRED") {
                return@withContext EnhanceResult.Failure("ROOT_REQUIRED")
            }
            if (!result.ok) {
                if (!result.timedOut && result.errorCode.isBlank() && result.exitCode == 3) {
                    return@withContext EnhanceResult.Success(null)
                }
                val code = when {
                    result.timedOut -> "PROBE_TIMEOUT"
                    result.errorCode.startsWith("ROOT_") -> result.errorCode
                    else -> "PROBE_FAILED"
                }
                return@withContext EnhanceResult.Failure(code, result.stderr.takeIf { it.isNotBlank() })
            }
            OperationEnhanceContract.installedInfo(manifest, result.stdout)
        }

    suspend fun installOrUpdate(
        manifest: OperationEnhanceManifest,
        onPhase: (InstallPhase) -> Unit = {},
    ): EnhanceResult<Unit> =
        withContext(Dispatchers.IO) {
            if (!manifest.validate()) return@withContext EnhanceResult.Failure("MANIFEST_INVALID")
            onPhase(InstallPhase.PreparingZip)
            val zipBytes = runCatching { zipLoader(manifest) }.getOrNull()
                ?: return@withContext EnhanceResult.Failure("ZIP_MISSING", "bundled module zip unavailable")
            if (!OperationEnhanceContract.sha256Hex(zipBytes).equals(manifest.zipSha256, ignoreCase = true)) {
                return@withContext EnhanceResult.Failure("HASH_MISMATCH", "bundled module zip hash mismatch")
            }
            val written = runCatching {
                workingZipFile.parentFile?.mkdirs()
                workingZipFile.writeBytes(zipBytes)
            }.isSuccess
            if (!written) return@withContext EnhanceResult.Failure("IO_ERROR", "cannot stage module zip")

            when (val probe = probeInstalled(manifest)) {
                is EnhanceResult.Failure -> {
                    if (probe.code == "ROOT_REQUIRED") {
                        return@withContext EnhanceResult.Failure("NO_ROOT")
                    }
                    if (probe.code != "MODULE_INVALID") {
                        return@withContext probe
                    }
                }
                is EnhanceResult.Success -> {
                    val installed = probe.value
                    if (installed != null && installed.fileState == ModuleFileState.InstalledNewer) {
                        return@withContext EnhanceResult.Failure("INSTALLED_NEWER", "installed newer version")
                    }
                }
            }

            val zipPath = shellQuoteFixed(workingZipFile.absolutePath)
            val moduleRoot = shellQuoteFixed(manifest.moduleRootPath)
            val script = """
                if [ -x /data/adb/ksu/bin/ksud ]; then
                  /data/adb/ksu/bin/ksud module install $zipPath
                elif command -v magisk >/dev/null 2>&1; then
                  magisk --install-module $zipPath
                else
                  command -v unzip >/dev/null 2>&1 || exit 43
                  rm -rf $moduleRoot && mkdir -p $moduleRoot || exit 44
                  unzip -oq $zipPath -d $moduleRoot || exit 45
                  chmod 0755 $moduleRoot/service.sh $moduleRoot/uninstall.sh || exit 46
                  chown -R 0:0 $moduleRoot || exit 47
                fi
                [ -f ${shellQuoteFixed(manifest.modulePropPath)} ] || exit 48
            """.trimIndent()
            onPhase(InstallPhase.Installing)
            val result = runner.execute(
                command = script,
                timeoutMillis = installTimeoutMillis,
                maxOutputBytes = 32 * 1024,
            )
            when {
                result.errorCode == "ROOT_REQUIRED" -> EnhanceResult.Failure("NO_ROOT")
                result.timedOut -> EnhanceResult.Failure("TIMEOUT", "module installer timed out")
                result.errorCode.startsWith("ROOT_") -> EnhanceResult.Failure("INSTALLER_UNAVAILABLE", result.errorCode)
                !result.ok -> EnhanceResult.Failure(
                    "INSTALLER_EXIT(${result.exitCode})",
                    result.stderr.takeIf { it.isNotBlank() } ?: result.stdout.takeIf { it.isNotBlank() },
                )
                else -> {
                    when (val verified = probeInstalled(manifest)) {
                        is EnhanceResult.Failure -> verified
                        is EnhanceResult.Success -> {
                            val info = verified.value
                                ?: return@withContext EnhanceResult.Failure("INSTALL_VERIFY_FAILED")
                            if (info.versionCode != manifest.versionCode) {
                                EnhanceResult.Failure("INSTALL_VERIFY_FAILED", "installed version mismatch")
                            } else {
                                EnhanceResult.Success(Unit)
                            }
                        }
                    }
                }
            }
        }
}

internal enum class InstallPhase {
    PreparingZip,
    Installing,
}
