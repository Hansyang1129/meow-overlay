package com.meow.overlay.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.meow.overlay.MeowOverlay.PLUGIN_STATE_FILE;

/**
 * Persists plugin enable/disable state. Format is deliberately simple JSON:
 * { "disabled": ["id1", "id2"] }
 */
public final class PluginStateStore {
    private static final Pattern DISABLED_RE = Pattern.compile("\"disabled\"\\s*:\\s*\\[([^]]*)\\]");
    private static final Pattern ID_RE = Pattern.compile("\"([^\"]+)\"");

    private final Set<String> disabled = new LinkedHashSet<>();

    public PluginStateStore() { load(); }

    private void load() {
        if (!Files.isRegularFile(PLUGIN_STATE_FILE)) return;
        try {
            String json = Files.readString(PLUGIN_STATE_FILE, StandardCharsets.UTF_8);
            Matcher m = DISABLED_RE.matcher(json);
            if (m.find()) {
                Matcher ids = ID_RE.matcher(m.group(1));
                while (ids.find()) disabled.add(ids.group(1));
            }
        } catch (IOException e) {
            System.err.println("[meow] cannot read plugin state: " + e.getMessage());
        }
    }

    public boolean isDisabled(String id) { return disabled.contains(id); }

    public void setDisabled(String id, boolean value) {
        if (value) disabled.add(id); else disabled.remove(id);
        save();
    }

    public Set<String> disabled() { return Set.copyOf(disabled); }

    private void save() {
        try {
            Path parent = PLUGIN_STATE_FILE.getParent();
            if (parent != null) Files.createDirectories(parent);
            StringBuilder sb = new StringBuilder("{\n  \"disabled\": [");
            int i = 0;
            for (String id : disabled) {
                if (i++ > 0) sb.append(", ");
                sb.append('"').append(id).append('"');
            }
            sb.append("]\n}\n");
            Files.writeString(PLUGIN_STATE_FILE, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] cannot save plugin state: " + e.getMessage());
        }
    }
}
