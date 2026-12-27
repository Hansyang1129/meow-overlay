package com.meow.overlay.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Forum view: server-configured bilingual categories, post list, compose form, detail, comments & replies. */
public final class ForumView {
    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_DIM = 0xFF7E8B8C;
    private static final int C_PANEL = 0xFF1A2426;
    private static final int C_ROW_SEL = 0xFF2C4A45;
    private static final int C_WARN = 0xFFFF6B6B;

    private enum Mode { LIST, DETAIL, COMPOSE }

    private final OverlayScreen host;
    private String category = "全部";
    private String composeCategory = "综合";
    private String sort = "最新";
    private Mode mode = Mode.LIST;
    private String openPostId = null;
    private String replyTo = "";
    private TextFieldWidget titleField;
    /** Native MC text field as the IME-capable input proxy for the body editor. */
    private TextFieldWidget bodyField;
    /** Confirmed lines (each ends with '\n'); the active line lives in bodyField. */
    private final StringBuilder bodyLines = new StringBuilder();
    private boolean bodyFocused = false;
    private int bodyScroll = 0;
    private int scroll = 0;
    private int detailScroll = 0;

    // click targets
    private int catX, catY, catW, catH = 22;
    private int sortX, sortY, sortW = 40, sortH = 14;
    private int composeX, composeY, composeW = 52, composeH = 14;
    private int backX, backY, backW = 40, backH = 14;
    private int publishX, publishY, publishW = 44, publishH = 14;
    private int submitX, submitY, submitW = 56, submitH = 14;
    private int ccX, ccY, ccW = 96, ccH = 14;
    private int titleFieldX, titleFieldY, titleFieldW, titleFieldH = 20;
    private int bodyBoxX, bodyBoxY, bodyBoxW, bodyBoxH;
    private final List<int[]> postRows = new ArrayList<>();
    private final List<int[]> commentRows = new ArrayList<>();

    public ForumView(OverlayScreen host) { this.host = host; }

    public void onShow() { ForumData.load(); MeowNetwork.requestForumList(); syncCategories(); }
    /** Called when switching away from the forum tab so hidden widgets never keep focus. */
    public void onHide() { bodyFocused = false; removeTitleField(); }
    public boolean isComposing() { return mode == Mode.COMPOSE; }
    public boolean isBodyFocused() { return bodyFocused; }
    /** Bottom input box is only used for comments in post detail view. */
    public boolean needsBottomInput() { return mode == Mode.DETAIL; }

    private void syncCategories() {
        List<String> names = MeowNetwork.forumCategoryNames();
        if (!names.contains(composeCategory)) composeCategory = names.isEmpty() ? "综合" : names.get(0);
    }

    private void ensureTitleField(OverlayLayout L) {
        var tr = MinecraftClient.getInstance().textRenderer;
        titleFieldX = L.mx() + 56; titleFieldY = L.my() + 38;
        titleFieldW = L.mw() - 68;
        if (titleField == null) {
            titleField = new TextFieldWidget(tr, titleFieldX, titleFieldY, titleFieldW, titleFieldH, Text.literal(""));
            titleField.setMaxLength(64);
            titleField.setPlaceholder(Text.literal("输入帖子标题"));
            host.addWidget(titleField);
            host.focusWidget(titleField);
        } else {
            titleField.setX(titleFieldX);
            titleField.setY(titleFieldY);
            titleField.setWidth(titleFieldW);
        }
        if (bodyField == null) {
            // Plain visible TextFieldWidget: identical IME path to titleField, renders active line.
            bodyField = new TextFieldWidget(tr, 0, 0, 10, 14, Text.literal(""));
            bodyField.setMaxLength(2000);
            bodyField.setPlaceholder(Text.literal("在此输入正文…"));
            host.addWidget(bodyField);
            bodyField.setFocused(false);
        }
    }

    private void removeTitleField() {
        if (titleField != null) {
            host.removeWidget(titleField);
            titleField = null;
        }
        if (bodyField != null) {
            host.removeWidget(bodyField);
            bodyField = null;
        }
    }

    private String bodyText() {
        return bodyLines.toString() + (bodyField == null ? "" : bodyField.getText());
    }

