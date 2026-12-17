package display.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Single runtime configuration derived from module.prop and payload/profile.properties. */
final class DaemonConfig {
    static final int PROTOCOL_VERSION = 1;

    final File moduleDir;
    final File runDir;
    final File logDir;
    final File socketFile;
    final File pidFile;
    final File screenshotFile;
    final String moduleVersion;
    final int moduleVersionCode;

    final String inputName;
    final int rawXMax;
    final int rawYMax;
    final int screenWidth;
    final int screenHeight;

    DaemonConfig(File moduleDir) throws IOException {
        this.moduleDir = moduleDir.getCanonicalFile();
        this.runDir = new File(this.moduleDir, "run");
        this.logDir = new File(this.moduleDir, "var/log");
        this.socketFile = new File(runDir, "daemon.sock");
        this.pidFile = new File(runDir, "daemon.pid");
        this.screenshotFile = new File(runDir, "screen.png");

        Properties moduleProps = new Properties();
        File moduleProp = new File(this.moduleDir, "module.prop");
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(moduleProp), StandardCharsets.UTF_8)) {
            moduleProps.load(reader);
        }
        moduleVersion = moduleProps.getProperty("version", "0.0.0").trim();
        int code = 0;
        try {
            code = Integer.parseInt(moduleProps.getProperty("versionCode", "0").trim());
        } catch (NumberFormatException ignored) {
        }
        moduleVersionCode = code;

        Properties profile = new Properties();
        File profileFile = new File(this.moduleDir, "payload/profile.properties");
        if (profileFile.isFile()) {
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(profileFile), StandardCharsets.UTF_8)) {
                profile.load(reader);
            }
        }
        inputName = profile.getProperty("input.name", "touchpanel").trim();
        rawXMax = parseInt(profile.getProperty("input.rawXMax"), 20224);
        rawYMax = parseInt(profile.getProperty("input.rawYMax"), 44480);
        screenWidth = parseInt(profile.getProperty("screen.width"), 1264);
        screenHeight = parseInt(profile.getProperty("screen.height"), 2780);
    }

    private static int parseInt(String raw, int fallback) {
        try {
            int value = Integer.parseInt(raw == null ? "" : raw.trim());
            return value > 0 ? value : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
