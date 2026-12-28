package com.meow.overlay.server;

import com.meow.overlay.MeowOverlay;
import com.meow.overlay.core.ChatProtocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Persistent server-side chat data: known players, offline mail, groups.
 * Files live in config/meow-overlay/chat-*.dat, simple line format (no JSON dep).
 */
public final class ChatDataStore {
    private static final Path DIR = MeowOverlay.CONFIG_DIR;
    private static final Path KNOWN = DIR.resolve("chat-known.dat");
    private static final Path MAIL = DIR.resolve("chat-mail.dat");
    private static final Path GROUPS = DIR.resolve("chat-groups.dat");
    private static final Path READS = DIR.resolve("chat-read.dat");
    private static final Path GROUP_MAIL = DIR.resolve("chat-groupmail.dat");
    private static final Path GROUP_READS = DIR.resolve("chat-groupreads.dat");
    private static final Path GROUP_SENDERS = DIR.resolve("chat-groupsenders.dat");
    private static final Path GROUP_TYPES = DIR.resolve("chat-grouptypes.dat");
    private static final Path GROUP_APPS = DIR.resolve("chat-groupapps.dat");
    private static final Path HISTORY = DIR.resolve("chat-history.dat");

    /** mail line: recipient \u001f sender \u001f body \u001f sentAt(ms) \u001f read(0/1) */
    private static final char F = '\u001f';

    private final Set<String> knownPlayers = new LinkedHashSet<>();
    private final List<Mail> mails = new ArrayList<>();
    private final Map<String, Set<String>> groups = new LinkedHashMap<>();
    private final Set<String> reads = new LinkedHashSet<>(); // sender|recipient|body
    private final List<GroupMail> groupMails = new ArrayList<>();
    private final Map<String, Set<String>> groupReads = new LinkedHashMap<>(); // msgId -> readers
    private final Map<String, String> groupMsgSenders = new LinkedHashMap<>(); // msgId -> sender
    private final Map<String, String> groupTypes = new LinkedHashMap<>();   // group -> public/restricted/private
    private final Map<String, String> groupOwners = new LinkedHashMap<>();  // group -> owner
    private final Set<String> applications = new LinkedHashSet<>();         // group|applicant
    private final List<Hist> history = new ArrayList<>();                    // delivered chat messages (kept permanently)
    private long nextSeq = 1;                                               // monotonic per-row sequence for incremental sync

    public record Mail(String to, String from, String body, long sentAt, boolean read) {}
    /** group mail line: group \u001f to \u001f from \u001f msgId \u001f body \u001f sentAt \u001f read */
    public record GroupMail(String group, String to, String from, String msgId,
                            String body, long sentAt, boolean read) {}
    /** history line: kind \u001f scope \u001f sender \u001f sentAt \u001f seq \u001f body (seq appended in 0.1.4) */
    public record Hist(String kind, String scope, String sender, String body, long sentAt, long seq) {}

    public static String readKey(String sender, String recipient, String body) {
        return sender + F + recipient + F + body;
    }

    /** Record a read receipt. Returns true if newly added. */
    public boolean markRead(String sender, String recipient, String body) {
        String k = readKey(sender, recipient, body);
        if (!reads.add(k)) return false;
        saveReads();
        return true;
    }

    public boolean isRead(String sender, String recipient, String body) {
        return reads.contains(readKey(sender, recipient, body));
    }

    public ChatDataStore() { loadAll(); }

    // ---- group mail ----

    public void addGroupMail(String group, String to, String from, String msgId, String body) {
        groupMails.add(new GroupMail(group, to, from, msgId, body, System.currentTimeMillis(), false));
        saveGroupMail();
    }

    /** Deliver all unread group mail for a player on login, marking them read. */
    public List<GroupMail> collectGroupMail(String to) {
        List<GroupMail> out = new ArrayList<>();
        boolean changed = false;
        for (int i = 0; i < groupMails.size(); i++) {
            GroupMail m = groupMails.get(i);
            if (m.to().equalsIgnoreCase(to) && !m.read()) {
                out.add(m);
                groupMails.set(i, new GroupMail(m.group(), m.to(), m.from(), m.msgId(),
                        m.body(), m.sentAt(), true));
                changed = true;
            }
        }
        if (changed) saveGroupMail();
        return out;
    }

    // ---- group read aggregation ----

    /** Mark a group message as read by a player. Returns true if newly added. */
    public boolean markGroupRead(String msgId, String reader) {
        boolean added = groupReads.computeIfAbsent(msgId, k -> new LinkedHashSet<>()).add(reader);
        if (added) saveGroupReads();
        return added;
    }