    public String placeholder() {
        return switch (mode) {
            case COMPOSE -> "在标题 / 正文框内直接输入";
            case DETAIL -> replyTo.isEmpty() ? "评论些啥捏" : "回复 " + replyTo + "：";
            case LIST -> "选择帖子查看详情，或点「发帖」";
        };
    }

    public void render(DrawContext c, int mouseX, int mouseY, OverlayLayout L) {
        var tr = MinecraftClient.getInstance().textRenderer;
        drawCategorySidebar(c, mouseX, mouseY, L, tr);
        c.fill(L.mx(), L.my(), L.mx() + L.mw(), L.my() + 30, 0xFF202C2E);
        c.fill(L.mx(), L.my() + 30, L.mx() + L.mw(), L.my() + 31, 0xFF2A3A3C);

        switch (mode) {
            case LIST -> drawList(c, mouseX, mouseY, L, tr);
            case DETAIL -> drawDetail(c, mouseX, mouseY, L, tr);
            case COMPOSE -> drawCompose(c, mouseX, mouseY, L, tr);
        }
    }

    private List<String> categoryList() {
        List<String> out = new ArrayList<>();
        out.add("全部");
        out.addAll(MeowNetwork.forumCategoryNames());
        return out;
    }

    private void drawCategorySidebar(DrawContext c, int mouseX, int mouseY, OverlayLayout L, TextRenderer tr) {
        int top = L.sy() + L.tabH();
        c.fill(L.sx(), top, L.sx() + L.sw(), L.sy() + L.sh(), C_PANEL);
        c.drawTextWithShadow(tr, "分类", L.sx() + 12, top + 9, C_ACCENT);
        c.fill(L.sx() + 8, top + 22, L.sx() + L.sw() - 8, top + 23, 0xFF2A3A3C);
        catX = L.sx() + 8; catY = top + 26; catW = L.sw() - 16;
        List<String> cats = categoryList();
        int y = catY;
        for (String cat : cats) {
            boolean sel = cat.equals(category);
            boolean hover = hit(mouseX, mouseY, catX, y, catW, catH - 2);
            c.fill(catX, y, catX + catW, y + catH - 2, sel ? C_ROW_SEL : (hover ? 0xFF243234 : C_PANEL));
            c.drawTextWithShadow(tr, clip(MeowNetwork.forumCategoryLabel(cat), (catW - 24) / 6),
                    catX + 10, y + 6, sel ? 0xFFFFFFFF : 0xC8D2D2);
            if (sel) c.drawTextWithShadow(tr, "▸", catX + catW - 14, y + 6, C_ACCENT);
            y += catH;
        }
        c.drawTextWithShadow(tr, "帖子 " + visiblePosts().size() + " 条",
                L.sx() + 12, L.sy() + L.sh() - 16, C_DIM);
    }

    private List<ForumData.Post> visiblePosts() {
        List<ForumData.Post> out = new ArrayList<>();
        for (ForumData.Post p : ForumData.posts()) {
            if (p.status() != ForumData.Status.APPROVED) continue;
            if (!"全部".equals(category) && !category.equals(p.category())) continue;
            out.add(p);
        }
        if ("最热".equals(sort)) {
            out.sort((a, b) -> {
                int cmp = Integer.compare(b.comments().size(), a.comments().size());
                return cmp != 0 ? cmp : Long.compare(b.createdAt(), a.createdAt());
            });
        } else {
            out.sort((a, b) -> Long.compare(b.createdAt(), a.createdAt()));
        }
        return out;
    }

