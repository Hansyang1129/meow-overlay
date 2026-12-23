package com.meow.overlay;

import java.nio.file.Path;

public final class MeowOverlay {
    public static final String MOD_ID = "meow-overlay";

    /** Mod config (settings, plugin enable/disable state). */
    public static final Path CONFIG_DIR = Path.of("config", MOD_ID);
    public static final Path PLUGIN_STATE_FILE = CONFIG_DIR.resolve("plugins.json");

    /** Vanilla resource pack root (plugins live in enabled packs' meow/ folder). */
    public static final Path RESOURCEPACK_DIR = Path.of("resourcepacks");
    public static final Path OPTIONS_FILE = Path.of("options.txt");

    /**
     * Legacy external plugin root (kept for server-side / fallback use).
     * Can be a symlink pointing to a shared plugin library across instances.
     */
    public static final Path PLUGIN_DIR = Path.of("meow-plugins");

    /** Built-in plugins packed inside the jar. */
    public static final String BUILTIN_RESOURCE_DIR = "/assets/meow-overlay/builtin/";
    public static final String BUILTIN_INDEX = BUILTIN_RESOURCE_DIR + "index.txt";

    private MeowOverlay() {}
}
