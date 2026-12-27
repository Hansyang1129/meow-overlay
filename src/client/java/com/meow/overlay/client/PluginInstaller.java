package com.meow.overlay.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.meow.overlay.MeowOverlay;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs plugins declared in {@code config/meow-overlay/install.json} into {@code meow-plugins/}.
 * Runs off the main thread at startup. Existing files are never touched.
 * Newly written files are picked up by the existing hot-reload tick.
 *
 * Manifest formats (both may be mixed in the "plugins" array):
 *   "mtr-transit"                                  -> resolve via local/remote plugin index
 *   {"id":"mtr-transit","file":"mtr-transit.meow",
 *    "url":"https://.../mtr-transit.zip","sha256":"..."}   -> self-contained entry
 */
public final class PluginInstaller {
    public static final Path MANIFEST = MeowOverlay.CONFIG_DIR.resolve("install.json");
    public static final Path PLUGIN_DIR = MeowOverlay.PLUGIN_DIR;
    private static final String INDEX_BASE =
            "https://raw.githubusercontent.com/Hansyang1129/meow-overlay/main/plugin/";
    private static final String DEFAULT_MANIFEST = "{\n  \"plugins\": []\n}\n";

    private record Download(String url, String sha256) {}

    private PluginInstaller() {}

    /** Non-blocking startup sync; failures are logged and never stop the game. */
    public static void startAsync() {
        Thread t = new Thread(PluginInstaller::sync, "meow-plugin-installer");
        t.setDaemon(true);
        t.start();
    }

    public static synchronized void sync() {
        try {
            Files.createDirectories(MeowOverlay.CONFIG_DIR);
            Files.createDirectories(PLUGIN_DIR);
            if (!Files.isRegularFile(MANIFEST)) {
                Files.writeString(MANIFEST, DEFAULT_MANIFEST, StandardCharsets.UTF_8);
                System.out.println("[meow] installer: created " + MANIFEST
                        + " (add plugin ids or download entries under \"plugins\")");
                return;
            }
            JsonObject root = JsonParser.parseString(
                    Files.readString(MANIFEST, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray arr = root.has("plugins") && root.get("plugins").isJsonArray()
                    ? root.getAsJsonArray("plugins") : new JsonArray();
            for (JsonElement el : arr) {
                try {
                    install(el);
                } catch (Exception e) {
                    System.err.println("[meow] installer: " + e.getMessage());
                }
            }
            System.out.println("[meow] installer: sync done");
        } catch (Exception e) {
            System.err.println("[meow] installer failed: " + e);
        }
    }

    private static void install(JsonElement el) throws IOException {
        String id = null, file = null, url = null, sha = null;
        if (el.isJsonPrimitive()) {
            id = el.getAsString();
        } else if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            id = str(o, "id");
            file = str(o, "file");
            url = str(o, "url");
            sha = str(o, "sha256");
        }
        if (id == null || id.isBlank()) return;
        if (file == null || file.isBlank()) file = id + ".meow";
        Path target = PLUGIN_DIR.resolve(file);
        if (Files.isRegularFile(target) && Files.size(target) > 0) {
            System.out.println("[meow] installer: present " + target + ", skip");
            return;
        }
        if (url == null || url.isBlank()) {
            JsonObject idx = loadIndex(id);
            if (idx == null) {
                System.err.println("[meow] installer: no index for " + id);
                return;
            }
            Download d = fromIndex(idx);
            url = d.url();
            if (sha == null || sha.isBlank()) sha = d.sha256();
        }
        if (url == null || url.isBlank()) {
            System.err.println("[meow] installer: no download url for " + id);
            return;
        }
        System.out.println("[meow] installer: fetching " + id + " <- " + url);
        PluginSources.Result res = PluginSources.download(url, sha);
        if (!res.ok()) {
            System.err.println("[meow] installer: failed " + id + " (" + res.error() + ")");
            return;
        }
        writePayload(target, res.data());
        System.out.println("[meow] installer: installed " + target + " via " + res.source());
    }

    private static JsonObject loadIndex(String id) {
        Path local = MeowOverlay.CONFIG_DIR.resolve("plugin").resolve(id + ".json");
        if (Files.isRegularFile(local)) {
            try {
                return JsonParser.parseString(
                        Files.readString(local, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                System.err.println("[meow] installer: bad local index " + local + ": " + e.getMessage());
            }
        }
        PluginSources.Result res = PluginSources.download(INDEX_BASE + id + ".json", null);
        if (res.ok()) {
            try {
                return JsonParser.parseString(
                        new String(res.data(), StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                System.err.println("[meow] installer: bad remote index for " + id + ": " + e.getMessage());
            }
        }
        return null;
    }

    private static Download fromIndex(JsonObject idx) {
        if (idx.has("versions") && idx.get("versions").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : idx.getAsJsonObject("versions").entrySet()) {
                if (e.getValue().isJsonObject()) {
                    JsonObject v = e.getValue().getAsJsonObject();
                    String u = str(v, "url");
                    if (u != null && !u.isBlank()) return new Download(u, str(v, "sha256"));
                }
            }
        }
        return new Download(str(idx, "url"), str(idx, "sha256"));
    }

    private static String str(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return null;
        try {
            String s = o.get(key).getAsString();
            return s.isBlank() ? null : s;
        } catch (Exception e) {
            return null;
        }
    }

    /** Accepts a plain .meow payload or a zip containing meow/*.meow (or top-level *.meow). */
    private static void writePayload(Path target, byte[] data) throws IOException {
        Path parent = target.getParent();
        Files.createDirectories(parent);
        if (isZip(data)) {
            List<String> names = extractMeow(data, parent, target.getFileName().toString());
            if (names.isEmpty()) throw new IOException("archive contains no .meow files");
            if (!Files.isRegularFile(target)) {
                System.err.println("[meow] installer: expected " + target.getFileName()
                        + " in archive, wrote " + names);
            }
        } else {
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean isZip(byte[] data) {
        return data.length >= 4 && (data[0] & 0xFF) == 'P' && (data[1] & 0xFF) == 'K'
                && (data[2] & 0xFF) == 3 && (data[3] & 0xFF) == 4;
    }

    private static List<String> extractMeow(byte[] data, Path dir, String primary) throws IOException {
        List<String> written = new ArrayList<>();
        List<byte[]> blobs = new ArrayList<>();
        List<String> basenames = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName().replace('\\', '/');
                if (!n.endsWith(".meow")) continue;
                String base = Path.of(n).getFileName().toString();
                if (base.isBlank()) continue;
                blobs.add(zis.readAllBytes());
                basenames.add(base);
                zis.closeEntry();
            }
        }
        // Prefer meow/ entries if both layouts exist; single .meow always maps to primary name.
        if (blobs.isEmpty()) return written;
        boolean primaryFound = false;
        for (int i = 0; i < blobs.size(); i++) {
            String name = basenames.get(i);
            if (name.equals(primary)) primaryFound = true;
            String outName = blobs.size() == 1 ? primary : name;
            Path tmp = dir.resolve(outName + ".tmp");
            Files.write(tmp, blobs.get(i));
            Files.move(tmp, dir.resolve(outName), StandardCopyOption.REPLACE_EXISTING);
            written.add(outName);
        }
        if (!primaryFound && blobs.size() > 1) {
            Path tmp = dir.resolve(primary + ".tmp");
            Files.write(tmp, blobs.get(0));
            Files.move(tmp, dir.resolve(primary), StandardCopyOption.REPLACE_EXISTING);
            written.add(primary);
        }
        return written;
    }
}