    public int groupReadCount(String msgId) {
        Set<String> s = groupReads.get(msgId);
        return s == null ? 0 : s.size();
    }

    public void noteGroupMsg(String msgId, String sender) {
        groupMsgSenders.put(msgId, sender);
        saveGroupMsgSenders();
    }

    public String groupMsgSender(String msgId) { return groupMsgSenders.get(msgId); }

    public int groupMemberCount(String group) {
        Set<String> s = groups.get(group);
        return s == null ? 0 : s.size();
    }

    // ---- known players ----

    public void markKnown(String name) {
        if (name != null && !name.isEmpty() && knownPlayers.add(name)) saveKnown();
    }

    public Set<String> known() { return Set.copyOf(knownPlayers); }

    // ---- mail ----

    public void addMail(String to, String from, String body) {
        mails.add(new Mail(to, from, cleanBody(body), System.currentTimeMillis(), false));
        saveMail();
    }

    /** Mark all unread mail for a player as read; return the newly delivered ones. */
    public List<Mail> collectAndMarkRead(String to) {
        List<Mail> out = new ArrayList<>();
        boolean changed = false;
        for (int i = 0; i < mails.size(); i++) {
            Mail m = mails.get(i);
            if (m.to().equalsIgnoreCase(to) && !m.read()) {
                out.add(m);
                mails.set(i, new Mail(m.to(), m.from(), m.body(), m.sentAt(), true));
                changed = true;
            }
        }
        if (changed) saveMail();
        return out;
    }

    public int unreadCount(String to) {
        int n = 0;
        for (Mail m : mails) if (m.to().equalsIgnoreCase(to) && !m.read()) n++;
        return n;
    }

    public List<Mail> mails() { return List.copyOf(mails); }

    // ---- groups ----

    public Set<String> groupMembers(String name) { return groups.get(name); }

    public void createGroup(String name, String owner) {
        createGroup(name, owner, com.meow.overlay.core.ChatProtocol.G_PUBLIC);
    }

    public void createGroup(String name, String owner, String type) {
        groups.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(owner);
        groupTypes.putIfAbsent(name, type == null ? com.meow.overlay.core.ChatProtocol.G_PUBLIC : type);
        groupOwners.putIfAbsent(name, owner);
        saveGroups();
        saveGroupTypes();
    }

    /** Change visibility type of an existing group. */
    public void setGroupType(String name, String type) {
        if (!groups.containsKey(name) || type == null) return;
        groupTypes.put(name, type);
        saveGroupTypes();
    }

    public String groupType(String name) {
        String t = groupTypes.get(name);
        return t == null ? com.meow.overlay.core.ChatProtocol.G_PUBLIC : t;
    }

    public String groupOwner(String name) { return groupOwners.get(name); }

