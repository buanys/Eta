package display.core;

import android.graphics.Rect;
import android.os.HandlerThread;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Resident UiAutomation reader. Connects with FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
 * so other accessibility services stay visible to target apps.
 */
final class UiTreeEngine {
    private static final int MAX_TREE_NODES = 400;
    private static final int MAX_FIND_MATCHES = 20;
    private static final int MAX_DEPTH = 60;

    private final DaemonLog log;
    private Object automation;
    private Method getRoot;
    private HandlerThread handlerThread;
    private volatile boolean ready;
    private volatile String lastError;

    UiTreeEngine(DaemonLog log) {
        this.log = log;
    }

    boolean isReady() {
        return ready;
    }

    String state() {
        if (ready) return "ready";
        if ("UIA_BUSY".equals(lastError)) return "busy";
        return "unavailable";
    }

    String lastError() {
        return lastError;
    }

    synchronized void connect() {
        if (ready) return;
        try {
            handlerThread = new HandlerThread("display-ui");
            handlerThread.start();
            Looper looper = handlerThread.getLooper();

            Class<?> connectionClass = Class.forName("android.app.UiAutomationConnection");
            Constructor<?> connectionCtor = connectionClass.getDeclaredConstructor();
            connectionCtor.setAccessible(true);
            Object connection = connectionCtor.newInstance();

            Class<?> automationClass = Class.forName("android.app.UiAutomation");
            Class<?> iConnectionClass = Class.forName("android.app.IUiAutomationConnection");
            Constructor<?> automationCtor = automationClass.getConstructor(Looper.class, iConnectionClass);
            automationCtor.setAccessible(true);
            automation = automationCtor.newInstance(looper, connection);

            Field flagField = automationClass.getField("FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES");
            int flag = flagField.getInt(null);
            Method connect = automationClass.getMethod("connect", int.class);
            connect.setAccessible(true);
            connect.invoke(automation, flag);

            getRoot = automationClass.getMethod("getRootInActiveWindow");
            getRoot.setAccessible(true);
            ready = true;
            lastError = null;
            log.info("uia connected flag=" + flag);
        } catch (Throwable error) {
            ready = false;
            lastError = "UIA_BUSY";
            log.warn("uia connect failed: " + describe(error));
            try {
                if (automation != null) {
                    Method disconnect = automation.getClass().getMethod("disconnect");
                    disconnect.setAccessible(true);
                    disconnect.invoke(automation);
                }
            } catch (Throwable ignored) {
            }
            try {
                if (handlerThread != null) handlerThread.quitSafely();
            } catch (Throwable ignored) {
            }
            automation = null;
            getRoot = null;
            handlerThread = null;
        }
    }

