package com.meow.overlay.core;

/**
 * Wire format for chat packets. No Minecraft types here (common source set).
 * Payload is UTF-8 text with unit-separator delimiters.
 *
 * C2S (client -> server): kind \u001f target \u001f text
 * S2C (server -> client): kind \u001f from \u001f text \u001f extra
 */
public final class ChatProtocol {
    public static final String CH_C2S = "meow-overlay:chat_request";
    public static final String CH_S2C = "meow-overlay:chat_deliver";
    private static final char SEP = '\u001f';
    /** record separator, used inside list payloads */
    public static final char RS = '\u001e';

    private ChatProtocol() {}

    // --- existing kinds ---
    public static final String K_DM = "dm";
    public static final String K_DM_ECHO = "dm-echo";
    public static final String K_GROUP = "group";
    public static final String K_SYSTEM = "system";
    public static final String K_JOIN = "join";
    public static final String K_LEAVE = "leave";
    public static final String K_GROUPS = "groups";

    // --- new kinds ---
    /** C2S: request online/offline player roster. */
    public static final String K_PLAYERS = "players";
    /** S2C: roster payload. from = "online|offline" joined by RS, text = extra info. */
    public static final String K_PLAYER_LIST = "player_list";
    /** C2S: leave an offline message; target = player, text = message. */
    public static final String K_MAIL = "mail";
    /** S2C: a delayed mail delivered on recipient login. from = sender, text = body, extra = sentAt. */
    public static final String K_MAIL_DELIVER = "mail_deliver";
    /** S2C: unread summary. text = count, extra = total. */
    public static final String K_UNREAD = "unread";
    /** S2C: group roster. from = group names joined by RS, text = member counts joined by RS. */
    public static final String K_GROUP_LIST = "group_list";
    /** C2S: create a group. target = group name. */
    public static final String K_GROUP_CREATE = "group_create";
    /** C2S: invite a player to a group. target = group, text = player. */
    public static final String K_GROUP_INVITE = "group_invite";
    /** C2S: mark a message as read. target = sender, text = message body. */
    public static final String K_READ = "read";
    /** S2C: read receipt to the original sender. from = reader, text = body, extra = timestamp. */
    public static final String K_READ_ACK = "read_ack";
    /** S2C: group message with id + read stats. from = sender, text = body,
     *  extra = group + RS + msgId + RS + readCount + RS + memberCount. */
    public static final String K_GROUP_MSG = "group_msg";
    /** C2S: mark a group message read. target = group, text = msgId. */
    public static final String K_GROUP_READ = "group_read";
    /** S2C: aggregated read stats. from = group, text = msgId, extra = readCount/memberCount. */
    public static final String K_GROUP_READ_ACK = "group_read_ack";
    /** S2C: stored group mail delivered on login. from = group, text = body, extra = sender + RS + msgId. */
    public static final String K_GROUP_MAIL = "group_mail";
    /** S2C: group member list. from = group, text = names joined by RS, extra = online names joined by RS. */
    public static final String K_GROUP_MEMBERS = "group_members";
    /** C2S: request member list. target = group. */
    public static final String K_GROUP_MEMBERS_REQ = "group_members_req";

    // --- group visibility ---
    public static final String G_PUBLIC = "public";         // anyone can join
    public static final String G_RESTRICTED = "restricted";  // visible, must apply, owner approves
    public static final String G_PRIVATE = "private";        // invite-only, invisible

    /** C2S: create a group with type. target = group, text = type (public/restricted/private). */
    public static final String K_GROUP_CREATE_TYPED = "group_create_typed";
    /** C2S: request the public/restricted group directory. */
    public static final String K_GROUP_DIRECTORY_REQ = "group_directory_req";
    /** S2C: group directory. from = "name:type|name:type..." (public + restricted only). */
    public static final String K_GROUP_DIRECTORY = "group_directory";
    /** C2S: request to join a restricted group. target = group. */
    public static final String K_GROUP_APPLY = "group_apply";
    /** S2C: join request to the owner. from = applicant, text = group, extra = timestamp. */
    public static final String K_GROUP_APPLY_NOTICE = "group_apply_notice";
    /** C2S: owner approves/rejects. target = group, text = "yes|no" + RS + applicant. */
    public static final String K_GROUP_DECIDE = "group_decide";
    /** S2C: application result to applicant. from = group, text = yes/no, extra = owner. */
    public static final String K_GROUP_DECIDE_RESULT = "group_decide_result";

