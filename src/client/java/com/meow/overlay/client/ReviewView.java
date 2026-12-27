package com.meow.overlay.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Review feature registered into the "功能" view.
 * Business rules are intentionally suspended; provides queue, approve/reject,
 * status display and basic filtering so rules can be plugged in later.
 */
public final class ReviewView implements OverlayFeature {
    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_DIM = 0xFF7E8B8C;
    private static final int C_PANEL = 0xFF1A2426;
    private static final int C_WARN = 0xFFFF6B6B;

    private static final List<String> FILTERS = List.of("全部", "待审核", "已通过", "已驳回");

    private static final ReviewView INSTANCE = new ReviewView();

    static { FeatureRegistry.register(INSTANCE); }

    public static ReviewView instance() { return INSTANCE; }

    private String filter = "待审核";
    private String openId = null;
    private int scroll = 0;
    private int filterX, filterY, filterW = 44, filterH = 14;
    private int backX, backY, backW = 40, backH = 14;
    private int detailApproveX, detailApproveY, detailRejectX, detailRejectY;
    private final List<int[]> approveBtns = new ArrayList<>();
    private final List<int[]> rejectBtns = new ArrayList<>();
    private final List<String> actionPostIds = new ArrayList<>();
    private final List<int[]> rowRects = new ArrayList<>();

