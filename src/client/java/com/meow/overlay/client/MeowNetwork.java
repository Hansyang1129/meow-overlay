package com.meow.overlay.client;

import com.meow.overlay.core.ChatProtocol;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Client network: register S2C receiver, expose C2S sender, cache rosters for the UI. */
public final class MeowNetwork {
    private MeowNetwork() {}

    /** Cached roster, read by OverlayScreen. */
    private static volatile List<String> online = List.of();
    private static volatile List<String> offline = List.of();
    private static volatile List<String> groups = List.of();
    /** Groups the local player created (owner) — from group_list extra, includes private groups. */
    private static volatile java.util.Set<String> ownedGroups = java.util.Set.of();
    private static volatile java.util.Map<String, List<String>> groupMembers = java.util.Map.of();
    private static volatile java.util.Map<String, List<String>> groupOnline = java.util.Map.of();
    /** directory entries "name:type" */
    private static volatile List<String> groupDirectory = List.of();
    /** pending join requests: "applicant|group" */
    private static volatile List<String> pendingApplies = List.of();
    private static volatile int unread = 0;
    /** Forum posting permission from the server: true = everyone, false = OP only. */
    private static volatile boolean forumCanPost = true;
    /** Bilingual categories from server: "中文|English". */
    private static volatile List<String> forumCats = List.of();

    public static List<String> online() { return online; }
    public static List<String> offline() { return offline; }
    public static List<String> groups() { return groups; }
    public static boolean isGroupOwner(String group) { return ownedGroups.contains(group); }

    /** Group visibility type (public/restricted/private) from the directory, or "public" fallback. */
    public static String groupType(String group) {
        for (String e : groupDirectory) {
            String[] p = e.split(":", -1);
            if (p.length >= 2 && p[0].equals(group)) return p[1];
        }
        return "public";
    }
    /** Members of one specific group — keyed by group name to avoid cross-group bleed. */
    public static List<String> groupMembers(String group) {
        List<String> m = groupMembers.get(group);
        return m == null ? List.of() : m;
    }
    public static List<String> groupOnline(String group) {
        List<String> m = groupOnline.get(group);
        return m == null ? List.of() : m;
    }
    public static List<String> groupDirectory() { return groupDirectory; }
    public static List<String> pendingApplies() { return pendingApplies; }
    public static int unread() { return unread; }
    public static boolean forumCanPost() { return forumCanPost; }
    public static List<String> forumCats() { return forumCats; }

    /** Server-configured category names (Chinese keys). */
    public static List<String> forumCategoryNames() {
        List<String> out = new ArrayList<>();
        for (String c : forumCats) {
            String[] p = c.split("\\|", -1);
            if (p.length > 0 && !p[0].isEmpty()) out.add(p[0]);
        }
        return out.isEmpty() ? List.of("综合", "攻略", "交易", "闲聊", "建议") : out;
    }

    /** Bilingual label "中文 / English" for a category key. */
    public static String forumCategoryLabel(String zh) {
        for (String c : forumCats) {
            String[] p = c.split("\\|", -1);
            if (p.length > 0 && p[0].equals(zh)) {
                return p.length > 1 && !p[1].isEmpty() ? p[0] + " / " + p[1] : p[0];
            }
        }
        return zh;
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(
                new Identifier(ChatProtocol.CH_S2C),
                (client, handler, buf, response) -> {
                    ChatProtocol.Deliver d = ChatProtocol.decodeDeliver(buf.readString());
                    client.execute(() -> handle(d, client));
                });
    }

