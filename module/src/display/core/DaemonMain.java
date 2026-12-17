package display.core;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.system.Os;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Single daemon entry point: Unix socket protocol + capability workers. */
public final class DaemonMain {
    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final int CLIENT_READ_TIMEOUT_MS = 3000;
    private final DaemonConfig config;
    private final DaemonLog log;
    private final UiTreeEngine uiTree;
    private final EvdevTouch evdev;
    private final ScreencapEngine screencap;
    private final boolean envOk;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
    private final AtomicBoolean uiaRetryScheduled = new AtomicBoolean(false);
    private Handler mainHandler;
    private int uiaRetryAttempt = 0;
    private final ExecutorService gestures = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-gesture");
        thread.setDaemon(true);
        return thread;
    });
    private final long startedAt = System.currentTimeMillis();
    private volatile LocalUnixServer serverSocket;
    private volatile boolean stopRequested;
    private volatile String lastError;
    private Thread serverThread;

    private DaemonMain(DaemonConfig config, DaemonLog log, UiTreeEngine uiTree,
                       EvdevTouch evdev, ScreencapEngine screencap, boolean envOk) {
        this.config = config;
        this.log = log;
        this.uiTree = uiTree;
        this.evdev = evdev;
        this.screencap = screencap;
        this.envOk = envOk;
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.exit(2);
            return;
        }
        try {
            Looper.prepareMainLooper();
        } catch (Throwable ignored) {
        }

        File moduleDir = new File(args[0]);
        DaemonConfig config;
        try {
            config = new DaemonConfig(moduleDir);
        } catch (Throwable error) {
            System.err.println("config failed: " + error);
            System.exit(3);
            return;
        }
        DaemonLog log = new DaemonLog(new File(config.logDir, "daemon.log"));
        if (anotherInstanceAlive(config)) {
            log.warn("duplicate instance refused pid=" + Process.myPid());
            System.exit(0);
            return;
        }
        boolean envOk = isNonEmpty(System.getenv("ANDROID_ROOT"))
            && isNonEmpty(System.getenv("ANDROID_DATA"))
            && isNonEmpty(System.getenv("BOOTCLASSPATH"));
        if (!envOk) {
            log.warn("ENV_MISSING runtime env unavailable");
        }

        try {
            if (!config.runDir.isDirectory() && !config.runDir.mkdirs()) {
                log.warn("RUN_DIR_UNAVAILABLE " + config.runDir);
                System.exit(3);
                return;
            }
            try {
                Os.chmod(config.runDir.getAbsolutePath(), 0700);
            } catch (Throwable ignored) {
            }
            Files.write(
                config.pidFile.toPath(),
                (Process.myPid() + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            );
            try {
                Os.chmod(config.pidFile.getAbsolutePath(), 0600);
            } catch (Throwable ignored) {
            }
        } catch (Throwable error) {
            log.error("preparing run dir failed", error);
            System.exit(3);
            return;
        }

        UiTreeEngine uiTree = new UiTreeEngine(log);
        if (envOk) uiTree.connect();
        EvdevTouch evdev = new EvdevTouch(config, log);
        ScreencapEngine screencap = new ScreencapEngine(config, log);
        DaemonMain daemon = new DaemonMain(config, log, uiTree, evdev, screencap, envOk);

        daemon.mainHandler = new Handler(Looper.getMainLooper());
        try {
            daemon.startServer();
        } catch (Throwable error) {
            log.error("socket bind failed", error);
            daemon.cleanup();
            System.exit(4);
            return;
        }

        Runtime.getRuntime().addShutdownHook(new Thread(daemon::cleanup, "display-cleanup"));
        log.info("daemon started pid=" + Process.myPid() + " version=" + config.moduleVersion);
        if (envOk && !uiTree.isReady()) daemon.scheduleUiaConnect(1000L);
        try {
            Looper.loop();
        } catch (Throwable error) {
            log.error("main loop failed", error);
        }
        daemon.cleanup();
        System.exit(0);
    }

    /** Refuses to start when a live daemon already owns this module directory. */
    private static boolean anotherInstanceAlive(DaemonConfig config) {
        try {
            if (!config.pidFile.isFile()) return false;
            String raw = new String(Files.readAllBytes(config.pidFile.toPath()), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return false;
            int pid = Integer.parseInt(raw);
            if (pid == Process.myPid()) return false;
            byte[] cmdline = Files.readAllBytes(new File("/proc/" + pid + "/cmdline").toPath());
            String command = new String(cmdline, StandardCharsets.UTF_8);
            if (!command.contains("display.core.DaemonMain")) return false;
            String cwd = Os.readlink("/proc/" + pid + "/cwd");
            return cwd != null && cwd.equals(config.moduleDir.getAbsolutePath());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isNonEmpty(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private void startServer() throws IOException {
        File socket = config.socketFile;
        if (socket.exists()) socket.delete();
        try {
            LocalUnixServer created = new LocalUnixServer(socket);
            try {
                Os.chmod(socket.getAbsolutePath(), 0600);
            } catch (Throwable ignored) {
            }
            serverSocket = created;
        } catch (Exception error) {
            throw new IOException("socket bind failed: " + error, error);
        }
        serverThread = new Thread(this::acceptLoop, "display-server");
        serverThread.start();
    }

    private void acceptLoop() {
        while (running.get()) {
            LocalUnixServer.Client client;
            try {
                LocalUnixServer server = serverSocket;
                if (server == null) break;
                client = server.accept();
            } catch (Throwable error) {
                if (running.get()) log.warn("accept failed: " + error);
                continue;
            }
            try {
                int uid = client.peerUid();
                if (uid != 0) {
                    log.warn("reject client uid=" + uid);
                    continue;
                }
                handleClient(client);
            } catch (Throwable error) {
                log.warn("client failed: " + error);
            } finally {
                client.close();
            }
            if (stopRequested) break;
        }
        running.set(false);
        closeQuietly(serverSocket);
        serverSocket = null;
        if (stopRequested) {
            try {
                Thread.sleep(80L);
            } catch (InterruptedException ignored) {
            }
            cleanup();
            System.exit(0);
            return;
        }
        try {
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper != null) mainLooper.quitSafely();
        } catch (Throwable ignored) {
        }
    }

    private void handleClient(LocalUnixServer.Client client) throws Exception {
        InputStream input = client.inputStream();
        OutputStream output = client.outputStream();
        while (running.get()) {
            String line;
            try {
                line = readLineBounded(input, MAX_REQUEST_BYTES);
            } catch (IOException error) {
                writeLine(output, errorResponse(0, "BAD_REQUEST", "frame too large"));
                return;
            }
            if (line == null) return;
            line = line.trim();
            if (line.isEmpty()) continue;
            String response = handleRequest(line);
            writeLine(output, response);
            if (stopRequested) return;
        }
    }

    private static String readLineBounded(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        boolean sawAny = false;
        while (true) {
            int value = input.read();
            if (value < 0) {
                if (!sawAny) return null;
                break;
            }
            sawAny = true;
            if (value == '\n') break;
            if (buffer.size() >= maxBytes) throw new IOException("frame too large");
            buffer.write(value);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeLine(OutputStream output, String line) {
        try {
            output.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        } catch (IOException ignored) {
        }
    }

    private void scheduleUiaConnect(long delayMs) {
        if (!envOk || uiTree.isReady()) return;
        if (!uiaRetryScheduled.compareAndSet(false, true)) return;
        Handler handler = mainHandler;
        if (handler == null) {
            uiaRetryScheduled.set(false);
            return;
        }
        handler.postDelayed(() -> {
            uiaRetryScheduled.set(false);
            if (!running.get() || !envOk || uiTree.isReady()) return;
            uiTree.connect();
            if (uiTree.isReady()) {
                if ("UIA_BUSY".equals(lastError)) lastError = null;
                log.info("uia ready after retry");
                return;
            }
            uiaRetryAttempt++;
            long next = uiaRetryAttempt <= 1 ? 5000L : 30000L;
            scheduleUiaConnect(next);
        }, Math.max(200L, delayMs));
    }

    private String handleRequest(String line) {
        Object id = 0;
        try {
            JSONObject request;
            try {
                request = new JSONObject(line);
            } catch (JSONException error) {
                return errorResponse(0, "BAD_REQUEST", "malformed json");
            }
            if (request.has("id")) id = request.opt("id");
            int version = request.optInt("v", -1);
            if (version != DaemonConfig.PROTOCOL_VERSION) {
                return errorResponse(id, "BAD_REQUEST", "unsupported protocol version");
            }
            String command = request.optString("cmd", "");
            switch (command) {
                case "ping": {
                    JSONObject data = new JSONObject();
                    data.put("pong", true);
                    data.put("uptimeMs", System.currentTimeMillis() - startedAt);
                    return okResponse(id, data);
                }
                case "version": {
                    JSONObject data = new JSONObject();
                    data.put("moduleVersion", config.moduleVersion);
                    data.put("moduleVersionCode", config.moduleVersionCode);
                    data.put("protocolVersion", DaemonConfig.PROTOCOL_VERSION);
                    return okResponse(id, data);
                }
                case "status":
                    return okResponse(id, statusData());
                case "tree":
                    return handleTree(id);
                case "find":
                    return handleFind(id, request);
                case "touch":
                    return handleTouch(id, request);
                case "screencap": {
                    try {
                        String requested = request.optString("path", "").trim();
                        File target = null;
                        if (!requested.isEmpty()) {
                            if (!requested.startsWith("/") || requested.contains("..")) {
                                return errorResponse(id, "BAD_REQUEST", "invalid screenshot path");
                            }
                            target = new File(requested);
                        }
                        return okResponse(id, screencap.capture(target));
                    } catch (Throwable error) {
                        String code = "TIMEOUT".equals(screencap.lastError())
                            ? "TIMEOUT" : "SCREENSHOT_UNAVAILABLE";
                        setError(code);
                        return errorResponse(id, code, String.valueOf(error.getMessage()));
                    }
                }
                case "shutdown": {
                    stopRequested = true;
                    JSONObject data = new JSONObject();
                    data.put("stopping", true);
                    return okResponse(id, data);
                }
                default:
                    return errorResponse(id, "UNKNOWN_COMMAND", "unknown command");
            }
        } catch (Throwable error) {
            log.warn("request failed: " + error);
            try {
                return errorResponse(id, "BAD_REQUEST", String.valueOf(error.getMessage()));
            } catch (Throwable ignored) {
                return "{\"v\":1,\"id\":0,\"ok\":false,\"error\":{\"code\":\"BAD_REQUEST\",\"message\":\"request failed\"}}";
            }
        }
    }

    private JSONObject statusData() throws JSONException {
        JSONObject channels = new JSONObject();
        if (evdev.isAvailable()) channels.put("evdev", "ready");
        else channels.put("evdev", "unavailable");
        if (!envOk) channels.put("uiTree", "unavailable");
        else channels.put("uiTree", uiTree.state());
        channels.put("screencap", screencap.isAvailable() ? "ready" : "unavailable");

        JSONObject data = new JSONObject();
        data.put("daemon", "running");
        data.put("moduleVersion", config.moduleVersion);
        data.put("protocolVersion", DaemonConfig.PROTOCOL_VERSION);
        data.put("channels", channels);
        String error = effectiveError();
        if (error == null) data.put("lastError", JSONObject.NULL);
        else data.put("lastError", error);
        return data;
    }

    private String handleTree(Object id) throws JSONException {
        if (!envOk) return errorResponse(id, "ENV_MISSING", "runtime environment missing");
        if (!uiTree.isReady()) {
            String code = "UIA_BUSY".equals(uiTree.lastError()) ? "UIA_BUSY" : "UIA_ERROR";
            setError(code);
            return errorResponse(id, code, "ui tree unavailable");
        }
        try {
            return okResponse(id, uiTree.tree());
        } catch (Throwable error) {
            uiTree.invalidate();
            scheduleUiaConnect(1000L);
            String code = "UIA_BUSY".equals(uiTree.lastError()) ? "UIA_BUSY" : "UIA_ERROR";
            setError(code);
            return errorResponse(id, code, String.valueOf(error.getMessage()));
        }
    }

    private String handleFind(Object id, JSONObject request) throws JSONException {
        String query = request.optString("text", "").trim();
        if (query.isEmpty() || query.length() > 200) {
            return errorResponse(id, "BAD_REQUEST", "text required");
        }
        if (!envOk) return errorResponse(id, "ENV_MISSING", "runtime environment missing");
        if (!uiTree.isReady()) {
            String code = "UIA_BUSY".equals(uiTree.lastError()) ? "UIA_BUSY" : "UIA_ERROR";
            setError(code);
            return errorResponse(id, code, "ui tree unavailable");
        }
        try {
            return okResponse(id, uiTree.find(query));
        } catch (Throwable error) {
            uiTree.invalidate();
            scheduleUiaConnect(1000L);
            String code = "UIA_BUSY".equals(uiTree.lastError()) ? "UIA_BUSY" : "UIA_ERROR";
            setError(code);
            return errorResponse(id, code, String.valueOf(error.getMessage()));
        }
    }

    private String handleTouch(Object id, JSONObject request) throws JSONException {
        if (!evdev.isAvailable()) {
            setError("INPUT_UNAVAILABLE");
            return errorResponse(id, "INPUT_UNAVAILABLE", "touch device unavailable");
        }
        String action = request.optString("action", "");
        try {
            if ("tap".equals(action) || "longPress".equals(action) || "longpress".equals(action)) {
                double x = requireCoordinate(request, "x");
                double y = requireCoordinate(request, "y");
                if ("tap".equals(action)) {
                    gestures.submit(() -> runGesture(() -> evdev.tap(x, y)));
                } else {
                    int holdMs = request.optInt("holdMs", 600);
                    gestures.submit(() -> runGesture(() -> evdev.longPress(x, y, holdMs)));
                }
            } else if ("swipe".equals(action)) {
                double x1 = requireCoordinate(request, "x1");
                double y1 = requireCoordinate(request, "y1");
                double x2 = requireCoordinate(request, "x2");
                double y2 = requireCoordinate(request, "y2");
                int durationMs = request.optInt("durationMs", 300);
                gestures.submit(() -> runGesture(() -> evdev.swipe(x1, y1, x2, y2, durationMs)));
            } else {
                return errorResponse(id, "BAD_REQUEST", "unknown touch action");
            }
        } catch (RejectedExecutionException error) {
            return errorResponse(id, "BUSY", "gesture queue unavailable");
        } catch (IllegalArgumentException error) {
            return errorResponse(id, "BAD_REQUEST", String.valueOf(error.getMessage()));
        }
        JSONObject data = new JSONObject();
        data.put("accepted", true);
        return okResponse(id, data);
    }

    private double requireCoordinate(JSONObject request, String key) {
        if (!request.has(key)) throw new IllegalArgumentException(key + " required");
        double value = request.optDouble(key, Double.NaN);
        if (Double.isNaN(value) || value < 0
            || (key.startsWith("x") && value > config.screenWidth)
            || (key.startsWith("y") && value > config.screenHeight)) {
            throw new IllegalArgumentException("coordinate out of range: " + key);
        }
        return value;
    }

    private void runGesture(Gesture gesture) {
        try {
            gesture.run();
        } catch (Throwable error) {
            String code = "INPUT_UNAVAILABLE".equals(evdev.lastError())
                ? "INPUT_UNAVAILABLE" : "TOUCH_FAILED";
            setError(code);
            log.warn("gesture failed: " + error);
        }
    }

    private interface Gesture {
        void run() throws IOException;
    }

    private void setError(String code) {
        lastError = code;
    }

    private String effectiveError() {
        if (lastError != null) return lastError;
        if (uiTree.lastError() != null) return uiTree.lastError();
        if (evdev.lastError() != null) return evdev.lastError();
        if (screencap.lastError() != null) return screencap.lastError();
        return null;
    }

    private static String okResponse(Object id, JSONObject data) throws JSONException {
        JSONObject response = new JSONObject();
        response.put("v", DaemonConfig.PROTOCOL_VERSION);
        response.put("id", id == null ? JSONObject.NULL : id);
        response.put("ok", true);
        response.put("data", data);
        return response.toString();
    }

    private static String errorResponse(Object id, String code, String message) {
        try {
            JSONObject error = new JSONObject();
            error.put("code", code);
            error.put("message", message == null ? "" : message);
            JSONObject response = new JSONObject();
            response.put("v", DaemonConfig.PROTOCOL_VERSION);
            response.put("id", id == null ? JSONObject.NULL : id);
            response.put("ok", false);
            response.put("error", error);
            return response.toString();
        } catch (Throwable ignored) {
            return "{\"v\":1,\"id\":0,\"ok\":false,\"error\":{\"code\":\"BAD_REQUEST\",\"message\":\"encode failed\"}}";
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {
        }
    }

    private void cleanup() {
        if (!cleaned.compareAndSet(false, true)) return;
        running.set(false);
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        closeQuietly(serverSocket);
        serverSocket = null;
        gestures.shutdownNow();
        uiTree.close();
        closeQuietly(evdev);
        try {
            config.socketFile.delete();
            config.pidFile.delete();
            config.screenshotFile.delete();
        } catch (Throwable ignored) {
        }
        log.info("daemon stopped");
    }
}
