package com.meow.overlay.server;

import com.meow.overlay.MeowOverlay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Server-side forum permission setting.
 * File: config/meow-overlay/forum-permission.dat — "all" (everyone) or "op" (operators only).
 * Default: "all". Edit the file and restart the server (or rejoin) to apply.
 */
public final class ForumConfig {
    private static final Path FILE = MeowOverlay.CONFIG_DIR.resolve("forum-permission.dat");
    private static final Path CATS = MeowOverlay.CONFIG_DIR.resolve("forum-categories.dat");

    /** Default categories: "中文|English" per line. */
    private static final String DEFAULT_CATS =
            "综合|General\n攻略|Guide\n交易|Trade\n闲聊|Chat\n建议|Suggestion\n";

    private ForumConfig() {}

    /** Raw category lines "中文|English", one per line. */
    public static String categoriesRaw() {
        if (!Files.isRegularFile(CATS)) {
            try {
                Files.createDirectories(CATS.getParent());
                Files.writeString(CATS, DEFAULT_CATS, StandardCharsets.UTF_8);
            } catch (IOException ignored) {}
            return DEFAULT_CATS.trim();
        }
        try {
            return Files.readString(CATS, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return DEFAULT_CATS.trim();
        }
    }

    public static boolean opOnly() {
        if (!Files.isRegularFile(FILE)) return false;
        try {
            String v = Files.readString(FILE, StandardCharsets.UTF_8).trim().toLowerCase();
            return "op".equals(v) || "ops".equals(v) || "true".equals(v);
        } catch (IOException e) {
            return false;
        }
    }

    public static String mode() { return opOnly() ? "op" : "all"; }

    public static void setOpOnly(boolean opOnly) {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, opOnly ? "op\n" : "all\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] forum permission save failed: " + e.getMessage());
        }
    }
}
