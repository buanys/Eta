package io.github.mangi.eta.agent.device.enhance

import android.graphics.Bitmap
import android.os.SystemClock
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.util.Base64

internal data class SilentUiNode(
    val index: Int,
    val text: String,
    val description: String,
    val className: String,
    val packageName: String,
    val viewId: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val longClickable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val enabled: Boolean,
)

internal data class UiTreeSnapshot(
    val nodes: List<SilentUiNode>,
    val truncated: Boolean,
    val packageName: String,
)

internal data class ScreenshotRef(
    val pngBytes: ByteArray,
    val width: Int,
    val height: Int,
)

internal sealed interface SilentTouchAction {
    data class Tap(val x: Int, val y: Int) : SilentTouchAction
    data class LongPress(val x: Int, val y: Int, val durationMs: Int) : SilentTouchAction
    data class Swipe(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val durationMs: Int,
    ) : SilentTouchAction
}

internal interface SilentDeviceChannel {
    suspend fun status(): EnhanceResult<ModuleDaemonStatus>
    suspend fun tree(maxNodes: Int): EnhanceResult<UiTreeSnapshot>
    suspend fun find(text: String): EnhanceResult<List<SilentUiNode>>
    suspend fun touch(action: SilentTouchAction): EnhanceResult<Unit>
    suspend fun screencap(): EnhanceResult<ScreenshotRef>
}