    /** Visible groups for a non-member: public + restricted only. */
    public Map<String, String> visibleGroups(String player) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String g : groups.keySet()) {
            String t = groupType(g);
            if (!com.meow.overlay.core.ChatProtocol.G_PRIVATE.equals(t)) {
                out.put(g, t);
            } else if (player != null && groups.get(g).contains(player)) {
                // private groups are visible only to their own members
                out.put(g, t);
            }
        }
        return out;
    }

    // ---- join applications (restricted groups) ----

    public static String appKey(String group, String applicant) { return group + F + applicant; }

    public boolean apply(String group, String applicant) {
        boolean added = applications.add(appKey(group, applicant));
        if (added) saveApps();
        return added;
    }

    public boolean hasApplied(String group, String applicant) {
        return applications.contains(appKey(group, applicant));
    }

    public void clearApplication(String group, String applicant) {
        applications.remove(appKey(group, applicant));
        saveApps();
    }

    public void invite(String group, String player) {
        groups.computeIfAbsent(group, k -> new LinkedHashSet<>()).add(player);
        saveGroups();
    }

    public void leave(String group, String player) {
        Set<String> s = groups.get(group);
        if (s != null) { s.remove(player); saveGroups(); }
    }

    public void kick(String group, String player) {
        Set<String> s = groups.get(group);
        if (s != null) { s.remove(player); saveGroups(); }
    }

    public void dismiss(String group) {
        groups.remove(group);
        groupTypes.remove(group);
        groupOwners.remove(group);
        applications.removeIf(k -> k.startsWith(group + F));
        groupMails.removeIf(m -> m.group().equalsIgnoreCase(group));
        saveGroups(); saveGroupTypes(); saveApps(); saveGroupMail();
    }

    /** Rename a group, carrying over all metadata. Returns false if target name exists. */
    public boolean rename(String oldName, String newName) {
        if (newName == null || newName.isEmpty() || groups.containsKey(newName)) return false;
        Set<String> members = groups.remove(oldName);
        if (members == null) return false;
        groups.put(newName, members);
        String t = groupTypes.remove(oldName);
        if (t != null) groupTypes.put(newName, t);
        String o = groupOwners.remove(oldName);
        if (o != null) groupOwners.put(newName, o);
        for (int i = 0; i < groupMails.size(); i++) {
            GroupMail m = groupMails.get(i);
            if (m.group().equalsIgnoreCase(oldName)) {
                groupMails.set(i, new GroupMail(newName, m.to(), m.from(), m.msgId(),
                        m.body(), m.sentAt(), m.read()));
            }
        }
        saveGroups(); saveGroupTypes(); saveGroupMail();
        return true;
    }

    public Set<String> groupNames() { return Set.copyOf(groups.keySet()); }

    public Map<String, Set<String>> allGroups() { return Map.copyOf(groups); }

    // ---- persistence ----

    private void loadAll() {
        loadLines(KNOWN, line -> knownPlayers.add(line.trim()));
        loadLines(MAIL, line -> {
            String[] p = line.split(Character.toString(F), -1);
            if (p.length < 5) return;
            try {
                mails.add(new Mail(p[0], p[1], p[2], Long.parseLong(p[3]), "1".equals(p[4])));
            } catch (NumberFormatException ignored) {}
        });
        loadLines(GROUPS, line -> {
            int sp = line.indexOf(F);
            if (sp < 0) return;
            String g = line.substring(0, sp);
            String[] members = line.substring(sp + 1).split(Character.toString(ChatProtocol.RS), -1);
            Set<String> set = groups.computeIfAbsent(g, k -> new LinkedHashSet<>());
            for (String m : members) if (!m.isEmpty()) set.add(m);
        });
        loadLines(READS, reads::add);
        loadLines(GROUP_MAIL, line -> {
            String[] p = line.split(Character.toString(F), -1);
            if (p.length < 7) return;
            try {
                groupMails.add(new GroupMail(p[0], p[1], p[2], p[3], p[4],
                        Long.parseLong(p[5]), "1".equals(p[6])));
            } catch (NumberFormatException ignored) {}
        });
        loadLines(GROUP_READS, line -> {
            int sp = line.indexOf(F);
            if (sp < 0) return;
            String id = line.substring(0, sp);
            String[] readers = line.substring(sp + 1).split(Character.toString(ChatProtocol.RS), -1);
            Set<String> set = groupReads.computeIfAbsent(id, k -> new LinkedHashSet<>());
            for (String r : readers) if (!r.isEmpty()) set.add(r);
        });
        loadLines(GROUP_SENDERS, line -> {
            int sp = line.indexOf(F);
            if (sp >= 0) groupMsgSenders.put(line.substring(0, sp), line.substring(sp + 1));
        });
        loadLines(GROUP_TYPES, line -> {
            String[] p = line.split(Character.toString(F), -1);
            if (p.length >= 2) {
                groupTypes.put(p[0], p[1]);
                groupOwners.put(p[0], p.length >= 3 ? p[2] : "");
            }
        });
        loadLines(GROUP_APPS, applications::add);
        loadLines(HISTORY, line -> {
            // new: kind F scope F sender F sentAt F seq F body ; legacy: kind F scope F sender F sentAt F body
            String[] p = line.split(Character.toString(F), 6);
            try {
                if (p.length >= 6 && p[4].matches("\\d+")) {
                    history.add(new Hist(p[0], p[1], p[2], p[5], Long.parseLong(p[3]), Long.parseLong(p[4])));
                } else {
                    String[] q = line.split(Character.toString(F), 5);
                    if (q.length < 5) return;
                    history.add(new Hist(q[0], q[1], q[2], q[4], Long.parseLong(q[3]), -1));
                }
            } catch (NumberFormatException ignored) {}
        });
        // Assign sequence numbers to legacy rows, then point nextSeq past the highest.
        long max = 0;
        for (int i = 0; i < history.size(); i++) {
            Hist h = history.get(i);
            long s = h.seq() > 0 ? h.seq() : i + 1;
            if (s != h.seq()) history.set(i, new Hist(h.kind(), h.scope(), h.sender(), h.body(), h.sentAt(), s));
            if (s > max) max = s;
        }
        nextSeq = Math.max(max + 1, history.size() + 1L);
    }

    /** Record a delivered chat message. Rolls are permanent: append one line, never rewrite. */
    public void addHistory(String kind, String scope, String sender, String body) {
        Hist h = new Hist(kind, scope, sender, cleanBody(body), System.currentTimeMillis(), nextSeq++);
        history.add(h);
        String line = String.join(Character.toString(F), h.kind(), h.scope(), h.sender(),
                Long.toString(h.sentAt()), Long.toString(h.seq()), h.body());
        try {
            Files.createDirectories(DIR);
            Files.writeString(HISTORY, line + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[meow] cannot append " + HISTORY.getFileName() + ": " + e.getMessage());
        }
    }

    /** Strip newlines and field delimiters so line-based .dat files never split a record. */
    private static String cleanBody(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').replace(F, ' ').replace('\u001e', ' ');
    }

    /** Last N messages for a scope newer than afterSeq (0 = from the beginning), oldest first. */
    public List<Hist> historyFor(String scope, int limit, long afterSeq) {
        List<Hist> out = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0 && out.size() < limit; i--) {
            Hist h = history.get(i);
            if (h.seq() > afterSeq && h.scope().equalsIgnoreCase(scope)) out.add(h);
        }
        java.util.Collections.reverse(out);
        return out;
    }

    /** Last N DM messages between two players (scope = "a|b") newer than afterSeq, oldest first. */
    public List<Hist> dmHistoryFor(String player, String peer, int limit, long afterSeq) {
        List<Hist> out = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0 && out.size() < limit; i--) {
            Hist h = history.get(i);
            if (h.seq() <= afterSeq || !ChatProtocol.K_DM.equals(h.kind())) continue;
            String[] p = h.scope().split("\\|", -1);
            if (p.length != 2) continue;
            boolean involves = (p[0].equalsIgnoreCase(player) && p[1].equalsIgnoreCase(peer))
                    || (p[1].equalsIgnoreCase(player) && p[0].equalsIgnoreCase(peer));
            if (involves) out.add(h);
        }
        java.util.Collections.reverse(out);
        return out;
    }

    private void loadLines(Path file, java.util.function.Consumer<String> sink) {
        if (!Files.isRegularFile(file)) return;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) sink.accept(line);
            }
        } catch (IOException e) {
            System.err.println("[meow] cannot read " + file.getFileName() + ": " + e.getMessage());
        }
    }

    private void saveKnown() {
        write(KNOWN, knownPlayers.stream().sorted().collect(Collectors.joining("\n")));
    }

    private void saveMail() {
        String body = mails.stream().map(m -> String.join(Character.toString(F),
                m.to(), m.from(), m.body(), Long.toString(m.sentAt()), m.read() ? "1" : "0"))
                .collect(Collectors.joining("\n"));
        write(MAIL, body);
    }

    private void saveGroups() {
        String body = groups.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + F + String.join(Character.toString(ChatProtocol.RS), e.getValue()))
                .collect(Collectors.joining("\n"));
        write(GROUPS, body);
    }

    private void saveReads() {
        write(READS, reads.stream().sorted().collect(Collectors.joining("\n")));
    }

    private void saveGroupMail() {
        String body = groupMails.stream().map(m -> String.join(Character.toString(F),
                m.group(), m.to(), m.from(), m.msgId(), m.body(),
                Long.toString(m.sentAt()), m.read() ? "1" : "0"))
                .collect(Collectors.joining("\n"));
        write(GROUP_MAIL, body);
    }

    private void saveGroupReads() {
        String body = groupReads.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + F + String.join(Character.toString(ChatProtocol.RS), e.getValue()))
                .collect(Collectors.joining("\n"));
        write(GROUP_READS, body);
    }

    private void saveGroupMsgSenders() {
        write(GROUP_SENDERS, groupMsgSenders.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + F + e.getValue())
                .collect(Collectors.joining("\n")));
    }

    private void saveGroupTypes() {
        write(GROUP_TYPES, groupTypes.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + F + e.getValue() + F + groupOwners.getOrDefault(e.getKey(), ""))
                .collect(Collectors.joining("\n")));
    }

    private void saveApps() {
        write(GROUP_APPS, applications.stream().sorted().collect(Collectors.joining("\n")));
    }

    private void write(Path file, String content) {
        try {
            Files.createDirectories(DIR);
            Files.writeString(file, content + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] cannot save " + file.getFileName() + ": " + e.getMessage());
        }
    }
}
