package com.meow.overlay.server;

import com.meow.overlay.core.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.util.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Server-side core: plugin runtime + chat routing + offline mail + groups. */
public final class MeowOverlayServer implements ModInitializer {
    public static final EventBus EVENTS = new EventBus();
    public static final Hotkeys HOTKEYS = new Hotkeys();          // unused on server, kept for API parity
    public static final OverlayState OVERLAY = new OverlayState(); // unused on server
    public static PluginManager PLUGINS;
    private static boolean receiverRegistered = false;
    private static boolean lifecycleRegistered = false;

    private static final ChatDataStore DATA = new ChatDataStore();

    @Override
    public void onInitialize() {
        if (lifecycleRegistered) return; // idempotent: main + client entrypoints may both call
        lifecycleRegistered = true;
        // Register on every server start (integrated single-player AND dedicated).
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            System.out.println("[meow] core init (SERVER side)");
            if (PLUGINS == null) {
                PLUGINS = new PluginManager(RuntimeEnv.SERVER, EVENTS, HOTKEYS,
                        OVERLAY, new PluginStateStore()); // server: legacy dir source
                PLUGINS.loadAll();
                EVENTS.emit("core:ready");
            }
            if (!receiverRegistered) {
                ServerPlayNetworking.registerGlobalReceiver(
                        new Identifier(ChatProtocol.CH_C2S),
                        (s, player, handler, buf, response) -> {
                            ChatProtocol.Request req = ChatProtocol.decodeRequest(buf.readString());
                            s.execute(() -> handle(s, player, req));
                        });
                receiverRegistered = true;
            }
            ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> onLogin(handler.getPlayer()));
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            if (PLUGINS != null) {
                PLUGINS.unloadAll();
                PLUGINS = null;
            }
        });
    }

    private void onLogin(ServerPlayerEntity player) {
        String name = player.getGameProfile().getName();
        DATA.markKnown(name);
        List<ChatDataStore.Mail> pending = DATA.collectAndMarkRead(name);
        for (ChatDataStore.Mail m : pending) {
            deliver(player, new ChatProtocol.Deliver(ChatProtocol.K_MAIL_DELIVER,
                    m.from(), m.body(), Long.toString(m.sentAt())));
        }
        if (!pending.isEmpty()) {
            deliver(player, new ChatProtocol.Deliver(ChatProtocol.K_UNREAD,
                    "", Integer.toString(pending.size()), Integer.toString(pending.size())));
        }
        // Group mail delivered on login
        for (ChatDataStore.GroupMail m : DATA.collectGroupMail(name)) {
            deliver(player, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_MAIL,
                    m.group(), m.body(), m.from() + ChatProtocol.RS + m.msgId()));
        }
    }

    private void handle(MinecraftServer server, ServerPlayerEntity sender, ChatProtocol.Request req) {
        System.out.println("[meow][net] C2S received: kind=" + req.kind()
                + " target=" + req.target() + " text=" + req.text());
        String kind = req.kind() == null ? "" : req.kind().toLowerCase();
        String from = sender.getGameProfile().getName();
        String target = req.target() == null ? "" : req.target();
        String text = req.text() == null ? "" : req.text();
        DATA.markKnown(from);

        EVENTS.emit("chat:request", kind, from, target, text);

        switch (kind) {
            case ChatProtocol.K_PLAYERS -> sendRoster(server, sender);
            case ChatProtocol.K_DM -> dm(server, sender, from, target, text);
            case ChatProtocol.K_MAIL -> {
                DATA.markKnown(target);
                DATA.addMail(target, from, text);
                DATA.addHistory(ChatProtocol.K_DM, from + "|" + target, from, text);
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                        "", "留言已保存，等待 " + target + " 上线", target));
            }
            case ChatProtocol.K_GROUP -> group(server, sender, from, target, text);
            case ChatProtocol.K_JOIN -> {
                if (!DATA.groupNames().contains(target)) {
                    // new group -> public by default (legacy /join behavior)
                    DATA.createGroup(target, from, ChatProtocol.G_PUBLIC);
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "已创建并加入群 " + target, ""));
                } else {
                    String type = DATA.groupType(target);
                    switch (type) {
                        case ChatProtocol.G_PUBLIC -> {
                            DATA.invite(target, from);
                            deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "已加入群 " + target, ""));
                            groupSys(server, target, from + " 加入了群");
                        }
                        case ChatProtocol.G_RESTRICTED -> {
                            if (DATA.apply(target, from)) {
                                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                        "", "已申请加入 " + target + "，等待创建者同意", target));
                                String owner = DATA.groupOwner(target);
                                ServerPlayerEntity op = owner == null ? null : server.getPlayerManager().getPlayer(owner);
                                if (op != null) {
                                    deliver(op, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_APPLY_NOTICE,
                                            from, target, Long.toString(System.currentTimeMillis())));
                                }
                            } else {
                                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                        "", "已申请过 " + target + "，请等待", target));
                            }
                        }
                        default -> deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                "", "群 " + target + " 不可直接加入", ""));
                    }
                }
                sendGroupRoster(sender);
            }
            case ChatProtocol.K_LEAVE -> {
                DATA.leave(target, from);
                groupSys(server, target, from + " 离开了群");
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "已离开群 " + target, ""));
            }
            case ChatProtocol.K_GROUPS -> listGroups(sender, from);
            case ChatProtocol.K_GROUP_LIST -> sendGroupRoster(sender);
            case ChatProtocol.K_GROUP_CREATE -> {
                DATA.createGroup(target, from, ChatProtocol.G_PUBLIC);
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "群已创建: " + target, target));
                sendGroupRoster(sender);
            }
            case ChatProtocol.K_GROUP_CREATE_TYPED -> {
                DATA.createGroup(target, from, text);
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                        "", "已创建" + typeLabel(text) + "群: " + target, target));
                sendGroupRoster(sender);
            }
            case ChatProtocol.K_GROUP_INVITE -> {
                String owner = DATA.groupOwner(target);
                if (owner != null && !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "只有创建者能拉人进群 " + target, ""));
                } else {
                    DATA.markKnown(text);
                    DATA.invite(target, text);
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "已邀请 " + text + " 加入群 " + target, target));
                    sendGroupRoster(sender);
                }
            }
            case ChatProtocol.K_GROUP_APPLY -> {
                if (!DATA.groupNames().contains(target)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "群不存在: " + target, ""));
                } else if (DATA.apply(target, from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "已申请加入 " + target + "，等待创建者同意", target));
                    String owner = DATA.groupOwner(target);
                    ServerPlayerEntity op = owner == null ? null : server.getPlayerManager().getPlayer(owner);
                    if (op != null) {
                        deliver(op, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_APPLY_NOTICE,
                                from, target, Long.toString(System.currentTimeMillis())));
                    }
                } else {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "已申请过，请等待", target));
                }
            }
            case ChatProtocol.K_GROUP_DECIDE -> {
                String owner = DATA.groupOwner(target);
                if (owner == null || !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "只有创建者能审批", ""));
                } else {
                    String[] p = text.split(Character.toString(ChatProtocol.RS), -1);
                    String decision = p.length > 0 ? p[0] : "";
                    String applicant = p.length > 1 ? p[1] : "";
                    if ("yes".equals(decision)) {
                        DATA.invite(target, applicant);
                        DATA.clearApplication(target, applicant);
                        ServerPlayerEntity ap = server.getPlayerManager().getPlayer(applicant);
                        if (ap != null) {
                            deliver(ap, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_DECIDE_RESULT,
                                    target, "yes", from));
                            sendGroupRoster(ap);
                        }
                        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                "", "已同意 " + applicant + " 加入 " + target, target));
                        groupSys(server, target, applicant + " 加入了群");
                    } else {
                        DATA.clearApplication(target, applicant);
                        ServerPlayerEntity ap = server.getPlayerManager().getPlayer(applicant);
                        if (ap != null) {
                            deliver(ap, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_DECIDE_RESULT,
                                    target, "no", from));
                        }
                        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                "", "已拒绝 " + applicant, target));
                    }
                }
            }
            case ChatProtocol.K_GROUP_DIRECTORY_REQ -> sendGroupDirectory(sender);
            case ChatProtocol.K_GROUP_KICK -> {
                String owner = DATA.groupOwner(target);
                if (owner == null || !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "只有创建者能移除成员", ""));
                } else {
                    DATA.kick(target, text);
                    groupSys(server, target, text + " 被移出群");
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "已移除成员 " + text, target));
                    ServerPlayerEntity kicked = server.getPlayerManager().getPlayer(text);
                    if (kicked != null) {
                        deliver(kicked, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                "", "你已被移出群 " + target, target));
                    }
                    sendGroupRoster(sender);
                }
            }
            case ChatProtocol.K_GROUP_DISMISS -> {
                String owner = DATA.groupOwner(target);
                if (owner == null || !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "只有创建者能解散群", ""));
                } else {
                    Set<String> members = DATA.groupMembers(target);
                    DATA.dismiss(target);
                    if (members != null) {
                        for (String name : members) {
                            ServerPlayerEntity p = server.getPlayerManager().getPlayer(name);
                            if (p != null) {
                                deliver(p, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                        "", "群 " + target + " 已解散", ""));
                            }
                        }
                    }
                    sendGroupRoster(sender);
                    sendGroupDirectory(sender);
                }
            }
            case ChatProtocol.K_GROUP_RENAME -> {
                String owner = DATA.groupOwner(target);
                if (owner == null || !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "只有创建者能改群名", ""));
                } else if (text == null || text.trim().isEmpty()) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "新群名不能为空", ""));
                } else if (DATA.rename(target, text.trim())) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "群已改名为 " + text.trim(), text.trim()));
                    sendGroupRoster(sender);
                    sendGroupDirectory(sender);
                } else {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                            "", "改名失败：群名已存在或无效", ""));
                }
            }
            case ChatProtocol.K_GROUP_SET_TYPE -> {
                String owner = DATA.groupOwner(target);
                if (owner == null || !owner.equalsIgnoreCase(from)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "只有创建者能改群类型", ""));
                } else if (!ChatProtocol.G_PUBLIC.equals(text) && !ChatProtocol.G_RESTRICTED.equals(text)
                        && !ChatProtocol.G_PRIVATE.equals(text)) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "无效的群类型", ""));
                } else {
                    DATA.setGroupType(target, text);
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "",
                            "群类型已改为 " + typeLabel(text), target));
                    sendGroupRoster(sender);
                    sendGroupDirectory(sender);
                }
            }
            case ChatProtocol.K_HISTORY_REQ -> {
                // target = group / dm peer; only members may read group history
                if (DATA.groupNames().contains(target)) {
                    if (!DATA.groupMembers(target).contains(from)) {
                        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                                "", "非群成员无法查看历史", ""));
                    } else {
                        for (ChatDataStore.Hist h : DATA.historyFor(target, 100)) {
                            deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_HISTORY,
                                    h.sender(), h.body(),
                                    ChatProtocol.joinList(h.kind(), h.scope(), Long.toString(h.sentAt()))));
                        }
                    }
                } else {
                    // DM history: scope stores "sender|recipient", render peer relative to requester.
                    for (ChatDataStore.Hist h : DATA.dmHistoryFor(from, target, 100)) {
                        String[] p = h.scope().split("\\|", -1);
                        String peer = p.length == 2
                                ? (h.sender().equalsIgnoreCase(p[0]) ? p[1] : p[0]) : h.sender();
                        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_HISTORY,
                                peer, h.body(),
                                ChatProtocol.joinList(ChatProtocol.K_DM, h.scope(),
                                        Long.toString(h.sentAt()))));
                    }
                }
            }
            case ChatProtocol.K_FORUM_CONFIG_REQ -> {
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_FORUM_CONFIG,
                        ForumConfig.mode(), "", ""));
                String[] lines = ForumConfig.categoriesRaw().split("\\R");
                List<String> cats = new ArrayList<>();
                for (String l : lines) if (!l.trim().isEmpty()) cats.add(l.trim());
                deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_FORUM_CATS,
                        ChatProtocol.joinList(cats.toArray(new String[0])), "", ""));
            }
            case ChatProtocol.K_FORUM_POST -> {
                boolean allowed = !ForumConfig.opOnly()
                        || server.getPlayerManager().isOperator(sender.getGameProfile());
                String[] p = ChatProtocol.splitList(text);
                String body = p.length > 0 ? p[0] : "";
                String category = p.length > 1 ? p[1] : "综合";
                String st = p.length > 2 ? p[2] : "APPROVED";
                if (!allowed) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_FORUM_POST_ACK,
                            "", "no", "仅 OP 可发帖"));
                } else if (target == null || target.trim().isEmpty() || body.trim().isEmpty()) {
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_FORUM_POST_ACK,
                            "", "no", "标题和正文不能为空"));
                } else {
                    String status = "PENDING".equals(st) ? "PENDING" : "APPROVED";
                    long now = System.currentTimeMillis();
                    String postId = "p" + now + "-" + FORUM_SEQ.incrementAndGet();
                    String extra = ChatProtocol.joinList(target.trim(), category, status,
                            Long.toString(now), postId);
                    ChatProtocol.Deliver sync = new ChatProtocol.Deliver(ChatProtocol.K_FORUM_POST_SYNC,
                            from, body, extra);
                    for (ServerPlayerEntity online : server.getPlayerManager().getPlayerList()) {
                        deliver(online, sync);
                    }
                    deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_FORUM_POST_ACK,
                            "", "yes", status));
                }
            }
            case ChatProtocol.K_FORUM_COMMENT -> {
                String[] p = ChatProtocol.splitList(text);
                String body = p.length > 0 ? p[0] : "";
                String replyTo = p.length > 1 ? p[1] : "";
                if (!body.trim().isEmpty() && target != null && !target.isEmpty()) {
                    String extra = ChatProtocol.joinList(target, replyTo, Long.toString(System.currentTimeMillis()));
                    ChatProtocol.Deliver sync = new ChatProtocol.Deliver(ChatProtocol.K_FORUM_COMMENT_SYNC,
                            from, body, extra);
                    for (ServerPlayerEntity online : server.getPlayerManager().getPlayerList()) {
                        deliver(online, sync);
                    }
                }
            }
            case ChatProtocol.K_FORUM_STATUS -> {
                if (target != null && !target.isEmpty()
                        && ("APPROVED".equals(text) || "REJECTED".equals(text) || "PENDING".equals(text))) {
                    ChatProtocol.Deliver sync = new ChatProtocol.Deliver(ChatProtocol.K_FORUM_STATUS_SYNC,
                            target, text, "");
                    for (ServerPlayerEntity online : server.getPlayerManager().getPlayerList()) {
                        deliver(online, sync);
                    }
                }
            }
            case ChatProtocol.K_READ -> {
                // target = original sender, text = message body, from = reader
                if (DATA.markRead(target, from, text)) {
                    ServerPlayerEntity original = server.getPlayerManager().getPlayer(target);
                    if (original != null) {
                        deliver(original, new ChatProtocol.Deliver(ChatProtocol.K_READ_ACK,
                                from, text, Long.toString(System.currentTimeMillis())));
                    }
                }
            }
            case ChatProtocol.K_GROUP_READ -> {
                // target = group, text = msgId, from = reader
                if (DATA.markGroupRead(text, from)) {
                    String senderOf = DATA.groupMsgSender(text);
                    if (senderOf != null) {
                        ServerPlayerEntity original = server.getPlayerManager().getPlayer(senderOf);
                        if (original != null) {
                            int total = DATA.groupMemberCount(target);
                            int read = DATA.groupReadCount(text);
                            deliver(original, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_READ_ACK,
                                    target, text, read + "/" + total));
                        }
                    }
                }
            }
            case ChatProtocol.K_GROUP_MEMBERS_REQ -> sendGroupMembers(server, sender, target);
            default -> deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                    "", "未知操作: " + kind, ""));
        }
    }

    private static String typeLabel(String type) {
        if (ChatProtocol.G_RESTRICTED.equals(type)) return "限制";
        if (ChatProtocol.G_PRIVATE.equals(type)) return "私密";
        return "公开";
    }

    private void sendGroupDirectory(ServerPlayerEntity to) {
        Map<String, String> vis = DATA.visibleGroups(to.getName().getString());
        List<String> entries = new ArrayList<>();
        for (Map.Entry<String, String> e : vis.entrySet()) {
            String owner = DATA.groupOwner(e.getKey());
            entries.add(e.getKey() + ":" + e.getValue() + ":" + (owner == null ? "" : owner));
        }
        deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_DIRECTORY,
                ChatProtocol.joinList(entries.toArray(new String[0])), "", ""));
    }

    private void sendRoster(MinecraftServer server, ServerPlayerEntity to) {
        Set<String> online = new HashSet<>();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            online.add(p.getGameProfile().getName());
        }
        Set<String> offline = new HashSet<>(DATA.known());
        offline.removeAll(online);
        deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_PLAYER_LIST,
                ChatProtocol.joinList(online.toArray(new String[0])),
                ChatProtocol.joinList(offline.toArray(new String[0])), ""));
    }

    private void dm(MinecraftServer server, ServerPlayerEntity sender, String from, String target, String text) {
        ServerPlayerEntity to = server.getPlayerManager().getPlayer(target);
        if (to == null) {
            DATA.markKnown(target);
            DATA.addMail(target, from, text);
            DATA.addHistory(ChatProtocol.K_DM, from + "|" + target, from, text);
            deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                    "", "留言已保存，等待 " + target + " 上线", target));
            return;
        }
        DATA.addHistory(ChatProtocol.K_DM, from + "|" + target, from, text);
        deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_DM, from, text, ""));
        // Always ack the sender (including self-chat) so the outbox never sticks in 发送中.
        // better-chat ignores dm-echo when rendering, so self-chat does not duplicate a bubble.
        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_DM_ECHO, target, text, ""));
    }

    private void group(MinecraftServer server, ServerPlayerEntity sender, String from, String target, String text) {
        Set<String> members = DATA.groupMembers(target);
        if (members == null || !members.contains(from)) {
            deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                    "", "未加入群 " + target + "，先 /join " + target, ""));
            return;
        }
        String msgId = "g" + System.currentTimeMillis() + "-" + GROUP_SEQ.incrementAndGet();
        DATA.noteGroupMsg(msgId, from);
        DATA.markGroupRead(msgId, from); // sender counts as read
        int total = members.size();
        int read = DATA.groupReadCount(msgId);
        String extra = ChatProtocol.joinList(target, msgId, Integer.toString(read), Integer.toString(total));
        ChatProtocol.Deliver d = new ChatProtocol.Deliver(ChatProtocol.K_GROUP_MSG, from, text, extra);
        DATA.addHistory(ChatProtocol.K_GROUP, target, from, text);
        for (String name : members) {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(name);
            if (p != null) deliver(p, d);
            else DATA.addGroupMail(target, name, from, msgId, text); // offline member -> stored mail
        }
        sendGroupRoster(sender);
    }

    private static final java.util.concurrent.atomic.AtomicLong FORUM_SEQ =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong GROUP_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    private void sendGroupMembers(MinecraftServer server, ServerPlayerEntity to, String group) {
        Set<String> members = DATA.groupMembers(group);
        if (members == null) {
            deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM, "", "群不存在: " + group, ""));
            return;
        }
        List<String> names = new ArrayList<>(members);
        names.sort(String::compareTo);
        List<String> online = new ArrayList<>();
        for (String n : names) {
            if (server.getPlayerManager().getPlayer(n) != null) online.add(n);
        }
        deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_MEMBERS, group,
                ChatProtocol.joinList(names.toArray(new String[0])),
                ChatProtocol.joinList(online.toArray(new String[0]))));
    }

    private void listGroups(ServerPlayerEntity sender, String from) {
        List<String> mine = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : DATA.allGroups().entrySet()) {
            if (e.getValue().contains(from)) mine.add(e.getKey());
        }
        mine.sort(String::compareTo);
        deliver(sender, new ChatProtocol.Deliver(ChatProtocol.K_SYSTEM,
                "", "我的群: " + (mine.isEmpty() ? "(无)" : String.join(", ", mine)), ""));
    }

    private void sendGroupRoster(ServerPlayerEntity to) {
        // Only groups the recipient actually belongs to — otherwise "joined" and
        // "directory" sessions blur together and the join button never appears.
        String me = to.getName().getString();
        List<String> names = new ArrayList<>();
        for (String g : DATA.groupNames()) {
            java.util.Set<String> members = DATA.groupMembers(g);
            if (members != null && members.contains(me)) names.add(g);
        }
        names.sort(String::compareTo);
        List<String> counts = new ArrayList<>();
        List<String> owners = new ArrayList<>();
        for (String n : names) {
            counts.add(Integer.toString(DATA.groupMembers(n).size()));
            String o = DATA.groupOwner(n);
            owners.add(o == null ? "" : o);
        }
        deliver(to, new ChatProtocol.Deliver(ChatProtocol.K_GROUP_LIST,
                ChatProtocol.joinList(names.toArray(new String[0])),
                ChatProtocol.joinList(counts.toArray(new String[0])),
                ChatProtocol.joinList(owners.toArray(new String[0]))));
    }

    /** Broadcast a system notice to all online members of a group (join/leave/kick/dismiss). */
    private void groupSys(MinecraftServer server, String group, String text) {
        java.util.Set<String> members = DATA.groupMembers(group);
        if (members == null) return;
        ChatProtocol.Deliver d = new ChatProtocol.Deliver(ChatProtocol.K_GROUP_SYS, group, text, "");
        for (String name : members) {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(name);
            if (p != null) deliver(p, d);
        }
    }

    private void deliver(ServerPlayerEntity player, ChatProtocol.Deliver d) {
        var buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        buf.writeString(ChatProtocol.encode(d));
        ServerPlayNetworking.send(player, new Identifier(ChatProtocol.CH_S2C), buf);
    }
}
