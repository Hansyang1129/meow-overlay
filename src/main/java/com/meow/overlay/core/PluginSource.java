package com.meow.overlay.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.meow.overlay.MeowOverlay.BUILTIN_INDEX;
import static com.meow.overlay.MeowOverlay.BUILTIN_RESOURCE_DIR;

/** A place plugins can be loaded from. */
public interface PluginSource {
    /** @return candidate file names ending in .meow */
    List<String> list() throws IOException;

    /** @return UTF-8 source of the named plugin */
    String read(String name) throws IOException;

    /** Stable origin label for logs. */
    String label();

    /** Built-in plugins are always enabled unless globally disabled. */
    boolean builtin();

    /** Last-modified stamp for hot reload (0 = never changes). */
    default long modified(String name) { return 0L; }

    // ---- built-in (jar resources) ----
    final class Classpath implements PluginSource {
        @Override
        public List<String> list() throws IOException {
            List<String> out = new ArrayList<>();
            try (InputStream in = Classpath.class.getResourceAsStream(BUILTIN_INDEX)) {
                if (in == null) return out;
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                    String t = line.trim();
                    if (!t.isEmpty() && !t.startsWith("#") && t.endsWith(".meow")) out.add(t);
                }
            }
            return out;
        }

        @Override
        public String read(String name) throws IOException {
            try (InputStream in = Classpath.class.getResourceAsStream(BUILTIN_RESOURCE_DIR + name)) {
                if (in == null) throw new IOException("builtin resource not found: " + name);
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        @Override public String label() { return "builtin"; }
        @Override public boolean builtin() { return true; }
    }

    // ---- external (instance-root dir, can be a symlink) ----
    final class Directory implements PluginSource {
        private final Path dir;

        public Directory(Path dir) { this.dir = dir; }

        @Override
        public List<String> list() throws IOException {
            List<String> out = new ArrayList<>();
            if (!Files.isDirectory(dir)) return out;
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".meow"))
                        .forEach(p -> out.add(p.getFileName().toString()));
            }
            out.sort(String::compareTo);
            return out;
        }

        @Override
        public String read(String name) throws IOException {
            return Files.readString(dir.resolve(name), StandardCharsets.UTF_8);
        }

        @Override public String label() { return dir.toAbsolutePath().normalize().toString(); }
        @Override public boolean builtin() { return false; }

        @Override
        public long modified(String name) {
            try {
                return Files.getLastModifiedTime(dir.resolve(name)).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }
    }
}
