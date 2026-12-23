package com.meow.overlay.client;

import java.util.LinkedHashMap;
import java.util.Map;

/** Tracks delivery status of outgoing messages so bubbles can show 已发送 / 未读. */
public final class ChatOutbox {
    public enum Status { SENDING, SENT, UNREAD, READ }

    private static final Map<String, Status> STATUS = new LinkedHashMap<>();
    private static final int MAX = 100;

    private ChatOutbox() {}

    public static String key(String target, String text) { return target + "\u0000" + text; }

    public static synchronized void note(String target, String text, Status s) {
        STATUS.put(key(target, text), s);
        while (STATUS.size() > MAX) {
            String first = STATUS.keySet().iterator().next();
            STATUS.remove(first);
        }
    }

    public static synchronized Status get(String target, String text) {
        return STATUS.getOrDefault(key(target, text), Status.SENT);
    }

    /** Called when dm-echo arrives (target online, message delivered). */
    public static synchronized void markSent(String target, String text) {
        STATUS.put(key(target, text), Status.SENT);
    }

    /** Called when server says the message was stored as offline mail. */
    public static synchronized void markUnread(String target, String text) {
        STATUS.put(key(target, text), Status.UNREAD);
    }

    /** Called when a read receipt arrives: from = reader, text = body. */
    public static synchronized void markRead(String reader, String text) {
        STATUS.put(key(reader, text), Status.READ);
    }

    /** Latest status for a target, used when a bubble has no exact text match. */
    public static synchronized Status latest(String target) {
        Status found = null;
        for (Map.Entry<String, Status> e : STATUS.entrySet()) {
            if (e.getKey().startsWith(target + "\u0000")) found = e.getValue();
        }
        return found == null ? Status.SENT : found;
    }

    /** Update the most recent entry for a target (used when the server reply lacks the body). */
    public static synchronized void markLatest(String target, Status s) {
        String last = null;
        for (String k : STATUS.keySet()) {
            if (k.startsWith(target + "\u0000")) last = k;
        }
        if (last != null) STATUS.put(last, s);
    }

    // ---- group message read aggregation (keyed by msgId) ----

    private static final Map<String, String> GROUP_READS = new LinkedHashMap<>(); // msgId -> "read/total"

    public static void noteGroupRead(String msgId, String stat) { GROUP_READS.put(msgId, stat); }
    public static String groupRead(String msgId) { return GROUP_READS.get(msgId); }
}
