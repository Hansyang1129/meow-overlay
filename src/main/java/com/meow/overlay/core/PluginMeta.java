package com.meow.overlay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Plugin manifest parsed from front-matter comments at the top of a .meow file:
 *
 * <pre>
 * // @id better-chat
 * // @name Better Chat
 * // @version 1.0.0
 * // @env both            (client | server | both)
 * // @depends core, chat  (comma-separated plugin ids)
 * // @priority 100        (higher loads first, tie-break only)
 * </pre>
 *
 * Missing fields fall back to safe defaults (id = filename).
 */
public final class PluginMeta {
    public enum Env { CLIENT, SERVER, BOTH;

        public boolean matches(Env runtime) {
            return this == BOTH || this == runtime;
        }
    }

    private final String id;
    private final String name;
    private final String version;
    private final Env env;
    private final List<String> depends;
    private final int priority;

    public PluginMeta(String id, String name, String version, Env env, List<String> depends, int priority) {
        this.id = id;
        this.name = name;
        this.version = version;
        this.env = env;
        this.depends = List.copyOf(depends);
        this.priority = priority;
    }

    public String id() { return id; }
    public String name() { return name; }
    public String version() { return version; }
    public Env env() { return env; }
    public List<String> depends() { return depends; }
    public int priority() { return priority; }

    public static PluginMeta parse(String source, String fallbackId) {
        String id = fallbackId;
        String name = fallbackId;
        String version = "0.0.0";
        Env env = Env.BOTH;
        List<String> depends = new ArrayList<>();
        int priority = 0;

        for (String raw : source.split("\\R")) {
            String line = raw.trim();
            if (!line.startsWith("//")) {
                if (line.isEmpty()) continue;
                else break; // front-matter ends at first non-comment code line
            }
            String tag = line.substring(2).trim();
            if (!tag.startsWith("@")) continue;
            int sp = tag.indexOf(' ');
            String key = (sp < 0 ? tag : tag.substring(0, sp)).toLowerCase(Locale.ROOT);
            String val = (sp < 0 ? "" : tag.substring(sp + 1).trim());
            switch (key) {
                case "@id" -> { if (!val.isEmpty()) id = val; }
                case "@name" -> { if (!val.isEmpty()) name = val; }
                case "@version" -> { if (!val.isEmpty()) version = val; }
                case "@env" -> {
                    try { env = Env.valueOf(val.toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException ignored) { env = Env.BOTH; }
                }
                case "@depends" -> {
                    for (String d : val.split(",")) {
                        String t = d.trim();
                        if (!t.isEmpty()) depends.add(t);
                    }
                }
                case "@priority" -> {
                    try { priority = Integer.parseInt(val); }
                    catch (NumberFormatException ignored) {}
                }
                default -> { /* unknown tag: ignore */ }
            }
        }
        return new PluginMeta(id, name, version, env, depends, priority);
    }
}
