package com.meow.overlay.client;

import java.util.LinkedHashMap;
import java.util.Map;

/** Tracks delivery status of outgoing messages so bubbles can show 已发送 / 未读. */
public final class ChatOutbox {
    public enum Status { SENDING, SENT, UNREAD, READ }

    private static final Map<String, Status> STATUS = new LinkedHashMap<>();
    private static final Map<String, Long> SENDING_AT = new LinkedHashMap<>();
    private static final int MAX = 100;
    /** Never leave a bubble stuck in 发送中 if an ack is lost. */
    private static final long SENDING_TIMEOUT_MS = 8000L;

    private ChatOutbox() {}

    public static String key(String target, String text) { return target + "\u0000" + text; }

    public static synchronized void note(String target, String text, Status s) {
        String k = key(target, text);
        STATUS.put(k, s);
        if (s == Status.SENDING) SENDING_AT.put(k, System.currentTimeMillis());
        else SENDING_AT.remove(k);
        while (STATUS.size() > MAX) {
            String first = STATUS.keySet().iterator().next();
            STATUS.remove(first);
            SENDING_AT.remove(first);
        }
    }

    private static synchronized Status live(String k) {
        Status s = STATUS.get(k);
        if (s == Status.SENDING) {
            Long at = SENDING_AT.get(k);
            if (at == null || System.currentTimeMillis() - at > SENDING_TIMEOUT_MS) {
                STATUS.put(k, Status.SENT);
                SENDING_AT.remove(k);
                return Status.SENT;
            }
        }
        return s;
    }

    public static synchronized Status get(String target, String text) {
        Status s = live(key(target, text));
        return s == null ? Status.SENT : s;
    }

    /** Exact status for this message, or null if this client never sent it (e.g. history). */
    public static synchronized Status peek(String target, String text) {
        return live(key(target, text));
    }

    /** Called when dm-echo arrives (target online, message delivered). */
    public static synchronized void markSent(String target, String text) {
        String k = key(target, text);
        STATUS.put(k, Status.SENT);
        SENDING_AT.remove(k);
    }

    /** Called when server says the message was stored as offline mail. */
    public static synchronized void markUnread(String target, String text) {
        String k = key(target, text);
        STATUS.put(k, Status.UNREAD);
        SENDING_AT.remove(k);
    }

    /** Called when a read receipt arrives: from = reader, text = body. */
    public static synchronized void markRead(String reader, String text) {
        STATUS.put(key(reader, text), Status.READ);
    }

    /** Latest status for a target, used when a bubble has no exact text match. */
    public static synchronized Status latest(String target) {
        Status found = null;
        String prefix = target + "\u0000";
        for (String k : STATUS.keySet()) {
            if (k.startsWith(prefix)) found = live(k);
        }
        return found == null ? Status.SENT : found;
    }

    /** Update the most recent entry for a target (used when the server reply lacks the body). */
    public static synchronized void markLatest(String target, Status s) {
        String last = null;
        for (String k : STATUS.keySet()) {
            if (k.startsWith(target + "\u0000")) last = k;
        }
        if (last != null) {
            STATUS.put(last, s);
            if (s != Status.SENDING) SENDING_AT.remove(last);
        }
    }

    // ---- group message read aggregation (keyed by msgId) ----

    private static final Map<String, String> GROUP_READS = new LinkedHashMap<>(); // msgId -> "read/total"

    public static void noteGroupRead(String msgId, String stat) { GROUP_READS.put(msgId, stat); }
    public static String groupRead(String msgId) { return GROUP_READS.get(msgId); }
}