    private void drawList(DrawContext c, int mouseX, int mouseY, OverlayLayout L, TextRenderer tr) {
        removeTitleField();
        c.drawTextWithShadow(tr, "论坛", L.mx() + 16, L.my() + 10, 0xFFFFFFFF);
        sortX = L.mx() + L.mw() - sortW - composeW - 28;
        sortY = L.my() + 8;
        button(c, sortX, sortY, sortW, sortH, "最热".equals(sort) ? "最热●" : "最热", mouseX, mouseY, 0xFF243835);
        composeX = L.mx() + L.mw() - composeW - 12;
        composeY = L.my() + 8;
        boolean canPost = MeowNetwork.forumCanPost();
        button(c, composeX, composeY, composeW, composeH, "发帖",
                mouseX, mouseY, canPost ? 0xFF2E5A52 : 0xFF3A3630);
        c.drawTextWithShadow(tr, "最新", sortX - 44, L.my() + 11, "最新".equals(sort) ? C_ACCENT : C_DIM);
        if (!canPost) {
            c.drawTextWithShadow(tr, "当前服务器仅 OP 可发帖", L.mx() + 16, L.my() + 11, 0xFF8C7E5A);
        }

        int top = L.my() + 36;
        int bottom = L.by() - 8;
        List<ForumData.Post> posts = visiblePosts();
        int rowH = 38;
        int visible = Math.max(1, (bottom - top) / rowH);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, posts.size() - visible)));
        postRows.clear();
        int y = top;
        for (int i = scroll; i < posts.size() && i < scroll + visible; i++) {
            ForumData.Post p = posts.get(i);
            boolean hover = hit(mouseX, mouseY, L.mx() + 10, y, L.mw() - 20, rowH - 3);
            c.fill(L.mx() + 10, y, L.mx() + L.mw() - 10, y + rowH - 3,
                    hover ? 0xFF243234 : C_PANEL);
            c.drawTextWithShadow(tr, clip(p.title(), (L.mw() - 120) / 6), L.mx() + 18, y + 5, 0xFFFFFFFF);
            c.drawTextWithShadow(tr, MeowNetwork.forumCategoryLabel(p.category()),
                    L.mx() + L.mw() - 120, y + 5, C_ACCENT);
            c.drawTextWithShadow(tr, p.author() + " · " + ForumData.time(p.createdAt())
                    + " · 评论 " + p.comments().size(), L.mx() + 18, y + 20, C_DIM);
            postRows.add(new int[]{L.mx() + 10, y, L.mw() - 20, rowH - 3});
            y += rowH;
        }
        if (posts.isEmpty()) {
            c.drawTextWithShadow(tr, "暂无帖子，点「发帖」开始", L.mx() + 16, top + 4, C_DIM);
        }
    }

    private void drawDetail(DrawContext c, int mouseX, int mouseY, OverlayLayout L, TextRenderer tr) {
        removeTitleField();
        ForumData.Post p = find(openPostId);
        if (p == null) { mode = Mode.LIST; return; }
        backX = L.mx() + 12; backY = L.my() + 8;
        button(c, backX, backY, backW, backH, "返回", mouseX, mouseY, 0xFF243835);
        c.drawTextWithShadow(tr, "帖子详情", backX + backW + 12, L.my() + 11, 0xFFFFFFFF);
        c.drawTextWithShadow(tr, MeowNetwork.forumCategoryLabel(p.category()),
                L.mx() + L.mw() - 130, L.my() + 11, C_ACCENT);

        int top = L.my() + 36;
        int bottom = L.by() - 8;
        int y = top - detailScroll;
        c.drawTextWithShadow(tr, clip(p.title(), (L.mw() - 32) / 6), L.mx() + 16, y, 0xFFFFFFFF);
        y += 14;
        c.drawTextWithShadow(tr, p.author() + " · " + ForumData.time(p.createdAt()), L.mx() + 16, y, C_DIM);
        y += 16;
        for (String line : wrap(tr, p.body(), L.mw() - 32)) {
            c.drawTextWithShadow(tr, line, L.mx() + 16, y, 0xFFD8E2E2);
            y += 12;
        }
        y += 8;
        c.fill(L.mx() + 12, y, L.mx() + L.mw() - 12, y + 1, 0xFF2A3A3C);
        y += 8;
        c.drawTextWithShadow(tr, "评论 (" + p.comments().size() + ")", L.mx() + 16, y, C_ACCENT);
        y += 16;

        commentRows.clear();
        for (int ci = 0; ci < p.comments().size(); ci++) {
            ForumData.Comment cm = p.comments().get(ci);
            int ch = 14 + wrap(tr, cm.body(), L.mw() - 48).size() * 12 + 8;
            if (y > bottom) break;
            if (y + ch >= top) {
                boolean hover = hit(mouseX, mouseY, L.mx() + 12, y, L.mw() - 24, ch);
                c.fill(L.mx() + 12, y, L.mx() + L.mw() - 12, y + ch,
                        hover ? 0xFF243234 : C_PANEL);
                String head = cm.author() + (cm.replyTo().isEmpty() ? "" : " → " + cm.replyTo())
                        + " · " + ForumData.time(cm.createdAt());
                c.drawTextWithShadow(tr, head, L.mx() + 18, y + 3, C_ACCENT);
                int ly = y + 17;
                for (String line : wrap(tr, cm.body(), L.mw() - 48)) {
                    c.drawTextWithShadow(tr, line, L.mx() + 18, ly, 0xFFD8E2E2);
                    ly += 12;
                }
                commentRows.add(new int[]{L.mx() + 12, y, L.mw() - 24, ch, ci});
            }
            y += ch + 2;
        }
        if (p.comments().isEmpty() && y < bottom) {
            c.drawTextWithShadow(tr, "暂无评论", L.mx() + 16, y, C_DIM);
        }
    }

    private void drawCompose(DrawContext c, int mouseX, int mouseY, OverlayLayout L, TextRenderer tr) {
        syncCategories();
        ensureTitleField(L);
        backX = L.mx() + 12; backY = L.my() + 8;
        button(c, backX, backY, backW, backH, "返回", mouseX, mouseY, 0xFF243835);
        int titleX = backX + backW + 12;
        c.drawTextWithShadow(tr, "发帖", titleX, L.my() + 11, 0xFFFFFFFF);
        ccX = titleX + tr.getWidth("发帖") + 10; ccY = L.my() + 8;
        ccW = Math.min(140, Math.max(96, tr.getWidth(MeowNetwork.forumCategoryLabel(composeCategory)) + 14));
        button(c, ccX, ccY, ccW, ccH,
                MeowNetwork.forumCategoryLabel(composeCategory), mouseX, mouseY, 0xFF243835);

        publishX = L.mx() + L.mw() - publishW - 12; publishY = L.my() + 8;
        button(c, publishX, publishY, publishW, publishH, "发布", mouseX, mouseY, 0xFF2E5A52);
        submitX = publishX - submitW - 6; submitY = L.my() + 8;
        button(c, submitX, submitY, submitW, submitH, "提交审核", mouseX, mouseY, 0xFF4A3E22);

        // Title input
        c.drawTextWithShadow(tr, "标题:", L.mx() + 16, titleFieldY + 6, C_DIM);
        titleField.render(c, mouseX, mouseY, 0);

        // Multi-line body editor
        c.drawTextWithShadow(tr, "正文:", L.mx() + 16, L.my() + 68, C_DIM);
        bodyBoxX = L.mx() + 14; bodyBoxY = L.my() + 82;
        bodyBoxW = L.mw() - 28; bodyBoxH = L.by() - bodyBoxY - 8;
        c.fill(bodyBoxX, bodyBoxY, bodyBoxX + bodyBoxW, bodyBoxY + bodyBoxH, 0xFF121A1C);
        c.fill(bodyBoxX, bodyBoxY, bodyBoxX + bodyBoxW, bodyBoxY + 1,
                bodyFocused ? C_ACCENT : 0xFF2A3A3C);
        c.fill(bodyBoxX, bodyBoxY + bodyBoxH - 1, bodyBoxX + bodyBoxW, bodyBoxY + bodyBoxH, 0xFF2A3A3C);
        c.fill(bodyBoxX, bodyBoxY, bodyBoxX + 1, bodyBoxY + bodyBoxH, 0xFF2A3A3C);
        c.fill(bodyBoxX + bodyBoxW - 1, bodyBoxY, bodyBoxX + bodyBoxW, bodyBoxY + bodyBoxH, 0xFF2A3A3C);

        int ly = bodyBoxY + 6;
        List<String> prevLines = wrap(tr, bodyLines.toString(), bodyBoxW - 16);
        // Reserve the bottom row of the box for the active input field; never let it scroll out of view.
        int maxPrevRows = Math.max(0, (bodyBoxH - 28) / 12);
        int maxBodyScroll = Math.max(0, prevLines.size() - maxPrevRows);
        bodyScroll = Math.max(0, Math.min(maxBodyScroll, bodyScroll));
        int startRow = Math.max(0, prevLines.size() - maxPrevRows - bodyScroll);
        int endRow = Math.min(prevLines.size(), startRow + maxPrevRows);
        for (int i = startRow; i < endRow; i++) {
            c.drawTextWithShadow(tr, prevLines.get(i), bodyBoxX + 8, ly, 0xFFD8E2E2);
            ly += 12;
        }
        if (bodyField != null) {
            bodyField.setX(bodyBoxX + 8);
            bodyField.setY(ly);
            bodyField.setWidth(bodyBoxW - 16);
            bodyField.render(c, mouseX, mouseY, 0);
        }
        String hint = prevLines.size() > maxPrevRows
                ? "滚轮翻看上文 · Shift+Enter 换行" : "Shift+Enter 换行";
        c.drawTextWithShadow(tr, hint,
                bodyBoxX + bodyBoxW - tr.getWidth(hint) - 2, bodyBoxY + bodyBoxH + 6, C_DIM);
    }

    public boolean mouseClicked(double mx, double my, OverlayLayout L,
                                String me, Consumer<String> feedback) {
        if (mode == Mode.COMPOSE) {
            if (hit(mx, my, backX, backY, backW, backH)) { exitCompose(); return true; }
            if (hit(mx, my, ccX, ccY, ccW, ccH)) {
                List<String> names = MeowNetwork.forumCategoryNames();
                if (names.isEmpty()) return true;
                int i = names.indexOf(composeCategory);
                composeCategory = names.get(((i < 0 ? 0 : i + 1)) % names.size());
                return true;
            }
            if (hit(mx, my, publishX, publishY, publishW, publishH)) {
                publish(ForumData.Status.APPROVED, me, feedback); return true;
            }
            if (hit(mx, my, submitX, submitY, submitW, submitH)) {
                publish(ForumData.Status.PENDING, me, feedback); return true;
            }
            boolean titleHit = titleField != null
                    && hit(mx, my, titleFieldX, titleFieldY, titleFieldW, titleFieldH);
            bodyFocused = !titleHit && hit(mx, my, bodyBoxX, bodyBoxY, bodyBoxW, bodyBoxH);
            if (bodyFocused) bodyScroll = 0; // snap back to the active line when clicking the body
            host.focusWidget(bodyFocused ? bodyField : (titleHit ? titleField : null));
            return bodyFocused || titleHit;
        }
        if (mode == Mode.LIST) {
            if (hit(mx, my, composeX, composeY, composeW, composeH)) {
                if (!MeowNetwork.forumCanPost()) {
                    feedback.accept("当前服务器仅 OP 可发帖");
                    return true;
                }
                mode = Mode.COMPOSE; bodyLines.setLength(0);
                if (bodyField != null) bodyField.setText("");
                replyTo = "";
                bodyFocused = false; return true;
            }
            if (hit(mx, my, sortX, sortY, sortW, sortH)) {
                sort = "最热".equals(sort) ? "最新" : "最热"; return true;
            }
        } else if (mode == Mode.DETAIL) {
            if (hit(mx, my, backX, backY, backW, backH)) { mode = Mode.LIST; replyTo = ""; return true; }
            for (int i = 0; i < commentRows.size(); i++) {
                int[] r = commentRows.get(i);
                if (hit(mx, my, r[0], r[1], r[2], r[3])) {
                    ForumData.Post p = find(openPostId);
                    int srcIdx = r.length > 4 ? r[4] : i;
                    if (p != null && srcIdx >= 0 && srcIdx < p.comments().size()) {
                        replyTo = p.comments().get(srcIdx).author();
                        return true;
                    }
                }
            }
        }
        // category sidebar (always active)
        if (mx >= catX && mx < catX + catW && my >= catY) {
            int idx = (int) ((my - catY) / catH);
            List<String> cats = categoryList();
            if (idx >= 0 && idx < cats.size()) {
                category = cats.get(idx);
                if (!"全部".equals(category)) composeCategory = category;
                mode = Mode.LIST; scroll = 0; return true;
            }
        }
        if (mode == Mode.LIST) {
            for (int i = 0; i < postRows.size(); i++) {
                int[] r = postRows.get(i);
                if (hit(mx, my, r[0], r[1], r[2], r[3])) {
                    List<ForumData.Post> ps = visiblePosts();
                    if (i < ps.size()) {
                        openPostId = ps.get(i).id();
                        mode = Mode.DETAIL; detailScroll = 0; replyTo = ""; return true;
                    }
                }
            }
        }
        return false;
    }

    private void exitCompose() {
        mode = Mode.LIST; bodyLines.setLength(0); bodyFocused = false;
        if (bodyField != null) bodyField.setText("");
        removeTitleField();
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (mode != Mode.COMPOSE || !bodyFocused || bodyField == null) return false;
        // IME composition uses Enter / digits to confirm candidates. Never swallow
        // plain Enter here; only Shift+Enter commits a newline.
        if ((keyCode == 257 || keyCode == 335) && (modifiers & 1) != 0) {
            String line = bodyField.getText();
            if (bodyLines.length() + line.length() + 1 <= 4000) {
                bodyLines.append(line).append('\n');
                bodyField.setText("");
                bodyScroll = 0;
            } else {
                host.showNotice("正文长度已达上限");
            }
            return true;
        }
        if (keyCode == 259 && bodyField.getText().isEmpty()
                && bodyLines.length() > 0 && bodyLines.charAt(bodyLines.length() - 1) == '\n') {
            // Pull the previous line back into the editable field instead of leaving orphan text.
            int end = bodyLines.length() - 1;
            int prevNl = bodyLines.lastIndexOf("\n", end - 1);
            String lastLine = bodyLines.substring(prevNl + 1, end);
            bodyLines.delete(prevNl + 1, bodyLines.length());
            bodyField.setText(lastLine);
            bodyScroll = 0;
            return true;
        }
        return false;
    }

    /** Enter in the bottom input (detail comments only). */
    public boolean onSubmit(String text, String me, java.util.function.Consumer<String> feedback) {
        String body = text == null ? "" : text.trim();
        if (mode == Mode.DETAIL && openPostId != null && !body.isEmpty()) {
            if (!MeowNetwork.submitForumComment(openPostId, body, replyTo)) {
                feedback.accept("未连接服务端，无法评论");
                return true;
            }
            replyTo = "";
            return true;
        }
        return false;
    }

    private void publish(ForumData.Status status, String me, java.util.function.Consumer<String> feedback) {
        String title = titleField == null ? "" : titleField.getText().trim();
        String body = bodyText().trim();
        if (title.isEmpty() || body.isEmpty()) {
            feedback.accept("标题和正文不能为空");
            return;
        }
        if (!MeowNetwork.forumCanPost()) {
            feedback.accept("当前服务器仅 OP 可发帖");
            return;
        }
        boolean sent = MeowNetwork.submitForumPost(title, composeCategory, body, status.name());
        if (!sent) {
            feedback.accept("未连接服务端，无法发帖");
            return;
        }
        removeTitleField();
        bodyLines.setLength(0);
        bodyFocused = false;
        mode = Mode.LIST;
        replyTo = "";
       
        feedback.accept(status == ForumData.Status.PENDING ? "已提交审核，等待审批" : "已发布帖子");
    }

    private ForumData.Post find(String id) {
        if (id == null) return null;
        for (ForumData.Post p : ForumData.posts()) if (p.id().equals(id)) return p;
        return null;
    }

    public boolean mouseScrolled(double mx, double my, double amount, OverlayLayout L) {
        if (mx < L.mx()) return false;
        if (mode == Mode.COMPOSE) {
            bodyScroll = Math.max(0, bodyScroll + (int) amount);
            return true;
        }
        if (mode == Mode.LIST) {
            int visible = Math.max(1, (L.by() - (L.my() + 36)) / 38);
            scroll = Math.max(0, Math.min(Math.max(0, visiblePosts().size() - visible),
                    scroll + (int) amount));
            return true;
        }
        if (mode == Mode.DETAIL) {
            detailScroll = Math.max(0, detailScroll + (int) amount * 16);
            return true;
        }
        return false;
    }

    // ---- small draw helpers ----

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
