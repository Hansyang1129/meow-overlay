package com.meow.overlay.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.meow.overlay.MeowOverlay.OPTIONS_FILE;
import static com.meow.overlay.MeowOverlay.RESOURCEPACK_DIR;

/**
 * Loads plugins from Minecraft resource packs that are ENABLED in options.txt.
 * Enable/disable and ordering are managed by the vanilla Resource Packs screen.
 *
 * Pack layout:  <pack>.zip  or  <pack>/  containing  meow/*.meow  (+ pack.mcmeta)
 * Plugin name exposed to core:  "packName::file.meow"
 */
public final class ResourcePackSource implements PluginSource {
    private static final Pattern LIST_RE = Pattern.compile("\"?resourcePacks\"?\\s*:\\s*\\[([^]]*)\\]");
    private static final Pattern ID_RE = Pattern.compile("\"([^\"]+)\"");
    private static final String PLUGIN_DIR = "meow/";
    private static final String SEP = "::";

    @Override
    public List<String> list() throws IOException {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Path> pack : enabledPacks().entrySet()) {
            String packName = pack.getKey();
            Path path = pack.getValue();
            if (Files.isDirectory(path)) {
                Path dir = path.resolve(PLUGIN_DIR);
                if (!Files.isDirectory(dir)) continue;
                try (var s = Files.list(dir)) {
                    s.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().endsWith(".meow"))
                            .forEach(p -> out.add(packName + SEP + p.getFileName().toString()));
                }
            } else if (Files.isRegularFile(path) && path.toString().endsWith(".zip")) {
                try (ZipFile zip = new ZipFile(path.toFile())) {
                    Enumeration<? extends ZipEntry> e = zip.entries();
                    while (e.hasMoreElements()) {
                        ZipEntry ze = e.nextElement();
                        String n = ze.getName();
                        if (ze.isDirectory() || !n.startsWith(PLUGIN_DIR) || !n.endsWith(".meow")) continue;
                        String file = n.substring(PLUGIN_DIR.length());
                        if (file.contains("/")) continue; // only top level of meow/
                        out.add(packName + SEP + file);
                    }
                }
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    @Override
    public String read(String name) throws IOException {
        int sep = name.indexOf(SEP);
        if (sep < 0) throw new IOException("bad plugin name: " + name);
        String packName = name.substring(0, sep);
        String file = name.substring(sep + SEP.length());
        Path path = enabledPacks().get(packName);
        if (path == null) throw new IOException("pack not enabled: " + packName);

        if (Files.isDirectory(path)) {
            return Files.readString(path.resolve(PLUGIN_DIR).resolve(file), StandardCharsets.UTF_8);
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry ze = zip.getEntry(PLUGIN_DIR + file);
            if (ze == null) throw new IOException("entry missing: " + PLUGIN_DIR + file);
            try (InputStream in = zip.getInputStream(ze)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    @Override public String label() { return "resourcepacks"; }
    @Override public boolean builtin() { return false; }

    @Override
    public long modified(String name) {
        int sep = name.indexOf(SEP);
        if (sep < 0) return 0L;
        try {
            Path path = enabledPacks().get(name.substring(0, sep));
            if (path == null) return 0L;
            // Only the pack file's own mtime. options.txt is rewritten by vanilla on
            // every launch; hashing it here causes endless hot-reloads.
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    /** pack display name -> path, for enabled packs only. */
    private Map<String, Path> enabledPacks() throws IOException {
        Map<String, Path> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(OPTIONS_FILE)) return out;
        String opts = Files.readString(OPTIONS_FILE, StandardCharsets.UTF_8);
        Matcher list = LIST_RE.matcher(opts);
        if (!list.find()) return out;
        Matcher ids = ID_RE.matcher(list.group(1));
        while (ids.find()) {
            String raw = ids.group(1);
            if (raw.equals("vanilla") || raw.equals("fabric")) continue;
            String name = raw.startsWith("file/") ? raw.substring(5) : raw;
            Path p = RESOURCEPACK_DIR.resolve(name);
            if (Files.exists(p)) out.put(name, p);
        }
        return out;
    }
}
