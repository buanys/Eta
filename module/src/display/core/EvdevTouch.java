package display.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * High-fidelity touch injection through the real touchscreen evdev node.
 * Protocol B frames reuse the device node, so no new virtual input device is registered.
 */
final class EvdevTouch implements AutoCloseable {
    private static final int EV_SYN = 0;
    private static final int EV_KEY = 1;
    private static final int EV_ABS = 3;
    private static final int SYN_REPORT = 0;
    private static final int BTN_TOOL_FINGER = 0x145;
    private static final int BTN_TOUCH = 0x14a;
    private static final int ABS_MT_SLOT = 0x2f;
    private static final int ABS_MT_TOUCH_MAJOR = 0x30;
    private static final int ABS_MT_TOUCH_MINOR = 0x31;
    private static final int ABS_MT_POSITION_X = 0x35;
    private static final int ABS_MT_POSITION_Y = 0x36;
    private static final int ABS_MT_TRACKING_ID = 0x39;
    private static final int ABS_MT_PRESSURE = 0x3a;

    private final DaemonConfig config;
    private final DaemonLog log;
    private final Random random = new Random();
    private final Object gestureLock = new Object();
    private volatile String eventPath;
    private int trackingId = 1;
    private volatile String lastError;

    EvdevTouch(DaemonConfig config, DaemonLog log) {
        this.config = config;
        this.log = log;
        locateDevice();
    }

    private void locateDevice() {
        File inputRoot = new File("/sys/class/input");
        File[] entries = inputRoot.listFiles();
        if (entries == null) {
            eventPath = null;
            return;
        }
        List<File> sorted = new ArrayList<>();
        for (File entry : entries) {
            if (entry.getName().startsWith("event")) sorted.add(entry);
        }
        sorted.sort((a, b) -> a.getName().compareTo(b.getName()));
        File fallback = null;
        for (File entry : sorted) {
            File nameFile = new File(entry, "device/name");
            String name = readSmallText(nameFile);
            if (name == null) continue;
            if (name.equalsIgnoreCase(config.inputName)) {
                eventPath = "/dev/input/" + entry.getName();
                return;
            }
            if (fallback == null && name.toLowerCase().contains("touch")) {
                fallback = new File("/dev/input/" + entry.getName());
            }
        }
        eventPath = fallback == null ? null : fallback.getAbsolutePath();
    }

    private static String readSmallText(File file) {
        try {
            if (!file.isFile()) return null;
            byte[] bytes = Files.readAllBytes(file.toPath());
            if (bytes.length > 256) return null;
            return new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {
            return null;
        }
    }

    boolean isAvailable() {
        String path = eventPath;
        if (path == null) return false;
        File node = new File(path);
        return node.exists() && node.canWrite();
    }

    String eventPath() {
        return eventPath;
    }

    @Override
    public void close() {
        // The device node is opened per gesture and closed in try-with-resources.
    }

    String lastError() {
        return lastError;
    }

    void clearError() {
        lastError = null;
    }

    void tap(double x, double y) throws IOException {
        synchronized (gestureLock) {
            try {
                executeTap(x, y);
            } catch (IOException | RuntimeException error) {
                lastError = "TOUCH_FAILED";
                log.warn("tap failed: " + error);
                throw error;
            }
        }
    }

    void swipe(double x0, double y0, double x1, double y1, int durationMs) throws IOException {
        synchronized (gestureLock) {
            try {
                executeSwipe(x0, y0, x1, y1, durationMs);
            } catch (IOException | RuntimeException error) {
                lastError = "TOUCH_FAILED";
                log.warn("swipe failed: " + error);
                throw error;
            }
        }
    }

    void longPress(double x, double y, int holdMs) throws IOException {
        synchronized (gestureLock) {
            try {
                executeLongPress(x, y, holdMs);
            } catch (IOException | RuntimeException error) {
                lastError = "TOUCH_FAILED";
                log.warn("longPress failed: " + error);
                throw error;
            }
        }
    }

    private FileChannel openChannel() throws IOException {
        String path = eventPath;
        if (path == null) throw new IOException("INPUT_UNAVAILABLE");
        try {
            return FileChannel.open(new File(path).toPath(), StandardOpenOption.WRITE);
        } catch (IOException error) {
            lastError = "INPUT_UNAVAILABLE";
            throw new IOException("INPUT_UNAVAILABLE", error);
        }
    }

    private int rawX(double px) {
        double value = px * (double) config.rawXMax / Math.max(1, config.screenWidth)
            + random.nextDouble() * 16.0 - 8.0;
        if (value < 0) value = 0;
        if (value > config.rawXMax) value = config.rawXMax;
        return (int) Math.round(value);
    }

    private int rawY(double py) {
        double value = py * (double) config.rawYMax / Math.max(1, config.screenHeight)
            + random.nextDouble() * 16.0 - 8.0;
        if (value < 0) value = 0;
        if (value > config.rawYMax) value = config.rawYMax;
        return (int) Math.round(value);
    }

    private int nextTrackingId() {
        trackingId = (trackingId % 65000) + 1;
        return trackingId;
    }

    private void writeFrame(FileChannel channel, int[]... events) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(24 * events.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int[] event : events) {
            buffer.putLong(0L);
            buffer.putLong(0L);
            buffer.putShort((short) event[0]);
            buffer.putShort((short) event[1]);
            buffer.putInt(event[2]);
        }
        buffer.flip();
        while (buffer.hasRemaining()) channel.write(buffer);
    }

