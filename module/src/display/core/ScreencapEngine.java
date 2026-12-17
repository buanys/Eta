package display.core;

import android.system.Os;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

/** Root screencap worker writing only into the module private run directory. */
final class ScreencapEngine {
    private static final long TIMEOUT_MS = 3000L;
    private final DaemonConfig config;
    private final DaemonLog log;
    private volatile String lastError;

    ScreencapEngine(DaemonConfig config, DaemonLog log) {
        this.config = config;
        this.log = log;
    }

    boolean isAvailable() {
        File bin = new File("/system/bin/screencap");
        return bin.exists() && bin.canExecute();
    }

    String lastError() {
        return lastError;
    }

    JSONObject capture(File requestedTarget) throws Exception {
        File target = requestedTarget != null ? requestedTarget : config.screenshotFile;
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            lastError = "SCREENSHOT_UNAVAILABLE";
            throw new IOException("screenshot target dir missing");
        }
        File temp = new File(parent != null ? parent : config.runDir,
            target.getName() + ".tmp");
        if (temp.exists()) temp.delete();
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/screencap", "-p", temp.getAbsolutePath())
                .redirectErrorStream(true)
                .start();
            boolean finished = process.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                lastError = "TIMEOUT";
                throw new IOException("screencap timeout");
            }
            int exit = process.exitValue();
            if (exit != 0 || !temp.isFile() || temp.length() == 0L) {
                lastError = "SCREENSHOT_UNAVAILABLE";
                throw new IOException("screencap exit=" + exit);
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            try {
                // 0644 so the app uid can read its own cache file without another root round trip.
                Os.chmod(target.getAbsolutePath(), requestedTarget != null ? 0644 : 0600);
            } catch (Throwable ignored) {
            }
            int[] size = readPngSize(target);
            JSONObject data = new JSONObject();
            data.put("path", target.getAbsolutePath());
            data.put("bytes", target.length());
            data.put("width", size[0] > 0 ? size[0] : config.screenWidth);
            data.put("height", size[1] > 0 ? size[1] : config.screenHeight);
            lastError = null;
            return data;
        } catch (IOException error) {
            if (lastError == null) lastError = "SCREENSHOT_UNAVAILABLE";
            log.warn("screencap failed: " + error);
            throw error;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            if (temp.exists()) temp.delete();
        }
    }

    private static int[] readPngSize(File file) {
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            byte[] header = new byte[24];
            if (in.read(header) != header.length) return new int[]{0, 0};
            if ((header[0] & 0xff) != 0x89 || header[1] != 'P' || header[2] != 'N' || header[3] != 'G') {
                return new int[]{0, 0};
            }
            int width = ((header[16] & 0xff) << 24) | ((header[17] & 0xff) << 16)
                | ((header[18] & 0xff) << 8) | (header[19] & 0xff);
            int height = ((header[20] & 0xff) << 24) | ((header[21] & 0xff) << 16)
                | ((header[22] & 0xff) << 8) | (header[23] & 0xff);
            return new int[]{width, height};
        } catch (Throwable ignored) {
            return new int[]{0, 0};
        }
    }
}