    private static void handle(ChatProtocol.Deliver d, net.minecraft.client.MinecraftClient client) {
        String kind = d.kind() == null ? "" : d.kind();

        switch (kind) {
            case ChatProtocol.K_PLAYER_LIST -> {
                online = sorted(d.from());
                offline = sorted(d.text());
            }
            case ChatProtocol.K_GROUP_LIST -> {
                groups = sorted(d.from());
                // extra = owner list aligned with from (names)
                String[] names = ChatProtocol.splitList(d.from());
                String[] owners = ChatProtocol.splitList(d.extra());
                java.util.Set<String> mine = new java.util.LinkedHashSet<>();
                String me = client.player == null ? "" : client.player.getName().getString();
                for (int i = 0; i < names.length && i < owners.length; i++) {
                    // owner == me -> I created this group -> store the GROUP NAME.
                    if (!names[i].isEmpty() && owners[i].equalsIgnoreCase(me)) mine.add(names[i]);
                }
                ownedGroups = java.util.Set.copyOf(mine);
            }
            case ChatProtocol.K_GROUP_MSG -> {
                // extra = group RS msgId RS readCount RS memberCount
                String[] p = ChatProtocol.splitList(d.extra());
                if (p.length >= 4) {
                    ChatOutbox.noteGroupRead(p[1], p[2] + "/" + p[3]);
                }
                groupNotice(client);
            }
            case ChatProtocol.K_GROUP_READ_ACK -> {
                // from = group, text = msgId, extra = "read/total"
                ChatOutbox.noteGroupRead(d.text(), d.extra());
            }
            case ChatProtocol.K_GROUP_MEMBERS -> {
                // d.from() = group name (server sends it in the from slot).
                String g = d.from();
                java.util.Map<String, List<String>> m = new java.util.LinkedHashMap<>(groupMembers);
                m.put(g, sorted(d.text()));
                groupMembers = java.util.Map.copyOf(m);
                java.util.Map<String, List<String>> o = new java.util.LinkedHashMap<>(groupOnline);
                o.put(g, sorted(d.extra()));
                groupOnline = java.util.Map.copyOf(o);
            }
            case ChatProtocol.K_GROUP_MAIL -> {
                groupNotice(client);
            }
            case ChatProtocol.K_GROUP_DIRECTORY -> {
                groupDirectory = sorted(d.from());
            }
            case ChatProtocol.K_GROUP_APPLY_NOTICE -> {
                String k = d.from() + "|" + d.text();
                List<String> next = new java.util.ArrayList<>(pendingApplies);
                if (!next.contains(k)) next.add(k);
                pendingApplies = List.copyOf(next);
                notice(client, "\u6709\u65b0\u7684\u5165\u7fa4\u7533\u8bf7\u3002"); // 有新的入群申请。
            }
            case ChatProtocol.K_GROUP_DECIDE_RESULT -> {
                String res = "yes".equals(d.text()) ? "\u5df2\u540c\u610f\u4f60\u5165\u7fa4 " : "\u7533\u8bf7\u88ab\u62d2\u7edd: ";
                notice(client, res + d.from());
            }
            case ChatProtocol.K_UNREAD -> {
                try { unread = Integer.parseInt(d.text()); } catch (NumberFormatException ignored) {}
                // Vanilla chat box gets ONLY the notice, never the message body.
                notice(client, "\u60a8\u6709\u6d88\u606f\u672a\u8bfb\u3002");
            }
            case ChatProtocol.K_DM_ECHO -> {
                // from = recipient, text = body -> delivered (已发送)
                ChatOutbox.markSent(d.from(), d.text());
            }
            case ChatProtocol.K_DM, ChatProtocol.K_GROUP, ChatProtocol.K_MAIL_DELIVER -> {
                // Body goes only to the overlay via the event bus. Vanilla box: notice only.
                notice(client, "\u60a8\u6709\u65b0\u7684\u6d88\u606f\u3002");
            }
            case ChatProtocol.K_HISTORY -> {
                // Render inside the kernel: deduplicates against live/online mail lines and
                // preserves the true sender direction (plugins only see live chat:deliver).
                handleHistory(d, client);
                return;
            }
            case ChatProtocol.K_FORUM_CLEAR -> {
                ForumData.clearLocal();
            }
            case ChatProtocol.K_FORUM_CONFIG -> {
                forumCanPost = !"op".equalsIgnoreCase(d.from());
            }
            case ChatProtocol.K_FORUM_CATS -> {
                forumCats = List.of(ChatProtocol.splitList(d.from()));
            }
            case ChatProtocol.K_FORUM_POST_SYNC -> {
                String[] p = ChatProtocol.splitList(d.extra());
                if (p.length >= 3) {
                    long at = p.length > 3 ? parseLong(p[3]) : System.currentTimeMillis();
                    String id = p.length > 4 ? p[4] : ("p" + at + "-" + d.from());
                    ForumData.Status st = "PENDING".equals(p[2])
                            ? ForumData.Status.PENDING : ForumData.Status.APPROVED;
                    ForumData.addSyncedPost(id, p[0], p[1], d.from(), d.text(), st, at);
                }
            }
            case ChatProtocol.K_FORUM_COMMENT_SYNC -> {
                String[] p = ChatProtocol.splitList(d.extra());
                if (p.length >= 2) {
                    long at = p.length > 2 ? parseLong(p[2]) : System.currentTimeMillis();
                    ForumData.addSyncedComment(p[0], d.from(), d.text(), p[1], at);
                }
            }
            case ChatProtocol.K_FORUM_STATUS_SYNC -> {
                try {
                    ForumData.setStatusSynced(d.from(), ForumData.Status.valueOf(d.text()));
                } catch (IllegalArgumentException ignored) {}
            }
            case ChatProtocol.K_FORUM_POST_ACK -> {
                if (!"yes".equals(d.text())) forumNotice(d.extra());
            }
            case ChatProtocol.K_READ_ACK -> {
                // from = reader, text = body -> mark READ
                ChatOutbox.markRead(d.from(), d.text());
            }
            case ChatProtocol.K_SYSTEM -> {
                String body = d.text() == null ? "" : d.text();
                if (body.startsWith("\u7559\u8a00\u5df2\u4fdd\u5b58")) { // 留言已保存
                    // Server puts the recipient in extra; never parse it out of the text.
                    String target = d.extra();
                    if (target != null && !target.isEmpty()) {
                        ChatOutbox.markLatest(target, ChatOutbox.Status.UNREAD);
                    }
                }
            }
            default -> { /* meta stays overlay-only */ }
        }

        // Always forward to plugins (better-chat renders the body on the overlay).
        MeowOverlayClient.EVENTS.emit("chat:deliver", d.kind(), d.from(), d.text(), d.extra());
    }

