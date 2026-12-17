package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleDaemonClientTest {
    private val manifest = (OperationEnhanceContract.parseManifest(
        """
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
        """.trimIndent(),
    ) as EnhanceResult.Success).value

    private fun result(
        exitCode: Int = 0,
        stdout: String = "",
        timedOut: Boolean = false,
        errorCode: String = "",
        stderr: String = "",
    ) = BoundedRootCommandExecutor.Result(exitCode, stdout, stderr, timedOut, false, errorCode)

    @Test
    fun sendsProtocolLineAndParsesStatus() = runBlocking {
        var capturedCommand = ""
        var capturedInput = ""
        val runner = object : RootCommandRunner {
            override fun execute(
                command: String,
                timeoutMillis: Long,
                maxOutputBytes: Int,
                input: ByteArray?,
            ): BoundedRootCommandExecutor.Result {
                capturedCommand = command
                capturedInput = input?.toString(Charsets.UTF_8).orEmpty()
                return result(
                    stdout = """{"v":1,"id":1,"ok":true,"data":{"daemon":"running","moduleVersion":"1.0.0","protocolVersion":1,"channels":{"evdev":"ready","uiTree":"ready","screencap":"ready"},"lastError":null}}""",
                )
            }
        }
        val client = ModuleDaemonClient(manifest, runner, nextId = { 1 })
        val status = client.status(800L)
        assertEquals("/system/bin/nc -U -W 1 '/data/adb/modules/display_core/run/daemon.sock'", capturedCommand)
        assertTrue(capturedInput.contains("\"cmd\":\"status\""))
        assertTrue(capturedInput.endsWith("\n"))
        assertTrue(status is EnhanceResult.Success)
        val value = (status as EnhanceResult.Success).value
        assertTrue(value.isReadyFor(manifest))
        assertEquals("ready", value.channels.evdev)
    }

    @Test
    fun mapsTimeoutRootAndProtocolFailures() = runBlocking {
        val timeoutRunner = object : RootCommandRunner {
            override fun execute(command: String, timeoutMillis: Long, maxOutputBytes: Int, input: ByteArray?) =
                result(exitCode = -2, timedOut = true)
        }
        val timeout = ModuleDaemonClient(manifest, timeoutRunner).status()
        assertTrue(timeout is EnhanceResult.Failure)
        assertEquals("DAEMON_TIMEOUT", (timeout as EnhanceResult.Failure).code)

        val rootRunner = object : RootCommandRunner {
            override fun execute(command: String, timeoutMillis: Long, maxOutputBytes: Int, input: ByteArray?) =
                result(exitCode = -1, errorCode = "ROOT_REQUIRED")
        }
        val root = ModuleDaemonClient(manifest, rootRunner).status()
        assertEquals("ROOT_REQUIRED", (root as EnhanceResult.Failure).code)

        val malformedRunner = object : RootCommandRunner {
            override fun execute(command: String, timeoutMillis: Long, maxOutputBytes: Int, input: ByteArray?) =
                result(stdout = "not-json")
        }
        val malformed = ModuleDaemonClient(manifest, malformedRunner).status()
        assertEquals("PROTOCOL_ERROR", (malformed as EnhanceResult.Failure).code)

        val errorRunner = object : RootCommandRunner {
            override fun execute(command: String, timeoutMillis: Long, maxOutputBytes: Int, input: ByteArray?) =
                result(stdout = """{"v":1,"id":1,"ok":false,"error":{"code":"UIA_BUSY","message":"busy"}}""")
        }
        val error = ModuleDaemonClient(manifest, errorRunner).status()
        assertEquals("UIA_BUSY", (error as EnhanceResult.Failure).code)
    }

    @Test
    fun versionMismatchIsNotReady() = runBlocking {
        val runner = object : RootCommandRunner {
            override fun execute(command: String, timeoutMillis: Long, maxOutputBytes: Int, input: ByteArray?) =
                result(
                    stdout = """{"v":1,"id":1,"ok":true,"data":{"daemon":"running","moduleVersion":"0.9.0","protocolVersion":1,"channels":{"evdev":"ready","uiTree":"ready","screencap":"ready"},"lastError":null}}""",
                )
        }
        val status = ModuleDaemonClient(manifest, runner).status()
        val value = (status as EnhanceResult.Success).value
        assertEquals(false, value.isReadyFor(manifest))
    }
}
