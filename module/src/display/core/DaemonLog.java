package display.core;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Bounded rotating logger confined to the module private directory. */
final class DaemonLog {
    private static final long MAX_BYTES = 1024L * 1024L;
    private final File file;
    private final SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    DaemonLog(File file) {
        this.file = file;
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
    }

    synchronized void info(String message) {
        write("I", message);
    }

    synchronized void warn(String message) {
        write("W", message);
    }

    synchronized void error(String message, Throwable error) {
        write("E", message + (error == null ? "" : " " + error));
    }

    private void write(String level, String message) {
        try {
            rotateIfNeeded();
            String line = format.format(new Date()) + " " + level + " " + message + "\n";
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // Logging must never take the daemon down.
        }
    }

    private void rotateIfNeeded() {
        if (!file.isFile() || file.length() < MAX_BYTES) return;
        File archive1 = new File(file.getParentFile(), file.getName() + ".1");
        File archive2 = new File(file.getParentFile(), file.getName() + ".2");
        if (archive2.exists()) archive2.delete();
        if (archive1.exists()) archive1.renameTo(archive2);
        file.renameTo(archive1);
    }
}