    private void touchDown(FileChannel channel, double px, double py) throws IOException {
        writeFrame(channel,
            new int[]{EV_KEY, BTN_TOOL_FINGER, 1},
            new int[]{EV_KEY, BTN_TOUCH, 1},
            new int[]{EV_ABS, ABS_MT_SLOT, 0},
            new int[]{EV_ABS, ABS_MT_TRACKING_ID, nextTrackingId()},
            new int[]{EV_ABS, ABS_MT_POSITION_X, rawX(px)},
            new int[]{EV_ABS, ABS_MT_POSITION_Y, rawY(py)},
            new int[]{EV_ABS, ABS_MT_TOUCH_MAJOR, 3},
            new int[]{EV_ABS, ABS_MT_TOUCH_MINOR, 2},
            new int[]{EV_ABS, ABS_MT_PRESSURE, 1},
            new int[]{EV_SYN, SYN_REPORT, 0});
    }

    private void touchMove(FileChannel channel, double px, double py, int major) throws IOException {
        writeFrame(channel,
            new int[]{EV_ABS, ABS_MT_POSITION_X, rawX(px)},
            new int[]{EV_ABS, ABS_MT_POSITION_Y, rawY(py)},
            new int[]{EV_ABS, ABS_MT_TOUCH_MAJOR, major},
            new int[]{EV_ABS, ABS_MT_TOUCH_MINOR, Math.max(1, major - 2)},
            new int[]{EV_ABS, ABS_MT_PRESSURE, 1},
            new int[]{EV_SYN, SYN_REPORT, 0});
    }

    private void touchUp(FileChannel channel) throws IOException {
        writeFrame(channel,
            new int[]{EV_ABS, ABS_MT_TOUCH_MAJOR, 2},
            new int[]{EV_SYN, SYN_REPORT, 0});
        sleepUs(3000 + random.nextInt(3001));
        writeFrame(channel,
            new int[]{EV_ABS, ABS_MT_TRACKING_ID, -1},
            new int[]{EV_KEY, BTN_TOUCH, 0},
            new int[]{EV_KEY, BTN_TOOL_FINGER, 0},
            new int[]{EV_SYN, SYN_REPORT, 0});
    }

    private void frameGap() {
        sleepUs(6000 + random.nextInt(4001));
    }

    private static void sleepUs(long micros) {
        if (micros <= 0) return;
        try {
            Thread.sleep(micros / 1000L, (int) ((micros % 1000L) * 1000L));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void executeTap(double x, double y) throws IOException {
        try (FileChannel channel = openChannel()) {
            touchDown(channel, x, y);
            frameGap();
            int micro = 1 + random.nextInt(3);
            for (int i = 0; i < micro; i++) {
                double nx = x + random.nextDouble() * 3.0 - 1.5;
                double ny = y + random.nextDouble() * 3.0 - 1.5;
                touchMove(channel, nx, ny, 9 + random.nextInt(4));
                frameGap();
            }
            sleepUs(40000 + random.nextInt(70001));
            touchUp(channel);
        }
    }

    private void executeLongPress(double x, double y, int holdMs) throws IOException {
        try (FileChannel channel = openChannel()) {
            touchDown(channel, x, y);
            frameGap();
            int elapsed = 0;
            int safeHold = Math.max(400, Math.min(10000, holdMs));
            while (elapsed < safeHold) {
                double nx = x + random.nextDouble() * 5.0 - 2.5;
                double ny = y + random.nextDouble() * 5.0 - 2.5;
                touchMove(channel, nx, ny, 9 + random.nextInt(5));
                int gapMs = 15 + random.nextInt(26);
                sleepUs(gapMs * 1000L);
                elapsed += gapMs;
            }
            touchUp(channel);
        }
    }

    private void executeSwipe(double x0, double y0, double x1, double y1, int durationMs) throws IOException {
        int safeDuration = Math.max(120, Math.min(3000, durationMs));
        double dx = x1 - x0;
        double dy = y1 - y0;
        double c1x = x0 + dx * 0.30 + random.nextDouble() * 56.0 - 28.0;
        double c1y = y0 + dy * 0.30 + random.nextDouble() * 56.0 - 28.0;
        double c2x = x0 + dx * 0.70 + random.nextDouble() * 56.0 - 28.0;
        double c2y = y0 + dy * 0.70 + random.nextDouble() * 56.0 - 28.0;
        int frames = Math.max(12, Math.min(200, safeDuration / 8));
        double length = Math.sqrt(dx * dx + dy * dy);
        try (FileChannel channel = openChannel()) {
            touchDown(channel, x0, y0);
            frameGap();
            for (int i = 1; i <= frames; i++) {
                double t = (double) i / (double) frames;
                double eased = easeTrapezoid(t);
                double bx = bezier(x0, c1x, c2x, x1, eased);
                double by = bezier(y0, c1y, c2y, y1, eased);
                double jitter = random.nextDouble() * 2.4 - 1.2;
                if (length > 1.0) {
                    bx += -dy / length * jitter;
                    by += dx / length * jitter;
                }
                int major;
                if (t < 0.25) {
                    major = 3 + (int) (t / 0.25 * 9.0);
                } else {
                    major = 10 + random.nextInt(4);
                }
                touchMove(channel, bx, by, major);
                frameGap();
            }
            touchUp(channel);
        }
    }

    private static double bezier(double p0, double p1, double p2, double p3, double t) {
        double u = 1.0 - t;
        return u * u * u * p0 + 3.0 * u * u * t * p1 + 3.0 * u * t * t * p2 + t * t * t * p3;
    }

    private static double easeTrapezoid(double t) {
        final double a = 0.3;
        if (t < a) {
            return (t * t) / (2.0 * a * (1.0 - a));
        } else if (t > 1.0 - a) {
            double r = 1.0 - t;
            return 1.0 - (r * r) / (2.0 * a * (1.0 - a));
        }
        return (t - a / 2.0) / (1.0 - a);
    }
}
