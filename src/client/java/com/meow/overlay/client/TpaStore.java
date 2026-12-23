package com.meow.overlay.client;

import com.meow.overlay.core.MeowContext;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects teleport-request notices in vanilla chat (e.g. "/tpa <player> has requested …")
 * and exposes an approve button in the System session. The accept command is parsed
 * from the message text itself (or a configurable fallback), so it works regardless
 * of which server-side implementation provides tpa.
 */
public final class TpaStore {
    public record Request(String player, String acceptCommand, String denyCommand, String raw) {}

    private static final Pattern PLAYER = Pattern.compile(
            "([A-Za-z0-9_]{2,16})\\s+(?:has\\s+)?(?:requested|wants|请求|想要).{0,40}(teleport|传送|tpa)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CMD = Pattern.compile("(/[a-z][a-z0-9]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TPA_HINT = Pattern.compile("tpa|tpcaccept|tpaccept|传送请求|请求传送|teleport request",
            Pattern.CASE_INSENSITIVE);

    private static final String DEFAULT_ACCEPT = "/tpaccept";
    private static final String DEFAULT_DENY = "/tpdeny";

    private static final List<Request> pending = new ArrayList<>();

    private TpaStore() {}

    /** Scan the overlay lines for the latest tpa request; keep at most one pending. */
    public static synchronized Request detect(MeowContext ctx) {
        List<com.meow.overlay.core.OverlayState.Line> lines = ctx.overlay().getLines();
        for (int i = lines.size() - 1; i >= 0; i--) {
            String text = lines.get(i).text();
            if (text == null || !TPA_HINT.matcher(text).find()) continue;
            if (text.contains(">>") || text.contains("[SYS]")) continue; // our own echoes

            String player = "?";
            Matcher pm = PLAYER.matcher(text);
            if (pm.find()) player = pm.group(1);

            String accept = DEFAULT_ACCEPT, deny = DEFAULT_DENY;
            Matcher cm = CMD.matcher(text);
            if (cm.find()) {
                String found = cm.group(1);
                String lower = found.toLowerCase();
                if (lower.contains("accept") || lower.contains("yes") || lower.equals("/tpa")) {
                    accept = found;
                }
            }
            Request r = new Request(player, accept, deny, text);
            if (pending.isEmpty() || !pending.get(0).raw().equals(r.raw())) {
                pending.clear();
                pending.add(r);
            }
            return pending.get(0);
        }
        pending.clear();
        return null;
    }

    public static synchronized void clear() { pending.clear(); }

    public static void approve(Request r, MeowContext ctx) {
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.getNetworkHandler() != null) {
            mc.getNetworkHandler().sendChatMessage(r.acceptCommand());
            ctx.overlay().addLine("[SYS] 已同意传送请求 (" + r.player() + ")", 0xFF8FD3C7);
        } else {
            ctx.overlay().addLine("[SYS] 未连接，无法同意传送", 0xFFFF6B6B);
        }
        clear();
    }

    public static void reject(Request r, MeowContext ctx) {
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.getNetworkHandler() != null) {
            mc.getNetworkHandler().sendChatMessage(r.denyCommand());
            ctx.overlay().addLine("[SYS] 已拒绝传送请求 (" + r.player() + ")", 0xFF9AA5B1);
        }
        clear();
    }
}
