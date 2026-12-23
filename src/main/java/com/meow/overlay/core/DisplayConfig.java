package com.meow.overlay.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.meow.overlay.MeowOverlay.CONFIG_DIR;

/** Persists overlay display settings (settings.json). */
public final class DisplayConfig {
    public enum Mode { FULL, WINDOW }

    private static final Pattern MODE_RE = Pattern.compile("\"mode\"\\s*:\\s*\"([^\"]+)\"");
    private static final java.nio.file.Path FILE = CONFIG_DIR.resolve("settings.json");

    private Mode mode = Mode.FULL;

    public DisplayConfig() { load(); }

    private void load() {
        if (!Files.isRegularFile(FILE)) return;
        try {
            String json = Files.readString(FILE, StandardCharsets.UTF_8);
            Matcher m = MODE_RE.matcher(json);
            if (m.find()) {
                try { mode = Mode.valueOf(m.group(1).toUpperCase()); }
                catch (IllegalArgumentException ignored) {}
            }
        } catch (IOException e) {
            System.err.println("[meow] cannot read settings: " + e.getMessage());
        }
    }

    public Mode getMode() { return mode; }

    public void setMode(Mode m) {
        if (mode == m) return;
        mode = m;
        save();
    }

    public void toggle() {
        setMode(mode == Mode.FULL ? Mode.WINDOW : Mode.FULL);
    }

    private void save() {
        try {
            Files.createDirectories(CONFIG_DIR);
            Files.writeString(FILE, "{\n  \"mode\": \"" + mode.name() + "\"\n}\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] cannot save settings: " + e.getMessage());
        }
    }
}