internal class ModuleDaemonChannel(
    private val manifest: OperationEnhanceManifest,
    private val client: ModuleDaemonClient,
    private val runner: RootCommandRunner,
    private val screenshotTarget: (() -> java.io.File?)? = null,
) : SilentDeviceChannel {
    override suspend fun status(): EnhanceResult<ModuleDaemonStatus> = client.status()

    override suspend fun tree(maxNodes: Int): EnhanceResult<UiTreeSnapshot> {
        val result = client.request("tree", JsonObject(emptyMap()), TREE_TIMEOUT_MS)
        val data = when (result) {
            is EnhanceResult.Failure -> return result
            is EnhanceResult.Success -> result.value
        }
        val array = data["nodes"] as? JsonArray
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "tree nodes missing")
        val nodes = array.take(maxNodes.coerceAtLeast(1)).mapIndexedNotNull { index, element ->
            (element as? JsonObject)?.let { parseNode(it, index) }
        }
        val truncated = (data["truncated"]?.jsonPrimitive?.booleanOrNull ?: false) || array.size > maxNodes
        return EnhanceResult.Success(
            UiTreeSnapshot(
                nodes = nodes,
                truncated = truncated,
                packageName = nodes.firstOrNull { it.packageName.isNotBlank() }?.packageName.orEmpty(),
            ),
        )
    }

    override suspend fun find(text: String): EnhanceResult<List<SilentUiNode>> {
        val payload = buildJsonObject { put("text", text) }
        val result = client.request("find", payload, TREE_TIMEOUT_MS)
        val data = when (result) {
            is EnhanceResult.Failure -> return result
            is EnhanceResult.Success -> result.value
        }
        val array = data["matches"] as? JsonArray
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "find matches missing")
        val nodes = array.mapIndexedNotNull { index, element ->
            (element as? JsonObject)?.let { parseNode(it, index) }
        }
        return EnhanceResult.Success(nodes)
    }

    override suspend fun touch(action: SilentTouchAction): EnhanceResult<Unit> {
        val payload = when (action) {
            is SilentTouchAction.Tap -> buildJsonObject {
                put("action", "tap")
                put("x", action.x)
                put("y", action.y)
            }
            is SilentTouchAction.LongPress -> buildJsonObject {
                put("action", "longPress")
                put("x", action.x)
                put("y", action.y)
                put("holdMs", action.durationMs)
            }
            is SilentTouchAction.Swipe -> buildJsonObject {
                put("action", "swipe")
                put("x1", action.x1)
                put("y1", action.y1)
                put("x2", action.x2)
                put("y2", action.y2)
                put("durationMs", action.durationMs)
            }
        }
        return when (val result = client.request("touch", payload, TOUCH_TIMEOUT_MS)) {
            is EnhanceResult.Failure -> result
            is EnhanceResult.Success -> {
                val accepted = result.value["accepted"]?.jsonPrimitive?.booleanOrNull ?: false
                if (accepted) EnhanceResult.Success(Unit)
                else EnhanceResult.Failure("TOUCH_FAILED", "daemon did not accept gesture")
            }
        }
    }

    override suspend fun screencap(): EnhanceResult<ScreenshotRef> {
        val target = screenshotTarget?.invoke()
        val payload = if (target != null) {
            buildJsonObject { put("path", target.absolutePath) }
        } else {
            JsonObject(emptyMap())
        }
        val result = client.request("screencap", payload, SCREENCAP_TIMEOUT_MS)
        val data = when (result) {
            is EnhanceResult.Failure -> return result
            is EnhanceResult.Success -> result.value
        }
        val path = data["path"]?.jsonPrimitive?.contentOrNull
            ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "screenshot path missing")
        if (!path.startsWith("${manifest.moduleRootPath}/run/")) {
            return EnhanceResult.Failure("PROTOCOL_ERROR", "screenshot path outside module run dir")
        }
        val width = data["width"]?.jsonPrimitive?.intOrNull ?: 0
        val height = data["height"]?.jsonPrimitive?.intOrNull ?: 0
        if (target != null && target.absolutePath == path) {
            // The daemon wrote straight into the app cache, so read the file instead of
            // paying a second root shell round trip for base64.
            val bytes = runCatching { target.readBytes() }.getOrNull()
            return if (bytes != null && bytes.isNotEmpty()) {
                EnhanceResult.Success(ScreenshotRef(bytes, width, height))
            } else {
                EnhanceResult.Failure("SCREENSHOT_UNAVAILABLE", "screenshot file unreadable")
            }
        }
        val encoded = runner.execute(
            command = "/system/bin/base64 ${shellQuoteFixed(path)}",
            timeoutMillis = 3_000L,
            maxOutputBytes = 2 * 1024 * 1024,
        )
        if (!encoded.ok) {
            return EnhanceResult.Failure(
                if (encoded.timedOut) "TIMEOUT" else "SCREENSHOT_UNAVAILABLE",
                encoded.errorCode.takeIf { it.isNotBlank() },
            )
        }
        val bytes = runCatching {
            Base64.getDecoder().decode(encoded.stdout.filterNot { it.isWhitespace() })
        }.getOrNull() ?: return EnhanceResult.Failure("PROTOCOL_ERROR", "screenshot base64 invalid")
        if (bytes.isEmpty()) return EnhanceResult.Failure("SCREENSHOT_UNAVAILABLE", "empty screenshot")
        return EnhanceResult.Success(ScreenshotRef(bytes, width, height))
    }

    private fun parseNode(obj: JsonObject, index: Int): SilentUiNode? {
        val bounds = obj["bounds"] as? JsonArray ?: return null
        val values = bounds.mapNotNull { it.jsonPrimitive.intOrNull }
        if (values.size < 4) return null
        return SilentUiNode(
            index = index,
            text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            className = obj["className"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            packageName = obj["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            viewId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            left = values[0],
            top = values[1],
            right = values[2],
            bottom = values[3],
            clickable = obj["clickable"]?.jsonPrimitive?.booleanOrNull ?: false,
            longClickable = obj["longClickable"]?.jsonPrimitive?.booleanOrNull ?: false,
            scrollable = obj["scrollable"]?.jsonPrimitive?.booleanOrNull ?: false,
            focused = obj["focused"]?.jsonPrimitive?.booleanOrNull ?: false,
            enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
        )
    }

    private companion object {
        const val TREE_TIMEOUT_MS = 1_000L
        const val TOUCH_TIMEOUT_MS = 800L
        const val SCREENCAP_TIMEOUT_MS = 3_000L
    }
}

internal class AccessibilityFallbackChannel(
    private val displayId: Int = android.view.Display.DEFAULT_DISPLAY,
) : SilentDeviceChannel {
    override suspend fun status(): EnhanceResult<ModuleDaemonStatus> =
        EnhanceResult.Failure("ACCESSIBILITY_FALLBACK", "module channel is not active")

    override suspend fun tree(maxNodes: Int): EnhanceResult<UiTreeSnapshot> {
        val service = AgentAccessibilityService.current()
            ?: return EnhanceResult.Failure("ACCESSIBILITY_UNAVAILABLE", "accessibility service not connected")
        val observation = service.observeNodeSnapshot(
            maxNodes = maxNodes.coerceIn(1, 400),
            displayId = displayId,
            includeNodes = true,
        )
        val snapshot = observation.snapshot
            ?: return EnhanceResult.Failure("UIA_ERROR", observation.status.name)
        val nodes = snapshot.nodes.mapIndexed { index, node ->
            SilentUiNode(
                index = index,
                text = node.text,
                description = node.desc,
                className = node.className,
                packageName = node.packageName,
                viewId = node.viewId,
                left = node.bounds.left,
                top = node.bounds.top,
                right = node.bounds.right,
                bottom = node.bounds.bottom,
                clickable = node.clickable,
                longClickable = node.longClickable,
                scrollable = node.scrollable,
                focused = node.focused,
                enabled = node.enabled,
            )
        }
        return EnhanceResult.Success(UiTreeSnapshot(nodes, snapshot.truncated, snapshot.packageName))
    }

    override suspend fun find(text: String): EnhanceResult<List<SilentUiNode>> =
        when (val snapshot = tree(400)) {
            is EnhanceResult.Failure -> snapshot
            is EnhanceResult.Success -> EnhanceResult.Success(
                snapshot.value.nodes.filter { it.text.contains(text) || it.description.contains(text) },
            )
        }

    override suspend fun touch(action: SilentTouchAction): EnhanceResult<Unit> {
        val service = AgentAccessibilityService.current()
            ?: return EnhanceResult.Failure("ACCESSIBILITY_UNAVAILABLE", "accessibility service not connected")
        val result = when (action) {
            is SilentTouchAction.Tap -> service.gestureTap(
                action.x.toFloat(),
                action.y.toFloat(),
                displayId = displayId,
            )
            is SilentTouchAction.LongPress -> service.gestureTap(
                action.x.toFloat(),
                action.y.toFloat(),
                action.durationMs.toLong().coerceIn(300L, 3_000L),
                displayId = displayId,
            )
            is SilentTouchAction.Swipe -> service.gestureSwipe(
                action.x1.toFloat(),
                action.y1.toFloat(),
                action.x2.toFloat(),
                action.y2.toFloat(),
                action.durationMs.toLong().coerceIn(100L, 2_000L),
                displayId = displayId,
            )
        }
        return if (result.ok) {
            EnhanceResult.Success(Unit)
        } else {
            EnhanceResult.Failure(result.code.ifBlank { "ACTION_FAILED" }, result.message)
        }
    }

    override suspend fun screencap(): EnhanceResult<ScreenshotRef> {
        val service = AgentAccessibilityService.current()
            ?: return EnhanceResult.Failure("ACCESSIBILITY_UNAVAILABLE", "accessibility service not connected")
        val capture = service.captureDisplayScreenshot(displayId)
        val bitmap = capture.bitmap ?: return EnhanceResult.Failure("SCREENSHOT_UNAVAILABLE")
        return try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                return EnhanceResult.Failure("SCREENSHOT_UNAVAILABLE", "png encode failed")
            }
            EnhanceResult.Success(ScreenshotRef(out.toByteArray(), bitmap.width, bitmap.height))
        } finally {
            bitmap.recycle()
        }
    }
}

internal class UnavailableChannel(private val code: String) : SilentDeviceChannel {
    override suspend fun status(): EnhanceResult<ModuleDaemonStatus> = EnhanceResult.Failure(code)

    override suspend fun tree(maxNodes: Int): EnhanceResult<UiTreeSnapshot> = EnhanceResult.Failure(code)

    override suspend fun find(text: String): EnhanceResult<List<SilentUiNode>> = EnhanceResult.Failure(code)

    override suspend fun touch(action: SilentTouchAction): EnhanceResult<Unit> = EnhanceResult.Failure(code)

    override suspend fun screencap(): EnhanceResult<ScreenshotRef> = EnhanceResult.Failure(code)
}