    private static void handleHistory(ChatProtocol.Deliver d, net.minecraft.client.MinecraftClient client) {
        String[] p = ChatProtocol.splitList(d.extra());
        String origKind = p.length > 0 ? p[0] : ChatProtocol.K_GROUP;
        String scope = p.length > 1 ? p[1] : "";
        long when = System.currentTimeMillis();
        if (p.length > 2) {
            try { when = Long.parseLong(p[2]); } catch (NumberFormatException ignored) {}
        }
        long seq = 0L;
        if (p.length > 3) {
            try { seq = Long.parseLong(p[3]); } catch (NumberFormatException ignored) {}
        }
        String body = d.text() == null ? "" : d.text();
        String sender = d.from() == null ? "" : d.from();
        renderHistoryRow(origKind, scope, sender, body, when);
        // Persist locally so the next launch renders instantly and the server only sends newer rows.
        ChatCache.append(seq, origKind, scope, sender, body, when);
    }

    /** Render one history row on the overlay (deduplicated against what is already shown). */
    static void renderHistoryRow(String origKind, String scope, String sender, String body, long when) {
        var client = net.minecraft.client.MinecraftClient.getInstance();
        String me = client.player == null ? "" : client.player.getName().getString();
        String lineBody;
        int color;
        String dupAlt = null;
        if (ChatProtocol.K_DM.equals(origKind)) {
            color = 0xFF7FD1C1;
            if (sender.equalsIgnoreCase(me)) {
                String peer = scope.isEmpty() ? sender : scope;
                lineBody = "[DM -> " + peer + "] " + body;
            } else {
                lineBody = "[DM " + sender + "] " + body;
                dupAlt = "[留言 " + sender + "] " + body; // already delivered as offline mail
            }
        } else if (ChatProtocol.K_GROUP_SYS.equals(origKind)) {
            color = 0xFF9AA5B1;
            lineBody = "[GS|" + scope + "] " + body;
        } else {
            color = 0xFFFFD479;
            lineBody = "[G|" + scope + "|" + sender + "] " + body;
        }
        if (hasOverlayLine(lineBody) || (dupAlt != null && hasOverlayLine(dupAlt))) return;
        String stamp = "[" + new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date(when)) + "] ";
        MeowOverlayClient.OVERLAY.addLine(stamp + lineBody, color);
    }

    private static boolean hasOverlayLine(String lineBody) {
        for (com.meow.overlay.core.OverlayState.Line l : MeowOverlayClient.OVERLAY.getLines()) {
            if (normalizeLine(l.text()).equals(lineBody)) return true;
        }
        return false;
    }

    private static String normalizeLine(String raw) {
        if (raw == null) return "";
        String t = raw;
        if (t.matches("^\\[\\d{2}:\\d{2}:\\d{2}\\].*")) t = t.substring(11).trim();
        int idAt = t.indexOf("\u27e6id:");
        if (idAt >= 0) t = t.substring(0, idAt).trim();
        return t;
    }

    /** Ask the server for the authoritative forum list (posts, comments, statuses). */
    public static void requestForumList() {
        request(ChatProtocol.K_FORUM_LIST_REQ, "", "");
    }

    private static void notice(net.minecraft.client.MinecraftClient client, String text) {
        if (client.player != null) client.player.sendMessage(Text.literal(text), false);
    }

    /** Immediate feedback for a local UI action (shown in the vanilla chat box). */
    public static void notify(String text) {
        notice(net.minecraft.client.MinecraftClient.getInstance(), text);
    }

    /** Forum rejection notice shown directly on the overlay, avoiding chat-mirror loops. */
    private static void forumNotice(String text) {
        if (text != null && !text.isEmpty()) {
            net.minecraft.client.MinecraftClient.getInstance().execute(() ->
                    com.meow.overlay.client.OverlayScreen.showGlobalNotice(text));
        }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return System.currentTimeMillis(); }
    }

    private static void groupNotice(net.minecraft.client.MinecraftClient client) {
        notice(client, "\u60a8\u6709\u65b0\u7684\u6d88\u606f\u3002");
    }

    private static List<String> sorted(String payload) {
        Set<String> s = new LinkedHashSet<>(Arrays.asList(ChatProtocol.splitList(payload)));
        s.removeIf(String::isEmpty);
        List<String> out = new java.util.ArrayList<>(s);
        out.sort(String::compareTo);
        return List.copyOf(out);
    }

    /** Send a chat request to server. No-op when not connected. */
    public static boolean request(String kind, String target, String text) {
        try {
            if (!ClientPlayNetworking.canSend(new Identifier(ChatProtocol.CH_C2S))) return false;
            var buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
            buf.writeString(ChatProtocol.encode(new ChatProtocol.Request(kind, target, text)));
            ClientPlayNetworking.send(new Identifier(ChatProtocol.CH_C2S), buf);
            return true;
        } catch (Exception e) {
            System.err.println("[meow] cannot send chat request: " + e.getMessage());
            return false;
        }
    }

    /** Ask the server for the player roster and group list. */
    public static void refreshRoster() {
        request(ChatProtocol.K_PLAYERS, "", "");
        request(ChatProtocol.K_GROUP_LIST, "", "");
        request(ChatProtocol.K_GROUP_DIRECTORY_REQ, "", "");
        request(ChatProtocol.K_FORUM_CONFIG_REQ, "", "");
    }

    /** Submit a forum post to the server (permission checked server-side). */
    public static boolean submitForumPost(String title, String category, String body, String status) {
        return request(ChatProtocol.K_FORUM_POST, title,
                ChatProtocol.joinList(body, category, status));
    }

    /** Submit a comment to the server (broadcast to all players). */
    public static boolean submitForumComment(String postId, String body, String replyTo) {
        return request(ChatProtocol.K_FORUM_COMMENT, postId,
                ChatProtocol.joinList(body, replyTo == null ? "" : replyTo));
    }

    /** Submit an approval/rejection (broadcast to all players). */
    public static boolean submitForumStatus(String postId, ForumData.Status status) {
        return request(ChatProtocol.K_FORUM_STATUS, postId, status.name());
    }

    /** Tell the server the local player read a message (target = original sender). */
    public static void requestRead(String sender, String body) {
        request(ChatProtocol.K_READ, sender, body);
    }

    /** Tell the server the local player read a group message. */
    public static void requestGroupRead(String group, String msgId) {
        request(ChatProtocol.K_GROUP_READ, group, msgId);
    }

    /** Ask for a group's member list. */
    public static void requestGroupMembers(String group) {
        request(ChatProtocol.K_GROUP_MEMBERS_REQ, group, "");
    }

    /** Request persisted history for a group / dm target, only rows newer than afterSeq. */
    public static void requestHistory(String scope, long afterSeq) {
        request(ChatProtocol.K_HISTORY_REQ, scope, Long.toString(Math.max(0L, afterSeq)));
    }

    public static void requestGroupDirectory() {
        request(ChatProtocol.K_GROUP_DIRECTORY_REQ, "", "");
    }

    public static void applyGroup(String group) {
        request(ChatProtocol.K_GROUP_APPLY, group, "");
    }

    public static void decideGroup(String group, boolean approve, String applicant) {
        request(ChatProtocol.K_GROUP_DECIDE, group,
                (approve ? "yes" : "no") + ChatProtocol.RS + applicant);
    }

    public static void createGroup(String name, String type) {
        request(ChatProtocol.K_GROUP_CREATE_TYPED, name, type);
    }

    public static void kickGroupMember(String group, String player) {
        request(ChatProtocol.K_GROUP_KICK, group, player);
    }

    public static void dismissGroup(String group) {
        request(ChatProtocol.K_GROUP_DISMISS, group, "");
    }

    public static void renameGroup(String oldName, String newName) {
        request(ChatProtocol.K_GROUP_RENAME, oldName, newName);
    }

    public static void setGroupType(String group, String type) {
        request(ChatProtocol.K_GROUP_SET_TYPE, group, type);
    }

    public static void clearPendingApply(String entry) {
        List<String> next = new java.util.ArrayList<>(pendingApplies);
        next.remove(entry);
        pendingApplies = List.copyOf(next);
    }
}