    /** C2S: remove a member. target = group, text = player. Owner only. */
    public static final String K_GROUP_KICK = "group_kick";
    /** C2S: dismiss a group. target = group. Owner only. */
    public static final String K_GROUP_DISMISS = "group_dismiss";
    /** C2S: rename a group. target = old name, text = new name. Owner only. */
    public static final String K_GROUP_RENAME = "group_rename";

    /** C2S: owner changes group visibility. target = group, text = public/restricted/private. */
    public static final String K_GROUP_SET_TYPE = "group_set_type";

    /** S2C: group-scoped system notice (join/leave/kick/dismiss). from = group, text = body. */
    public static final String K_GROUP_SYS = "group_sys";

    /** C2S: request chat history for a scope (target = group/target). */
    public static final String K_HISTORY_REQ = "history_req";
    /** S2C: one historical message. from = sender, text = body, extra = kind RS scope RS sentAt. */
    public static final String K_HISTORY = "history";

    /** C2S: request forum config (post permission). */
    public static final String K_FORUM_CONFIG_REQ = "forum_config_req";
    /** S2C: forum config. from = "all" or "op". */
    public static final String K_FORUM_CONFIG = "forum_config";
    /** S2C: bilingual category list. from = "中文|English" RS ... */
    public static final String K_FORUM_CATS = "forum_cats";
    /** C2S: submit a forum post. target = title, text = body RS category RS status(APPROVED/PENDING). */
    public static final String K_FORUM_POST = "forum_post";
    /** S2C: post result to author. text = yes/no, extra = reason. */
    public static final String K_FORUM_POST_ACK = "forum_post_ack";
    /** S2C: broadcast a new post to all players. from = author, text = body, extra = title RS category RS status RS sentAt RS postId. */
    public static final String K_FORUM_POST_SYNC = "forum_post_sync";
    /** C2S: submit a comment. target = postId, text = body RS replyTo. */
    public static final String K_FORUM_COMMENT = "forum_comment";
    /** S2C: broadcast a comment. from = author, text = body, extra = postId RS replyTo RS sentAt. */
    public static final String K_FORUM_COMMENT_SYNC = "forum_comment_sync";
    /** C2S: set review status. target = postId, text = APPROVED/REJECTED/PENDING. */
    public static final String K_FORUM_STATUS = "forum_status";
    /** S2C: broadcast status change. from = postId, text = status. */
    public static final String K_FORUM_STATUS_SYNC = "forum_status_sync";
    /** C2S: request full forum sync from server (clears stale local cache first). */
    public static final String K_FORUM_LIST_REQ = "forum_list_req";
    /** S2C: instruct client to clear its local forum cache before a full sync. */
    public static final String K_FORUM_CLEAR = "forum_clear";

    public record Request(String kind, String target, String text) {}
    public record Deliver(String kind, String from, String text, String extra) {}

    public static String joinList(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(RS);
            String s = parts[i];
            if (s != null) sb.append(s.replace(RS, ' ').replace(SEP, ' '));
        }
        return sb.toString();
    }

    public static String[] splitList(String payload) {
        return (payload == null || payload.isEmpty())
                ? new String[0]
                : payload.split(Character.toString(RS), -1);
    }

    public static String encode(Request r) {
        return join(r.kind(), r.target(), r.text());
    }

    public static Request decodeRequest(String payload) {
        String[] p = payload.split(Character.toString(SEP), -1);
        return new Request(at(p, 0), at(p, 1), at(p, 2));
    }

    public static String encode(Deliver d) {
        return join(d.kind(), d.from(), d.text(), d.extra());
    }

    public static Deliver decodeDeliver(String payload) {
        String[] p = payload.split(Character.toString(SEP), -1);
        return new Deliver(at(p, 0), at(p, 1), at(p, 2), at(p, 3));
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(SEP);
            String s = parts[i];
            if (s != null) sb.append(s.replace(SEP, ' '));
        }
        return sb.toString();
    }

    private static String at(String[] a, int i) {
        return i < a.length ? a[i] : "";
    }
}
