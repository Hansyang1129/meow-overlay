package com.meow.overlay.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Local per-server chat cache. Rows carry the server sequence number, so on reconnect the overlay
 * renders cached history instantly and only asks the server for rows newer than the local cursor.
 * File: config/meow-overlay/chat-cache-<server>.dat ; line: seq F kind F session F sender F sentAt F body
 */
public final class ChatCache {
    private ChatCache() {}

    private static final char F = '\u001f';
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("meow-overlay");
    private static final Map<String, Long> LAST = new HashMap<>();   // session(lower) -> max seq
    private static final Set<String> SEEN = new HashSet<>();          // session(lower) + "|" + seq
    private static String loadedKey = null;

    private static String serverKey() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.getCurrentServerEntry() != null && mc.getCurrentServerEntry().address != null) {
            return mc.getCurrentServerEntry().address.replaceAll("[^A-Za-z0-9._-]", "_");
        }
        return "local";
    }

    private static Path file() {
        return DIR.resolve("chat-cache-" + serverKey() + ".dat");
    }

    /** First open after joining a server: replay cached rows into the overlay. */
    public static void ensureLoaded() {
        String key = serverKey();
        if (key.equals(loadedKey)) return;
        loadedKey = key;
        LAST.clear();
        SEEN.clear();
        Path f = file();
        if (!Files.isRegularFile(f)) return;
        try {
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] p = line.split(Character.toString(F), -1);
                if (p.length < 6) continue;
                long seq;
                long when;
                try {
                    seq = Long.parseLong(p[0]);
                    when = Long.parseLong(p[4]);
                } catch (NumberFormatException e) {
                    continue;
                }
                String kind = p[1];
                String session = p[2];
                String sender = p[3];
                String body = p[5];
                String sk = session.toLowerCase();
                if (!SEEN.add(sk + "|" + seq)) continue;
                LAST.merge(sk, seq, Math::max);
                MeowNetwork.renderHistoryRow(kind, session, sender, body, when);
            }
        } catch (IOException e) {
            System.err.println("[meow] cannot read chat cache: " + e.getMessage());
        }
    }

    /** Highest cached server sequence for a DM peer / group name (0 when nothing cached). */
    public static long lastSeq(String session) {
        Long v = LAST.get(session == null ? "" : session.toLowerCase());
        return v == null ? 0L : v;
    }

    /** Persist one history row (dedup by session+seq) and advance the cursor. */
    public static void append(long seq, String kind, String session, String sender, String body, long when) {
        if (seq <= 0) return;
        String sk = session == null ? "" : session.toLowerCase();
        if (!SEEN.add(sk + "|" + seq)) return;
        LAST.merge(sk, seq, Math::max);
        String line = String.join(Character.toString(F), Long.toString(seq), kind,
                session == null ? "" : session, sender == null ? "" : sender,
                Long.toString(when), body == null ? "" : body)
                .replace('\n', ' ').replace('\r', ' ');
        try {
            Files.createDirectories(DIR);
            Files.writeString(file(), line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[meow] cannot append chat cache: " + e.getMessage());
        }
    }
}
