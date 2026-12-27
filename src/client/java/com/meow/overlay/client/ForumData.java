package com.meow.overlay.client;

import com.meow.overlay.MeowOverlay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Local persistent store for the Forum and Review views.
 * Line format (UTF-8, '\u001f' separated; body is always the last field):
 *   POST    \u001f id \u001f title \u001f category \u001f author \u001f createdAt \u001f status \u001f body
 *   COMMENT \u001f postId \u001f id \u001f author \u001f replyTo \u001f createdAt \u001f body
 */
public final class ForumData {
    private static final char F = '\u001f';
    private static final Path FILE = MeowOverlay.CONFIG_DIR.resolve("forum.dat");

    public enum Status { PENDING, APPROVED, REJECTED }

    public record Comment(String id, String author, String body, long createdAt, String replyTo) {}

    public record Post(String id, String title, String category, String author, String body,
                       long createdAt, Status status, List<Comment> comments) {}

    public static final List<String> CATEGORIES = List.of("综合", "攻略", "交易", "闲聊");

    private static final List<Post> posts = new ArrayList<>();

    private ForumData() {}

    public static synchronized void load() {
        if (!posts.isEmpty()) return;
        if (!Files.isRegularFile(FILE)) return;
        try {
            for (String line : Files.readAllLines(FILE, StandardCharsets.UTF_8)) {
                if (line.isEmpty()) continue;
                String[] p = line.split(Character.toString(F), -1);
                if (p.length < 2) continue;
                if ("POST".equals(p[0]) && p.length >= 8) {
                    Status st = parseStatus(p[6]);
                    posts.add(new Post(p[1], unesc(p[2]), unesc(p[3]), unesc(p[4]), unesc(p[7]),
                            parseLong(p[5]), st, new ArrayList<>()));
                } else if ("COMMENT".equals(p[0]) && p.length >= 7) {
                    Comment c = new Comment(p[2], unesc(p[3]), unesc(p[6]), parseLong(p[5]), unesc(p[4]));
                    for (int i = 0; i < posts.size(); i++) {
                        Post post = posts.get(i);
                        if (post.id().equals(p[1])) {
                            List<Comment> list = new ArrayList<>(post.comments());
                            list.add(c);
                            posts.set(i, new Post(post.id(), post.title(), post.category(),
                                    post.author(), post.body(), post.createdAt(), post.status(), list));
                            break;
                        }
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[meow] forum load failed: " + e.getMessage());
        }
    }

    public static synchronized List<Post> posts() {
        load();
        return List.copyOf(posts);
    }

    public static synchronized Post addPost(String title, String category, String author,
                                            String body, Status status) {
        load();
        Post post = new Post("p" + UUID.randomUUID().toString().substring(0, 8),
                title, category, author, body, System.currentTimeMillis(), status, new ArrayList<>());
        posts.add(post);
        save();
        return post;
    }

    /** Apply a post broadcast by the server; idempotent for the same author/title/time. */
    public static synchronized Post addSyncedPost(String id, String title, String category, String author,
                                                  String body, Status status, long createdAt) {
        load();
        for (Post p : posts) {
            if (p.id().equals(id) || (p.createdAt() == createdAt && p.author().equals(author)
                    && p.title().equals(title))) {
                return p;
            }
        }
        Post post = new Post(id, title, category, author, body, createdAt, status, new ArrayList<>());
        posts.add(post);
        save();
        return post;
    }

    /** Apply a server-broadcast comment; idempotent by author/body/time. */
    public static synchronized void addSyncedComment(String postId, String author, String body,
                                                     String replyTo, long createdAt) {
        load();
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (!p.id().equals(postId)) continue;
            for (Comment c : p.comments()) {
                if (c.createdAt() == createdAt && c.author().equals(author) && c.body().equals(body)) {
                    return;
                }
            }
            List<Comment> list = new ArrayList<>(p.comments());
            list.add(new Comment("c" + UUID.randomUUID().toString().substring(0, 8),
                    author, body, createdAt, replyTo == null ? "" : replyTo));
            posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                    p.createdAt(), p.status(), list));
            save();
            return;
        }
    }

    public static synchronized void addComment(String postId, String author, String body, String replyTo) {
        load();
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (!p.id().equals(postId)) continue;
            List<Comment> list = new ArrayList<>(p.comments());
            list.add(new Comment("c" + UUID.randomUUID().toString().substring(0, 8),
                    author, body, System.currentTimeMillis(), replyTo == null ? "" : replyTo));
            posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                    p.createdAt(), p.status(), list));
            save();
            return;
        }
    }

    /** Apply a server-broadcast status change; idempotent. */
    public static synchronized void setStatusSynced(String postId, Status status) {
        load();
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (!p.id().equals(postId) || p.status() == status) continue;
            posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                    p.createdAt(), status, p.comments()));
            save();
            return;
        }
    }

    public static synchronized void setStatus(String postId, Status status) {
        load();
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (!p.id().equals(postId)) continue;
            posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                    p.createdAt(), status, p.comments()));
            save();
            return;
        }
    }

    /** Clear local cache before applying an authoritative full sync from the server. */
    public static synchronized void clearLocal() {
        posts.clear();
        save();
    }

    private static void save() {
        List<String> out = new ArrayList<>();
        for (Post p : posts) {
            out.add(String.join(Character.toString(F), "POST", p.id(), esc(p.title()), esc(p.category()),
                    esc(p.author()), Long.toString(p.createdAt()), p.status().name(), esc(p.body())));
            for (Comment c : p.comments()) {
                out.add(String.join(Character.toString(F), "COMMENT", p.id(), c.id(), esc(c.author()),
                        esc(c.replyTo()), Long.toString(c.createdAt()), esc(c.body())));
            }
        }
        try {
            Files.createDirectories(FILE.getParent());
            Files.write(FILE, out, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] forum save failed: " + e.getMessage());
        }
    }

    private static Status parseStatus(String s) {
        try { return Status.valueOf(s); } catch (Exception e) { return Status.APPROVED; }
    }

    /** Escape backslashes, newlines and the field separator for single-line persistence. */
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\n", "\\n")
                .replace("\r", "\\r").replace(String.valueOf(F), "\\f");
    }

    private static String unesc(String s) {
        if (s == null || s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 'n') sb.append('\n');
                else if (n == 'r') sb.append('\r');
                else if (n == 'f') sb.append(F);
                else sb.append(n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
    }

    public static String time(long ms) {
        if (ms <= 0) return "";
        return new java.text.SimpleDateFormat("MM-dd HH:mm:ss").format(new java.util.Date(ms));
    }
}