    synchronized void invalidate() {
        ready = false;
        lastError = "UIA_ERROR";
        try {
            if (automation != null) {
                Method disconnect = automation.getClass().getMethod("disconnect");
                disconnect.setAccessible(true);
                disconnect.invoke(automation);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (handlerThread != null) handlerThread.quitSafely();
        } catch (Throwable ignored) {
        }
        automation = null;
        getRoot = null;
        handlerThread = null;
    }

    private static String describe(Throwable error) {
        Throwable current = error;
        StringBuilder text = new StringBuilder();
        int depth = 0;
        while (current != null && depth < 4) {
            if (depth > 0) text.append(" <- ");
            text.append(current.getClass().getSimpleName()).append(": ").append(current.getMessage());
            current = current.getCause();
            depth++;
        }
        return text.toString();
    }

    synchronized JSONObject tree() throws Exception {
        if (!ready) throw new IllegalStateException(lastError == null ? "UIA_ERROR" : lastError);
        Object root = getRoot.invoke(automation);
        if (root == null) throw new IllegalStateException("UIA_ERROR");
        JSONArray nodes = new JSONArray();
        boolean[] truncated = new boolean[]{false};
        int[] count = new int[]{0};
        walk(root, nodes, 0, count, truncated, MAX_TREE_NODES, null);
        JSONObject data = new JSONObject();
        data.put("nodes", nodes);
        data.put("truncated", truncated[0]);
        return data;
    }

    synchronized JSONObject find(String query) throws Exception {
        if (!ready) throw new IllegalStateException(lastError == null ? "UIA_ERROR" : lastError);
        Object root = getRoot.invoke(automation);
        if (root == null) throw new IllegalStateException("UIA_ERROR");
        JSONArray matches = new JSONArray();
        boolean[] truncated = new boolean[]{false};
        int[] count = new int[]{0};
        walk(root, matches, 0, count, truncated, MAX_FIND_MATCHES, query);
        JSONObject data = new JSONObject();
        data.put("matches", matches);
        data.put("truncated", truncated[0]);
        return data;
    }

    private void walk(Object node, JSONArray out, int depth, int[] count, boolean[] truncated,
                      int limit, String query) {
        if (node == null || depth > MAX_DEPTH) return;
        if (count[0] >= limit) {
            truncated[0] = true;
            return;
        }
        try {
            Class<?> cls = node.getClass();
            String text = text(cls.getMethod("getText").invoke(node));
            String desc = text(cls.getMethod("getContentDescription").invoke(node));
            boolean matched = true;
            if (query != null) {
                matched = (!text.isEmpty() && text.contains(query)) || (!desc.isEmpty() && desc.contains(query));
            }
            if (matched) {
                out.put(nodeJson(node, cls, text, desc));
                count[0]++;
            }
            int childCount = (Integer) cls.getMethod("getChildCount").invoke(node);
            Method getChild = cls.getMethod("getChild", int.class);
            for (int i = 0; i < childCount; i++) {
                if (count[0] >= limit) {
                    truncated[0] = true;
                    return;
                }
                walk(getChild.invoke(node, i), out, depth + 1, count, truncated, limit, query);
            }
        } catch (Throwable ignored) {
        }
    }

    private JSONObject nodeJson(Object node, Class<?> cls, String text, String desc) throws Exception {
        String viewId = text(cls.getMethod("getViewIdResourceName").invoke(node));
        String className = text(cls.getMethod("getClassName").invoke(node));
        String packageName = text(cls.getMethod("getPackageName").invoke(node));
        boolean clickable = Boolean.TRUE.equals(cls.getMethod("isClickable").invoke(node));
        boolean longClickable = Boolean.TRUE.equals(cls.getMethod("isLongClickable").invoke(node));
        boolean scrollable = Boolean.TRUE.equals(cls.getMethod("isScrollable").invoke(node));
        boolean focused = Boolean.TRUE.equals(cls.getMethod("isFocused").invoke(node));
        boolean enabled = Boolean.TRUE.equals(cls.getMethod("isEnabled").invoke(node));

        Rect rect = new Rect();
        try {
            cls.getMethod("getBoundsInScreen", Rect.class).invoke(node, rect);
        } catch (Throwable ignored) {
        }
        JSONArray bounds = new JSONArray();
        bounds.put(rect.left).put(rect.top).put(rect.right).put(rect.bottom);

        JSONObject item = new JSONObject();
        item.put("id", viewId);
        item.put("text", text);
        item.put("description", desc);
        item.put("className", className);
        item.put("packageName", packageName);
        item.put("bounds", bounds);
        item.put("clickable", clickable);
        item.put("longClickable", longClickable);
        item.put("scrollable", scrollable);
        item.put("focused", focused);
        item.put("enabled", enabled);
        return item;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    synchronized void close() {
        ready = false;
        try {
            if (automation != null) {
                Method disconnect = automation.getClass().getMethod("disconnect");
                disconnect.setAccessible(true);
                disconnect.invoke(automation);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (handlerThread != null) handlerThread.quitSafely();
        } catch (Throwable ignored) {
        }
        automation = null;
        getRoot = null;
    }
}