    @Override public String id() { return "review"; }
    @Override public String label() { return "审核"; }
    @Override public String placeholder() { return "审核视图：在列表中选择条目并执行通过 / 驳回"; }
    @Override public void onShow() { ForumData.load(); MeowNetwork.requestForumList(); }

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, OverlayLayout L) {
        if (openId != null) { drawDetail(c, mouseX, mouseY, L); return; }
        var tr = MinecraftClient.getInstance().textRenderer;
        c.fill(L.mx(), L.my(), L.mx() + L.mw(), L.my() + 30, 0xFF202C2E);
        c.fill(L.mx(), L.my() + 30, L.mx() + L.mw(), L.my() + 31, 0xFF2A3A3C);
        c.drawTextWithShadow(tr, "审核", L.mx() + 16, L.my() + 10, 0xFFFFFFFF);
        c.drawTextWithShadow(tr, "待审核 " + count(ForumData.Status.PENDING) + " 项",
                L.mx() + 16 + tr.getWidth("审核") + 12, L.my() + 11, C_DIM);
        c.drawTextWithShadow(tr, "业务规则待补充", L.mx() + L.mw() - 96, L.my() + 11, 0xFF8C7E5A);

        // filter row inside the right-hand draw area
        int fx = L.mx() + 12;
        filterY = L.my() + 36;
        int fy = filterY;
        for (String f : FILTERS) {
            boolean sel = f.equals(filter);
            filterX = fx;
            button(c, fx, fy, filterW, filterH, f + " " + countFor(f),
                    mouseX, mouseY, sel ? 0xFF2E5A52 : 0xFF243835);
            fx += filterW + 4;
        }

        int top = L.my() + 60;
        int bottom = L.by() - 8;
        List<ForumData.Post> items = visible();
        int rowH = 46;
        int visible = Math.max(1, (bottom - top) / rowH);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, items.size() - visible)));
        approveBtns.clear(); rejectBtns.clear(); actionPostIds.clear(); rowRects.clear();
        int y = top;
        for (int i = scroll; i < items.size() && i < scroll + visible; i++) {
            ForumData.Post p = items.get(i);
            boolean hover = hit(mouseX, mouseY, L.mx() + 10, y, L.mw() - 20, rowH - 3);
            c.fill(L.mx() + 10, y, L.mx() + L.mw() - 10, y + rowH - 3,
                    hover ? 0xFF243234 : C_PANEL);
            c.drawTextWithShadow(tr, clip(p.title(), (L.mw() - 120) / 6), L.mx() + 18, y + 5, 0xFFFFFFFF);
            String st = statusText(p.status());
            int stColor = p.status() == ForumData.Status.PENDING ? 0xFFFFD479
                    : p.status() == ForumData.Status.APPROVED ? C_ACCENT : C_WARN;
            c.drawTextWithShadow(tr, "[" + st + "]", L.mx() + L.mw() - 60, y + 5, stColor);
            c.drawTextWithShadow(tr, p.author() + " · [" + p.category() + "] · "
                    + ForumData.time(p.createdAt()), L.mx() + 18, y + 20, C_DIM);
            c.drawTextWithShadow(tr, clip(p.body(), (L.mw() - 140) / 6), L.mx() + 18, y + 32, 0xFF9AA5B1);
            if (p.status() == ForumData.Status.PENDING) {
                int rw = 40, aw = 40, bh = 14;
                int rx = L.mx() + L.mw() - rw - 14, ry = y + 24;
                int ax = rx - aw - 6;
                button(c, ax, ry, aw, bh, "通过", mouseX, mouseY, 0xFF2E5A52);
                button(c, rx, ry, rw, bh, "驳回", mouseX, mouseY, 0xFF3A2020);
                approveBtns.add(new int[]{ax, ry, aw, bh});
                rejectBtns.add(new int[]{rx, ry, rw, bh});
                actionPostIds.add(p.id());
            }
            rowRects.add(new int[]{L.mx() + 10, y, L.mw() - 20, rowH - 3});
            y += rowH;
        }
        if (items.isEmpty()) {
            c.drawTextWithShadow(tr, "暂无「" + filter + "」条目", L.mx() + 16, top + 4, C_DIM);
        }
    }

    private void drawDetail(DrawContext c, int mouseX, int mouseY, OverlayLayout L) {
        var tr = MinecraftClient.getInstance().textRenderer;
        ForumData.Post p = find(openId);
        if (p == null) { openId = null; return; }
        c.fill(L.mx(), L.my(), L.mx() + L.mw(), L.my() + 30, 0xFF202C2E);
        c.fill(L.mx(), L.my() + 30, L.mx() + L.mw(), L.my() + 31, 0xFF2A3A3C);
        backX = L.mx() + 12; backY = L.my() + 8;
        button(c, backX, backY, backW, backH, "返回", mouseX, mouseY, 0xFF243835);
        c.drawTextWithShadow(tr, "审核详情", backX + backW + 12, L.my() + 11, 0xFFFFFFFF);
        String st = statusText(p.status());
        int stColor = p.status() == ForumData.Status.PENDING ? 0xFFFFD479
                : p.status() == ForumData.Status.APPROVED ? C_ACCENT : C_WARN;
        c.drawTextWithShadow(tr, "[" + st + "]", L.mx() + L.mw() - 60, L.my() + 11, stColor);

        int y = L.my() + 42;
        c.drawTextWithShadow(tr, clip(p.title(), (L.mw() - 32) / 6), L.mx() + 16, y, 0xFFFFFFFF);
        y += 16;
        c.drawTextWithShadow(tr, p.author() + " · " + MeowNetwork.forumCategoryLabel(p.category())
                + " · " + ForumData.time(p.createdAt()), L.mx() + 16, y, C_DIM);
        y += 18;
        c.fill(L.mx() + 12, y, L.mx() + L.mw() - 12, y + 1, 0xFF2A3A3C);
        y += 10;
        for (String line : wrap(tr, p.body(), L.mw() - 32)) {
            if (y + 12 > L.by() - 8) break;
            c.drawTextWithShadow(tr, line, L.mx() + 16, y, 0xFFD8E2E2);
            y += 12;
        }
        y += 8;
        if (!p.comments().isEmpty()) {
            c.drawTextWithShadow(tr, "评论 (" + p.comments().size() + ")", L.mx() + 16, y, C_ACCENT);
            y += 16;
            for (ForumData.Comment cm : p.comments()) {
                if (y + 26 > L.by() - 8) break;
                c.drawTextWithShadow(tr, cm.author() + " · " + ForumData.time(cm.createdAt()),
                        L.mx() + 18, y, C_ACCENT);
                y += 12;
                for (String line : wrap(tr, cm.body(), L.mw() - 48)) {
                    if (y + 12 > L.by() - 8) break;
                    c.drawTextWithShadow(tr, line, L.mx() + 18, y, 0xFF9AA5B1);
                    y += 12;
                }
                y += 6;
            }
        }
        if (p.status() == ForumData.Status.PENDING) {
            int rw = 44, aw = 44, bh = 16;
            int ry = L.by() - bh - 12;
            detailRejectX = L.mx() + L.mw() - rw - 14;
            detailApproveX = detailRejectX - aw - 6;
            detailApproveY = ry; detailRejectY = ry;
            button(c, detailApproveX, ry, aw, bh, "通过", mouseX, mouseY, 0xFF2E5A52);
            button(c, detailRejectX, ry, rw, bh, "驳回", mouseX, mouseY, 0xFF3A2020);
        }
    }

    private ForumData.Post find(String id) {
        for (ForumData.Post p : ForumData.posts()) if (p.id().equals(id)) return p;
        return null;
    }

    @Override
    public boolean mouseClicked(double mx, double my, OverlayLayout L,
                                String me, Consumer<String> feedback) {
        if (openId != null) {
            if (hit(mx, my, backX, backY, backW, backH)) { openId = null; return true; }
            if (hit(mx, my, detailApproveX, detailApproveY, 44, 16)) {
                MeowNetwork.submitForumStatus(openId, ForumData.Status.APPROVED);
                feedback.accept("已提交审核请求"); openId = null; return true;
            }
            if (hit(mx, my, detailRejectX, detailRejectY, 44, 16)) {
                MeowNetwork.submitForumStatus(openId, ForumData.Status.REJECTED);
                feedback.accept("已提交审核请求"); openId = null; return true;
            }
            return true;
        }
        for (int i = 0; i < actionPostIds.size(); i++) {
            String pid = actionPostIds.get(i);
            int[] a = approveBtns.get(i), r = rejectBtns.get(i);
            if (hit(mx, my, a[0], a[1], a[2], a[3])) {
                MeowNetwork.submitForumStatus(pid, ForumData.Status.APPROVED);
                feedback.accept("已提交审核请求");
                return true;
            }
            if (hit(mx, my, r[0], r[1], r[2], r[3])) {
                MeowNetwork.submitForumStatus(pid, ForumData.Status.REJECTED);
                feedback.accept("已提交审核请求");
                return true;
            }
        }
        int fx = L.mx() + 12;
        for (String f : FILTERS) {
            if (hit(mx, my, fx, filterY, filterW, filterH)) {
                filter = f; scroll = 0; return true;
            }
            fx += filterW + 4;
        }
        for (int i = 0; i < rowRects.size(); i++) {
            int[] r = rowRects.get(i);
            if (hit(mx, my, r[0], r[1], r[2], r[3])) {
                List<ForumData.Post> items = visible();
                int idx = scroll + i;
                if (idx >= 0 && idx < items.size()) {
                    openId = items.get(idx).id();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double amount, OverlayLayout L) {
        if (mx < L.mx() || openId != null) return false;
        int visible = Math.max(1, (L.by() - (L.my() + 60)) / 46);
        scroll = Math.max(0, Math.min(Math.max(0, visible().size() - visible),
                scroll + (int) amount));
        return true;
    }

    private List<ForumData.Post> visible() {
        List<ForumData.Post> out = new ArrayList<>();
        for (ForumData.Post p : ForumData.posts()) {
            if ("全部".equals(filter) || statusText(p.status()).equals(filter)) out.add(p);
        }
        out.sort((a, b) -> Long.compare(b.createdAt(), a.createdAt()));
        return out;
    }

    private static int count(ForumData.Status s) {
        int n = 0;
        for (ForumData.Post p : ForumData.posts()) if (p.status() == s) n++;
        return n;
    }

    private static int countFor(String f) {
        if ("全部".equals(f)) return ForumData.posts().size();
        for (ForumData.Status s : ForumData.Status.values()) {
            if (statusText(s).equals(f)) return count(s);
        }
        return 0;
    }

    private static String statusText(ForumData.Status s) {
        return switch (s) {
            case PENDING -> "待审核";
            case APPROVED -> "已通过";
            case REJECTED -> "已驳回";
        };
    }

    private static void button(DrawContext c, int x, int y, int w, int h, String s,
                               int mx, int my, int bg) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        c.fill(x, y, x + w, y + h, hover ? 0xFF4A5A55 : bg);
        c.drawCenteredTextWithShadow(MinecraftClient.getInstance().textRenderer,
                s, x + w / 2, y + (h - 8) / 2, bg == C_WARN ? C_WARN : C_ACCENT);
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String clip(String s, int maxChars) {
        if (s == null) return "";
        return s.length() > maxChars ? s.substring(0, Math.max(0, maxChars - 1)) + "…" : s;
    }

    private static List<String> wrap(TextRenderer tr, String text, int maxW) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) { out.add(""); return out; }
        StringBuilder cur = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (ch == '\n') { out.add(cur.toString()); cur.setLength(0); continue; }
            if (tr.getWidth(cur.toString() + ch) > maxW && cur.length() > 0) {
                out.add(cur.toString()); cur.setLength(0);
            }
            cur.append(ch);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }
}
