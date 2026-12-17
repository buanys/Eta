package io.github.mangi.eta.agent.device.enhance

import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

internal interface RootCommandRunner {
    fun execute(
        command: String,
        timeoutMillis: Long = 8_000L,
        maxOutputBytes: Int = 256 * 1024,
        input: ByteArray? = null,
    ): BoundedRootCommandExecutor.Result
}

internal class ExecutorRootCommandRunner(
    private val executor: BoundedRootCommandExecutor,
) : RootCommandRunner {
    override fun execute(
        command: String,
        timeoutMillis: Long,
        maxOutputBytes: Int,
        input: ByteArray?,
    ): BoundedRootCommandExecutor.Result = executor.execute(command, timeoutMillis, maxOutputBytes, input)
}

internal fun shellQuoteFixed(value: String): String = "'" + value.replace("'", "'\\''") + "'"

internal class ModuleDaemonClient(
    private val manifest: OperationEnhanceManifest,
    private val runner: RootCommandRunner,
    private val nextId: () -> Int = { idCounter.incrementAndGet() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun status(timeoutMillis: Long = DEFAULT_STATUS_TIMEOUT_MS): EnhanceResult<ModuleDaemonStatus> =
        withContext(Dispatchers.IO) {
            when (val result = request("status", JsonObject(emptyMap()), timeoutMillis)) {
                is EnhanceResult.Failure -> result
                is EnhanceResult.Success -> parseStatus(result.value)
            }
        }

    suspend fun ping(timeoutMillis: Long = 800L): EnhanceResult<JsonObject> =
        request("ping", JsonObject(emptyMap()), timeoutMillis)

    suspend fun request(
        command: String,
        payload: JsonObject = JsonObject(emptyMap()),
        timeoutMillis: Long = DEFAULT_STATUS_TIMEOUT_MS,
    ): EnhanceResult<JsonObject> = withContext(Dispatchers.IO) {
        if (!manifest.validate()) return@withContext EnhanceResult.Failure("MANIFEST_INVALID")
        val request = buildJsonObject {
            put("v", manifest.protocolVersion)
            put("id", nextId())
            put("cmd", command)
            payload.forEach { (key, value) -> put(key, value) }
        }.toString() + "\n"
        val commandLine = "/system/bin/nc -U -W 1 ${shellQuoteFixed(manifest.socketPath)}"
        val result = runner.execute(
            command = commandLine,
            timeoutMillis = timeoutMillis.coerceAtLeast(500L),
            maxOutputBytes = 64 * 1024,
            input = request.toByteArray(Charsets.UTF_8),
        )
        mapRootFailure(result)?.let { return@withContext it }
        parseDaemonEnvelope(result.stdout)
    }

    private fun mapRootFailure(result: BoundedRootCommandExecutor.Result): EnhanceResult.Failure? {
        if (!result.ok) {
            return when {
                result.errorCode == "ROOT_REQUIRED" -> EnhanceResult.Failure("ROOT_REQUIRED")
                result.timedOut -> EnhanceResult.Failure("DAEMON_TIMEOUT")
                result.errorCode.startsWith("ROOT_") -> EnhanceResult.Failure(result.errorCode)
                result.exitCode == 1 && result.stdout.isBlank() -> EnhanceResult.Failure("DAEMON_UNAVAILABLE")
                else -> EnhanceResult.Failure("DAEMON_UNAVAILABLE")
            }
        }
        return null
    }

    private fun parseDaemonEnvelope(raw: String): EnhanceResult<JsonObject> {
        val line = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "empty daemon output")
        val root = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull()
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "response is not json object")
        val ok = root["ok"]?.jsonPrimitive?.booleanOrNull ?: false
        if (!ok) {
            val error = root["error"] as? JsonObject
            val code = error?.get("code")?.jsonPrimitive?.contentOrNull ?: "DAEMON_ERROR"
            val message = error?.get("message")?.jsonPrimitive?.contentOrNull
            return EnhanceResult.Failure(code, message)
        }
        val data = root["data"] as? JsonObject ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "missing data")
        return EnhanceResult.Success(data)
    }

    private fun parseStatus(data: JsonObject): EnhanceResult<ModuleDaemonStatus> {
        val daemon = data["daemon"]?.jsonPrimitive?.contentOrNull
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "missing daemon state")
        val moduleVersion = data["moduleVersion"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val protocolVersion = data["protocolVersion"]?.jsonPrimitive?.intOrNull ?: -1
        val channels = data["channels"] as? JsonObject
        val lastError = (data["lastError"] as? JsonPrimitive)?.contentOrNull
        return EnhanceResult.Success(
            ModuleDaemonStatus(
                daemon = daemon,
                moduleVersion = moduleVersion,
                protocolVersion = protocolVersion,
                channels = ModuleChannelStates(
                    evdev = channels?.get("evdev")?.jsonPrimitive?.contentOrNull ?: "unavailable",
                    uiTree = channels?.get("uiTree")?.jsonPrimitive?.contentOrNull ?: "unavailable",
                    screencap = channels?.get("screencap")?.jsonPrimitive?.contentOrNull ?: "unavailable",
                ),
                lastError = lastError,
            ),
        )
    }

    private companion object {
        const val DEFAULT_STATUS_TIMEOUT_MS = 800L
        val idCounter = AtomicInteger(0)
    }
}
