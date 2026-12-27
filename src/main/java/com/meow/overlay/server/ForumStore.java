package com.meow.overlay.server;

import com.meow.overlay.MeowOverlay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;

/**
 * Server-authoritative persistent store for forum posts, comments and review status.
 * Stored in config/meow-overlay/forum-server.dat; text fields are Base64-encoded so
 * multi-line bodies and separators can never corrupt the line-based format.
 */
public final class ForumStore {
    private static final Path FILE = MeowOverlay.CONFIG_DIR.resolve("forum-server.dat");
    private static final char F = '\u001f';
    private static final int MAX_POSTS = 1000;

    public record Comment(String id, String author, String body, long createdAt, String replyTo) {}
    public record Post(String id, String title, String category, String author, String body,
                       long createdAt, String status, List<Comment> comments) {}

    private final List<Post> posts = new ArrayList<>();
    private long seq = 0;

    public ForumStore() { load(); }

    public synchronized List<Post> posts(boolean includePending) {
        List<Post> out = new ArrayList<>();
        for (Post p : posts) {
            if (includePending || "APPROVED".equals(p.status())) {
                out.add(new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                        p.createdAt(), p.status(), List.copyOf(p.comments())));
            }
        }
        return out;
    }

    public synchronized boolean exists(String postId) {
        return find(postId) != null;
    }

    public synchronized Post addPost(String title, String category, String author, String body, String status) {
        long now = System.currentTimeMillis();
        String id = "p" + now + "-" + (++seq);
        Post p = new Post(id, title, category, author, body, now, status, new ArrayList<>());
        posts.add(p);
        while (posts.size() > MAX_POSTS) posts.remove(0);
        save();
        return p;
    }

    public synchronized boolean addComment(String postId, String author, String body, String replyTo) {
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (p.id().equals(postId)) {
                List<Comment> list = new ArrayList<>(p.comments());
                list.add(new Comment("c" + System.currentTimeMillis() + "-" + (++seq),
                        author, body, System.currentTimeMillis(), replyTo == null ? "" : replyTo));
                posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                        p.createdAt(), p.status(), list));
                save();
                return true;
            }
        }
        return false;
    }

    public synchronized boolean setStatus(String postId, String status) {
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            if (p.id().equals(postId)) {
                if (status.equals(p.status())) return true;
                posts.set(i, new Post(p.id(), p.title(), p.category(), p.author(), p.body(),
                        p.createdAt(), status, p.comments()));
                save();
                return true;
            }
        }
        return false;
    }

    private Post find(String id) {
        for (Post p : posts) if (p.id().equals(id)) return p;
        return null;
    }

    private void load() {
        if (!Files.isRegularFile(FILE)) return;
        try {
            for (String line : Files.readAllLines(FILE, StandardCharsets.UTF_8)) {
                if (line.isEmpty()) continue;
                String[] p = line.split(Character.toString(F), -1);
                if ("POST".equals(p[0]) && p.length >= 8) {
                    String id = p[1];
                    List<Comment> cs = new ArrayList<>();
                    for (Post existing : posts) {
                        if (existing.id().equals(id)) { cs.addAll(existing.comments()); break; }
                    }
                    posts.add(new Post(id, dec(p[5]), dec(p[6]), p[2], dec(p[7]),
                            parseLong(p[3]), p[4], cs));
                } else if ("COMMENT".equals(p[0]) && p.length >= 7) {
                    Post target = find(p[1]);
                    if (target == null) continue;
                    List<Comment> cs = new ArrayList<>(target.comments());
                    cs.add(new Comment(p[2], p[3], dec(p[6]), parseLong(p[4]), dec(p[5])));
                    for (int i = 0; i < posts.size(); i++) {
                        if (posts.get(i).id().equals(p[1])) {
                            Post o = posts.get(i);
                            posts.set(i, new Post(o.id(), o.title(), o.category(), o.author(),
                                    o.body(), o.createdAt(), o.status(), cs));
                            break;
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[meow] forum-server load failed: " + e.getMessage());
        }
    }

    private void save() {
        List<String> out = new ArrayList<>();
        for (Post p : posts) {
            out.add(String.join(Character.toString(F), "POST", p.id(), p.author(),
                    Long.toString(p.createdAt()), p.status(),
                    enc(p.title()), enc(p.category()), enc(p.body())));
            for (Comment c : p.comments()) {
                out.add(String.join(Character.toString(F), "COMMENT", p.id(), c.id(), c.author(),
                        Long.toString(c.createdAt()), enc(c.replyTo()), enc(c.body())));
            }
        }
        try {
            Files.createDirectories(FILE.getParent());
            Files.write(FILE, out, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[meow] forum-server save failed: " + e.getMessage());
        }
    }

    private static String enc(String s) {
        if (s == null) s = "";
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String s) {
        try {
            return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
    }
}
