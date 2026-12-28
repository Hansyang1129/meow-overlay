package com.meow.overlay.client;

import com.meow.overlay.core.ChatProtocol;
import com.meow.overlay.core.DisplayConfig;
import com.meow.overlay.core.MeowContext;
import com.meow.overlay.core.OverlayState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * In-game chat overlay, QQ-style: session sidebar + message area with bubbles.
 * FULL or WINDOW mode. Does NOT pause; captures input.
 */
public final class OverlayScreen extends Screen {
    private enum Kind { GLOBAL, SYSTEM, DM, GROUP }
    private enum View { CHAT, FORUM, FEATURES }

    private record Session(Kind kind, String label, String target, String type) {}
    private record Msg(String text, int color, boolean mine, boolean system, String key,
                       ChatOutbox.Status status, String msgId, String sender) {}

    private final MeowContext ctx;
    private final OverlayState state;

    private int px, py, pw, ph;
    private int sx, sy, sw, sh;
    private int mx, my, mw, mh;
    private int ix, iy, iw, ih;
    private int bx, by, bw = 52, bh = 18;
    private int setX, setY, setW = 56, setH = 14;
    private int manageX, manageY, manageW = 56, manageH = 14;

    private TextFieldWidget input;
    private DisplayConfig.Mode renderedMode;
    private int selected = 0;
    /** Stable identity of the selected session — survives re-ordering of the sidebar. */
    private String selectedKey = null;
    private int scroll = 0;
    private int msgScroll = 0;   // 0 = newest; larger scrolls back through history

    private int tpaAcceptX, tpaDenyX, tpaBtnY, tpaBtnW = 44, tpaBtnH = 13;
    private TpaStore.Request tpaRequest = null;
    private int plusX, plusY, plusW = 14, plusH = 14;
    private int applyX, applyY, applyW = 60, applyH = 16;
    private String applyingGroup = null;
    /** Group whose join application was already submitted (bar becomes a status line). */
    private String appliedGroup = null;
    // member summary line hover (roster tooltip)
    private int memberHoverX, memberHoverY, memberHoverW, memberHoverH;
    private String memberHoverGroup = null;
    private int apkYesX, apkNoX, apkY, apkW = 40, apkH = 13;
    private String pendingApplyShown = null;
    private long lastSendAt = 0;   // bubble pop-in animation trigger
    private final java.util.Set<String> readSent = new java.util.HashSet<>(); // avoid duplicate read acks
    private int focusDelay = 2;    // ticks before focusing input (avoid hotkey key leakage)

    // top-level view switcher (Chat / Forum / Review)
    private View view = View.CHAT;
    private final ForumView forumView = new ForumView(this);
    private final FeatureView featureView = new FeatureView();
    private OverlayLayout layout;
    private final int[] tabX = new int[3];
    private int tabY, tabW, tabH = 20;
    private String viewToast = "";
    private long viewToastAt = 0;


    private static final int TAB_H = 26;
    private static final int ROW_H = 26;
    private static final int LIST_TOP = TAB_H + 26;

    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_BG = 0xF0101416;
    private static final int C_PANEL = 0xFF1A2426;
    private static final int C_ROW = 0xFF202C2E;
    private static final int C_ROW_SEL = 0xFF2C4A45;
    private static final int C_DIM = 0xFF7E8B8C;
    private static final int C_BUBBLE_IN = 0xFF243234;
    private static final int C_BUBBLE_OUT = 0xFF2E5A52;

    public OverlayScreen(MeowContext ctx) {
        super(Text.literal("聊天"));
        this.ctx = ctx;
        this.state = ctx.overlay();
        ReviewView.instance(); // trigger built-in feature registration
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        super.init();
        renderedMode = state.displayMode();
        computeRects();
        createInput();
        ChatCache.ensureLoaded();
        MeowNetwork.refreshRoster();
        synchronized (INSTANCES) { INSTANCES.add(this); }
    }

    @Override
    public void removed() {
        synchronized (INSTANCES) { INSTANCES.remove(this); }
        super.removed();
    }

    // ---- sessions ----

    private List<Session> sessions() {
        List<Session> out = new ArrayList<>();
        out.add(new Session(Kind.GLOBAL, "全局聊天", "", ""));
        out.add(new Session(Kind.SYSTEM, "系统通知", "", ""));
        for (String p : MeowNetwork.online()) out.add(new Session(Kind.DM, p, p, ""));
        for (String p : MeowNetwork.offline()) out.add(new Session(Kind.DM, p + " (离线)", p, ""));
        for (String g : MeowNetwork.groups()) out.add(new Session(Kind.GROUP, "# " + g, g, MeowNetwork.groupType(g)));
        // public/restricted groups from directory that the player has not joined
        for (String entry : MeowNetwork.groupDirectory()) {
            int c = entry.indexOf(':');
            if (c < 0) continue;
            String[] p = entry.split(":", -1);
            String name = p[0];
            String type = p.length >= 2 ? p[1] : "public";
            if (MeowNetwork.groups().contains(name)) continue;
            out.add(new Session(Kind.GROUP, "# " + name, name, type));
        }

        // Sort by most recent message (line index as a proxy for time).
        // Global + System are always pinned to the top.
        java.util.Map<String, Integer> last = new java.util.HashMap<>();
        List<OverlayState.Line> lines = state.getLines();
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i).text();
            String key = lineKey(text);
            if (key != null) last.put(key, i);
        }
        out.sort((a, b) -> {
            int pa = a.kind() == Kind.GLOBAL ? 2 : a.kind() == Kind.SYSTEM ? 1 : 0;
            int pb = b.kind() == Kind.GLOBAL ? 2 : b.kind() == Kind.SYSTEM ? 1 : 0;
            if (pa != pb) return Integer.compare(pb, pa);
            int la = last.getOrDefault(sessionKey(a), -1);
            int lb = last.getOrDefault(sessionKey(b), -1);
            if (la != lb) return Integer.compare(lb, la);
            return a.label().compareToIgnoreCase(b.label());
        });
        return out;
    }

    /** Extract the session key from a rendered overlay line, mirroring parse(). */
    private static String lineKey(String raw) {
        if (raw == null) return null;
        String t = raw;
        if (t.matches("^\\[\\d{2}:\\d{2}:\\d{2}\\].*")) t = t.substring(11).trim();
        if (t.startsWith("[SYS] ")) return "sys";
        if (t.startsWith("[GS|")) {
            int e = t.indexOf(']');
            if (e > 0) return "g:" + t.substring(4, e).trim();
        }
        if (t.startsWith("[DM -> ") || t.startsWith("[DM ")) {
            int e = t.indexOf(']');
            if (e > 0) {
                String who = t.startsWith("[DM -> ") ? t.substring(7, e).trim() : t.substring(4, e).trim();
                return "dm:" + who;
            }
        }
        if (t.startsWith("[留言 ")) {
            int e = t.indexOf(']');
            if (e > 0) return "dm:" + t.substring(6, e).trim();
        }
        if (t.startsWith("[G|")) {
            int e = t.indexOf(']');
            if (e > 0) {
                String[] p = t.substring(3, e).split("\\|", -1);
                if (p.length >= 2) return "g:" + p[0].trim();
            }
        }
        if (t.startsWith("[群留言 ")) {
            int e = t.indexOf(']');
            if (e > 0) return "g:" + t.substring(8, e).trim();
        }
        return "global";
    }

    private static String sessionKey(Session s) {
        return switch (s.kind()) {
            case GLOBAL -> "global";
            case SYSTEM -> "sys";
            case DM -> "dm:" + s.target();
            case GROUP -> "g:" + s.target();
        };
    }

    private Session current() {
        List<Session> s = sessions();
        if (s.isEmpty()) return new Session(Kind.GLOBAL, "全局聊天", "", "");
        // Resolve by stable key first so sidebar re-ordering never changes the open chat.
        if (selectedKey != null) {
            for (Session sess : s) {
                if (sessionKey(sess).equals(selectedKey)) return sess;
            }
        }
        selected = Math.min(Math.max(selected, 0), s.size() - 1);
        return s.get(selected);
    }

    // ---- layout ----

    private void computeRects() {
        boolean full = state.displayMode() == DisplayConfig.Mode.FULL;
        if (full) {
            px = 12; py = 12; pw = this.width - 24; ph = this.height - 24;
        } else {
            pw = Math.min(820, this.width - 40);
            ph = Math.min(500, this.height - 60);
            px = (this.width - pw) / 2;
            py = (this.height - ph) / 2;
        }
        sw = Math.max(160, Math.min(230, pw / 3));
        sx = px + 1; sy = py + 1; sh = ph - 2;
        mx = sx + sw; my = py + 1; mw = px + pw - mx - 1; mh = ph - 2;
        ih = 20;
        bx = mx + mw - bw - 10; by = my + mh - ih - 10;
        ix = mx + 12; iy = by; iw = bx - ix - 8;
        setW = 56; setH = 14;
        setX = mx + mw - setW - 12; setY = my + 6;
        manageX = setX - manageW - 6; manageY = setY;
        layout = new OverlayLayout(sx, sy, sw, sh, mx, my, mw, mh, ix, iy, iw, ih, bx, by, bw, bh, TAB_H);
        tabW = (sw - 16) / 3;
        tabY = sy + 3;
        for (int i = 0; i < 3; i++) tabX[i] = sx + 6 + i * tabW;
    }

    /** Package-private layout for the Chat / Forum / Review views. */
    OverlayLayout layout() { return layout; }

    /** Widget helpers for sub-views (Screen.addDrawableChild / remove are protected). */
    void addWidget(TextFieldWidget w) { addDrawableChild(w); }
    void removeWidget(TextFieldWidget w) {
        if (getFocused() == w) setFocused((net.minecraft.client.gui.Element) null);
        remove(w);
    }
    /** ParentElement.charTyped only routes to getFocused(), not all children. */
    void focusWidget(TextFieldWidget w) { setFocused(w); }

    private void createInput() {
        if (input != null) {
            if (getFocused() == input) setFocused((net.minecraft.client.gui.Element) null);
            remove(input);
        }
        var tr = MinecraftClient.getInstance().textRenderer;
        input = new TextFieldWidget(tr, ix, iy, iw, ih, Text.literal(""));
        input.setMaxLength(256);
        input.setPlaceholder(Text.literal("输入消息 / /create 群 / /invite 群 玩家 / /join 群"));
        addDrawableChild(input);
        // Do NOT setInitialFocus: a key pressed a few ms after the hotkey would leak into the box.
        input.setFocused(false);
        focusDelay = 2;
    }

    @Override
    public void tick() {
        super.tick();
        if (focusDelay > 0 && --focusDelay == 0 && input != null) {
            setFocused(input);
        }
    }

    // ---- render ----

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (state.displayMode() != renderedMode) {
            renderedMode = state.displayMode();
            computeRects();
            createInput();
        }
        context.fill(0, 0, this.width, this.height, 0x70000000);
        computeRects();
        context.fill(px, py, px + pw, py + ph, C_BG);
        border(context, px, py, pw, ph);

        drawViewTabs(context, mouseX, mouseY);
        if (view != View.CHAT) {
            renderOtherView(context, mouseX, mouseY, delta);
            return;
        }

        List<Session> sessions = sessions();
        if (selected >= sessions.size()) selected = 0;
        drawSidebar(context, sessions, mouseX, mouseY);

        Session session = current();
        if (session.kind() == Kind.DM) markSessionRead(session);
        if (session.kind() == Kind.GROUP) markGroupSessionRead(session);
        drawHeader(context, session, mouseX, mouseY);

        int msgBottom = by - 8;
        tpaRequest = (session.kind() == Kind.SYSTEM) ? TpaStore.detect(ctx) : null;
        if (tpaRequest != null) msgBottom -= 22;
        drawMessages(context, session, session.kind() == Kind.GROUP ? my + 52 : my + 32, msgBottom);
        applyingGroup = null;
        if (session.kind() == Kind.GROUP && !MeowNetwork.groups().contains(session.target())) {
            String type = groupTypeOf(session.target());
            applyingGroup = session.target();
            boolean restricted = com.meow.overlay.core.ChatProtocol.G_RESTRICTED.equals(type);
            drawApplyBar(context, applyingGroup, msgBottom - 18, mouseX, mouseY, restricted);
        }
        pendingApplyShown = null;
        if (session.kind() == Kind.SYSTEM && !MeowNetwork.pendingApplies().isEmpty()) {
            pendingApplyShown = MeowNetwork.pendingApplies().get(0);
            drawApplyApproveBar(context, pendingApplyShown, msgBottom - 18, mouseX, mouseY);
        }
        if (tpaRequest != null) drawTpaBar(context, tpaRequest, msgBottom + 4, mouseX, mouseY);

        context.fill(mx + 8, by - 6, mx + mw - 8, by - 5, 0xFF2A3A3C);
        input.render(context, mouseX, mouseY, delta);
        drawButton(context, bx, by, bw, bh, "发送", mouseX, mouseY, C_ACCENT);

        // Roster tooltip on the member line — visible to every group member, not just the owner.
        if (memberHoverGroup != null
                && hit(mouseX, mouseY, memberHoverX, memberHoverY, memberHoverW, memberHoverH)) {
            List<net.minecraft.text.Text> tip = new ArrayList<>();
            List<String> members = MeowNetwork.groupMembers(memberHoverGroup);
            List<String> on = MeowNetwork.groupOnline(memberHoverGroup);
            tip.add(net.minecraft.text.Text.literal("群成员 " + members.size() + " · 在线 " + on.size()));
            for (String n : members) {
                boolean online = on.contains(n);
                tip.add(net.minecraft.text.Text.literal((online ? "● " : "○ ") + n + (online ? "" : " (离线)"))
                        .styled(s -> s.withColor(online ? 0xFF7FD1C1 : 0xFF9AA5B1)));
            }
            context.drawTooltip(MinecraftClient.getInstance().textRenderer, tip,
                    (int) mouseX, (int) mouseY);
        }
    }

    private void border(DrawContext c, int x, int y, int w, int h) {
        c.fill(x, y, x + w, y + 1, C_ACCENT);
        c.fill(x, y + h - 1, x + w, y + h, C_ACCENT);
        c.fill(x, y, x + 1, y + h, C_ACCENT);
        c.fill(x + w - 1, y, x + w, y + h, C_ACCENT);
    }

    private static final String[] VIEW_LABELS = {"聊天", "论坛", "功能"};

    private void drawViewTabs(DrawContext c, int mouseX, int mouseY) {
        var tr = MinecraftClient.getInstance().textRenderer;
        c.fill(sx, sy, sx + sw, sy + TAB_H, 0xFF162022);
        c.fill(sx, sy + TAB_H - 1, sx + sw, sy + TAB_H, 0xFF2A3A3C);
        View[] views = View.values();
        for (int i = 0; i < views.length; i++) {
            boolean sel = view == views[i];
            boolean hover = hit(mouseX, mouseY, tabX[i], tabY, tabW - 2, tabH);
            c.fill(tabX[i], tabY, tabX[i] + tabW - 2, tabY + tabH,
                    sel ? 0xFF2E5A52 : (hover ? 0xFF243234 : 0xFF1E2A2C));
            if (sel) c.fill(tabX[i], tabY + tabH - 2, tabX[i] + tabW - 2, tabY + tabH, C_ACCENT);
            c.drawCenteredTextWithShadow(tr, VIEW_LABELS[i],
                    tabX[i] + (tabW - 2) / 2, tabY + 6, sel ? 0xFFFFFFFF : 0xB8C6C6);
        }
    }

    private void setView(View v) {
        if (view == v) return;
        View prev = view;
        view = v;
        msgScroll = 0;
        if (prev == View.FORUM && v != View.FORUM) forumView.onHide();
        if (input != null) {
            input.visible = true;
            if (v == View.CHAT || (v == View.FORUM && forumView.needsBottomInput())) {
                setFocused(input);
            }
        }
        if (v == View.FORUM) forumView.onShow();
        if (v == View.FEATURES) featureView.onShow();
        updateInputPlaceholder();
    }

    private void updateInputPlaceholder() {
        if (input == null) return;
        String p = view == View.CHAT ? "输入消息 / /create 群 / /invite 群 玩家 / /join 群"
                : view == View.FORUM ? forumView.placeholder() : featureView.placeholder();
        input.setPlaceholder(Text.literal(p));
    }

    private void renderOtherView(DrawContext c, int mouseX, int mouseY, float delta) {
        var tr = MinecraftClient.getInstance().textRenderer;
        if (view == View.FORUM) forumView.render(c, mouseX, mouseY, layout);
        else featureView.render(c, mouseX, mouseY, layout);

        boolean needInput = view == View.FORUM && forumView.needsBottomInput();
        input.visible = needInput;
        if (!needInput && getFocused() == input) {
            setFocused((net.minecraft.client.gui.Element) null);
        }
        if (needInput) {
            c.fill(mx + 8, by - 6, mx + mw - 8, by - 5, 0xFF2A3A3C);
            updateInputPlaceholder();
            input.render(c, mouseX, mouseY, delta);
            drawButton(c, bx, by, bw, bh, "发送", mouseX, mouseY, C_ACCENT);
        }
        if (System.currentTimeMillis() - viewToastAt < 2500 && !viewToast.isEmpty()) {
            c.drawTextWithShadow(tr, viewToast, mx + 12, by - 20,
                    viewToast.startsWith("已") ? C_ACCENT : 0xFFFF6B6B);
        }
    }

    private void drawSidebar(DrawContext c, List<Session> sessions, int mouseX, int mouseY) {
        var tr = MinecraftClient.getInstance().textRenderer;
        int hdr = sy + TAB_H;
        c.fill(sx, hdr, sx + sw, sy + sh, C_PANEL);
        c.fill(sx + sw - 1, hdr, sx + sw, sy + sh, 0xFF2A3A3C);
        c.drawTextWithShadow(tr, "聊天列表", sx + 12, hdr + 9, C_ACCENT);
        plusX = sx + sw - 44; plusY = hdr + 6;
        boolean plusHover = mouseX >= plusX && mouseX < plusX + plusW && mouseY >= plusY && mouseY < plusY + plusH;
        c.fill(plusX, plusY, plusX + plusW, plusY + plusH, plusHover ? 0xFF3A5A55 : 0xFF243835);
        c.drawCenteredTextWithShadow(tr, "+", plusX + plusW / 2, plusY + 2, C_ACCENT);
        String count = sessions.size() + " 个";
        c.drawTextWithShadow(tr, count, sx + sw - 62 - tr.getWidth(count), hdr + 9, C_DIM);
        c.fill(sx + 8, hdr + 22, sx + sw - 8, hdr + 23, 0xFF2A3A3C);

        int viewTop = sy + LIST_TOP;
        int visible = Math.max(1, (sh - LIST_TOP - 6) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, sessions.size() - visible)));
        int y = viewTop;
        for (int i = scroll; i < sessions.size() && i < scroll + visible; i++) {
            Session s = sessions.get(i);
            boolean hover = mouseX >= sx + 4 && mouseX < sx + sw - 6 && mouseY >= y && mouseY < y + ROW_H - 2;
            boolean isSel = sessionKey(s).equals(selectedKey != null ? selectedKey : sessionKey(sessions.get(Math.min(selected, sessions.size() - 1))));
            int bg = isSel ? C_ROW_SEL : (hover ? 0xFF243234 : C_PANEL);
            c.fill(sx + 4, y, sx + sw - 6, y + ROW_H - 2, bg);

            // avatar: player skin for DM sessions, colored letter for others
            String pname = s.kind() == Kind.DM ? s.target() : "";
            int ax = sx + 10, ay = y + 4;
            boolean skin = drawSkinAvatar(c, pname, ax, ay, 18);
            if (!skin) {
                String cleanLabel = s.label().replace("# ", "").replace(" (离线)", "").trim();
                String initial = cleanLabel.isEmpty() ? "?" : cleanLabel.substring(0, 1).toUpperCase();
                int avatarColor = s.kind() == Kind.GLOBAL ? 0xFF4A8D83
                        : s.kind() == Kind.SYSTEM ? 0xFF8D7A4A
                        : s.kind() == Kind.GROUP ? 0xFF6A5A8D
                        : (s.label().contains("离线") ? 0xFF4A5556 : 0xFF4A8D83);
                c.fill(ax, ay, ax + 18, ay + 18, avatarColor);
                c.drawCenteredTextWithShadow(tr, initial, ax + 9, ay + 5, 0xFFFFFFFF);
            }

            int col = sessionKey(s).equals(selectedKey) ? 0xFFFFFFFF : 0xC8D2D2;
            String shown = clip(s.label(), (sw - 46) / 6);
            c.drawTextWithShadow(tr, shown, sx + 34, y + 4, col);
            // gray visibility tag right after the group name
            if (s.kind() == Kind.GROUP && !s.type().isEmpty()) {
                String tag = switch (s.type()) {
                    case com.meow.overlay.core.ChatProtocol.G_RESTRICTED -> "[限制]";
                    case com.meow.overlay.core.ChatProtocol.G_PRIVATE -> "[私密]";
                    default -> "[公开]";
                };
                int tx = sx + 34 + tr.getWidth(shown) + 4;
                if (tx + tr.getWidth(tag) < sx + sw - 10) {
                    c.drawTextWithShadow(tr, tag, tx, y + 4, 0xFF7A8A8A);
                }
            }
            String preview = previewOf(s);
            c.drawTextWithShadow(tr, clip(preview, (sw - 46) / 6), sx + 34, y + 14, C_DIM);
            y += ROW_H;
        }
    }

    private String previewOf(Session s) {
        List<Msg> msgs = messagesFor(s);
        if (msgs.isEmpty()) return "暂无消息";
        return msgs.get(msgs.size() - 1).text();
    }

    private void drawHeader(DrawContext c, Session s, int mouseX, int mouseY) {
        var tr = MinecraftClient.getInstance().textRenderer;
        c.fill(mx, my, mx + mw, my + 30, 0xFF202C2E);
        c.fill(mx, my + 30, mx + mw, my + 31, 0xFF2A3A3C);
        c.drawTextWithShadow(tr, s.label(), mx + 16, my + 10, 0xFFFFFFFF);
        String sub = s.kind() == Kind.GLOBAL ? "游戏聊天与传送通知"
                : s.kind() == Kind.SYSTEM ? "系统通知与传送请求"
                : s.kind() == Kind.GROUP ? "群聊" : "私聊";
        c.drawTextWithShadow(tr, sub, mx + 16 + tr.getWidth(s.label()) + 12, my + 11, C_DIM);
        drawButton(c, setX, setY, setW, setH, "设置", mouseX, mouseY, 0xFF243835);
        if (s.kind() == Kind.GROUP && MeowNetwork.groups().contains(s.target())) {
            List<String> members = MeowNetwork.groupMembers(s.target());
            List<String> on = MeowNetwork.groupOnline(s.target());
            String line = "成员 " + members.size() + " · 在线 " + on.size();
            c.drawTextWithShadow(tr, line, mx + 12, my + 34, 0xFF9FD1C1);
            // hover target: the member summary line (for the roster tooltip)
            memberHoverX = mx + 12; memberHoverY = my + 32;
            memberHoverW = tr.getWidth(line) + 6; memberHoverH = 14;
            memberHoverGroup = s.target();
            if (isGroupOwner(s.target())) {
                drawButton(c, manageX, manageY, manageW, manageH, "管理群", mouseX, mouseY, 0xFF2E5A52);
            }
        }
    }

    private void drawMessages(DrawContext c, Session session, int top, int bottom) {
        var tr = MinecraftClient.getInstance().textRenderer;
        List<Msg> msgs = messagesFor(session);
        int avatar = 18, gap = 8, pad = 6, lineH = 12;
        int maxBubbleW = mw - 80;
        long anim = System.currentTimeMillis() - lastSendAt;
        boolean popping = anim >= 0 && anim < 250;

        // Bottom-aligned: newest sits at the bottom; scroll back to see older ones.
        List<Msg> visible = new ArrayList<>();
        int used = 0;
        int start = Math.max(0, msgs.size() - 1 - msgScroll);
        if (start >= msgs.size()) start = msgs.size() - 1; // clamp after session changes
        for (int i = start; i >= 0; i--) {
            Msg m = msgs.get(i);
            int h = m.system() ? 22 : wrap(tr, m.text(), maxBubbleW).size() * lineH + pad * 2 + 10
                    + (!m.mine() && session.kind() == Kind.GROUP && !m.sender().isEmpty() ? 11 : 0);
            if (used + h > bottom - top - 6) break;
            visible.add(0, m);
            used += h;
        }
        int y = Math.max(top + 6, bottom - used - 4);

        for (int mi = 0; mi < visible.size(); mi++) {
            Msg m = visible.get(mi);
            int slide = (popping && mi == visible.size() - 1 && m.mine())
                    ? (int) (14 * (1 - anim / 250.0)) : 0;
            if (y > bottom - 14) break;
            if (m.system()) {
                String txt = clip(m.text(), (mw - 40) / 6);
                int tw = tr.getWidth(txt);
                c.fill(mx + (mw - tw) / 2 - 6, y, mx + (mw + tw) / 2 + 6, y + 16, 0xFF2A2A22);
                c.drawTextWithShadow(tr, txt, mx + (mw - tw) / 2, y + 3, 0xFFC8B878);
                y += 22;
                continue;
            }

            List<String> lines = wrap(tr, m.text(), maxBubbleW);
            int bubbleW = Math.min(maxBubbleW, maxWidth(tr, lines) + pad * 2);
            int bubbleH = lines.size() * lineH + pad * 2;
            if (y + bubbleH > bottom) break;

            int bubbleX = m.mine() ? mx + mw - bubbleXOffset(bubbleW) : mx + 14 + avatar + gap;
            int avatarX = m.mine() ? mx + mw - 14 - avatar : mx + 14;
            int by2 = y + slide;

            // Sender name above the bubble (group chats show who sent it).
            if (!m.mine() && session.kind() == Kind.GROUP && !m.sender().isEmpty()) {
                c.drawTextWithShadow(tr, m.sender(), bubbleX, by2 - 10, 0xFF9FD1C1);
            }

            // Player skin head, fallback to letter block when unavailable.
            String avatarName = m.mine() ? me()
                    : (session.kind() == Kind.GROUP && !m.sender().isEmpty() ? m.sender() : session.target());
            boolean skinDrawn = drawSkinAvatar(c, avatarName, avatarX, by2, avatar);
            if (!skinDrawn) {
                c.fill(avatarX, by2, avatarX + avatar, by2 + avatar, m.mine() ? 0xFF4A8D83 : 0xFF5A6A7A);
                String initial = (avatarName == null || avatarName.isEmpty())
                        ? "?" : avatarName.substring(0, 1).toUpperCase();
                c.drawCenteredTextWithShadow(tr, initial, avatarX + avatar / 2, by2 + 5, 0xFFFFFF);
            }

            c.fill(bubbleX, by2, bubbleX + bubbleW, by2 + bubbleH, m.mine() ? C_BUBBLE_OUT : C_BUBBLE_IN);
            c.fill(bubbleX, by2, bubbleX + 2, by2 + bubbleH, m.mine() ? C_ACCENT : 0xFF5A6A7A);
            int ly = by2 + pad;
            for (String line : lines) {
                c.drawTextWithShadow(tr, line, bubbleX + pad, ly, m.color());
                ly += lineH;
            }
            // delivery status next to outgoing bubbles
            if (m.mine() && m.status() != null) {
                String tag = switch (m.status()) {
                    case SENDING -> "\u53d1\u9001\u4e2d";   // 发送中
                    case SENT -> "\u5df2\u53d1\u9001";     // 已发送
                    case UNREAD -> "\u672a\u8bfb";         // 未读
                    case READ -> "\u5df2\u9605";           // 已阅
                };
                int sc = m.status() == ChatOutbox.Status.READ ? 0xFF7FD1C1
                        : m.status() == ChatOutbox.Status.SENT ? 0xFF9AA5B1
                        : m.status() == ChatOutbox.Status.UNREAD ? 0xFFFFD479 : 0xFF9AA5B1;
                c.drawTextWithShadow(tr, tag, bubbleX - tr.getWidth(tag) - 4, by2 + 2, sc);
            }
            // group read aggregation: "3/5 已读" under the bubble
            if (!m.msgId().isEmpty()) {
                String stat = ChatOutbox.groupRead(m.msgId());
                if (stat != null && !stat.isEmpty()) {
                    c.drawTextWithShadow(tr, stat + " 已读", bubbleX + 2, by2 + bubbleH + 1, 0xFF9AA5B1);
                }
            }
            y += bubbleH + 10;
        }
        if (msgs.isEmpty()) {
            c.drawTextWithShadow(tr, "暂无消息，选中会话开始聊天", mx + 16, top + 4, C_DIM);
        }
    }

    /** Request member list once per group session open, and ack unread group messages. */
    private void markGroupSessionRead(Session s) {
        String k = "members:" + s.target();
        if (readSent.add(k)) {
            MeowNetwork.requestGroupMembers(s.target());
            MeowNetwork.requestHistory(s.target(), ChatCache.lastSeq(s.target()));
        }
        for (OverlayState.Line line : state.getLines()) {
            String t = line.text();
            if (t == null) continue;
            int idAt = t.indexOf("\u27e6id:");
            if (idAt < 0) continue;
            int idEnd = t.indexOf("\u27e7", idAt);
            if (idEnd < 0) continue;
            String mid = t.substring(idAt + 5, idEnd);
            if (readSent.add("gread:" + mid)) MeowNetwork.requestGroupRead(s.target(), mid);
        }
    }

    /** Send read receipts for incoming DMs in the currently open session (once each). */
    private void markSessionRead(Session s) {
        if (readSent.add("dmhist:" + s.target())) {
            MeowNetwork.requestHistory(s.target(), ChatCache.lastSeq(s.target()));
        }
        for (OverlayState.Line line : state.getLines()) {
            String t = line.text();
            if (t == null || !t.contains("[DM " + s.target() + "]")) continue;
            String body = t.substring(t.indexOf(']') + 1).trim();
            String k = s.target() + "\u0000" + body;
            if (readSent.add(k)) MeowNetwork.requestRead(s.target(), body);
        }
    }

    /** Draw a 8x8 player-head region from the skin texture (64x64). Returns false if no skin. */
    private boolean drawSkinAvatar(DrawContext c, String playerName, int x, int y, int size) {
        if (playerName == null || playerName.isEmpty()) return false;
        var mc = MinecraftClient.getInstance();
        var nh = mc.getNetworkHandler();
        if (nh == null) return false;
        var entry = nh.getPlayerListEntry(playerName);
        if (entry == null || !entry.hasSkinTexture()) return false;
        var skin = entry.getSkinTexture();
        // 64x64 skin: front face of head = u8,v8,w8,h8
        c.drawTexture(skin, x, y, size, size, 8, 8, 8, 8, 64, 64);
        // 1.20.1 skins may be 64x64; slim/1.8 old skins are 32x64 - ignore, fallback covers.
        return true;
    }

    private int bubbleXOffset(int bubbleW) { return bubbleW + 14 + 18 + 8; }

    private static int maxWidth(net.minecraft.client.font.TextRenderer tr, List<String> lines) {
        int w = 0;
        for (String l : lines) w = Math.max(w, tr.getWidth(l));
        return w;
    }

    private static List<String> wrap(net.minecraft.client.font.TextRenderer tr, String text, int maxW) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) { out.add(""); return out; }
        StringBuilder cur = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (tr.getWidth(cur.toString() + ch) > maxW && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(ch);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    /** Convert overlay lines into grouped chat messages with direction. */
    private List<Msg> messagesFor(Session s) {
        List<Msg> all = new ArrayList<>();
        String me = me();
        for (OverlayState.Line line : state.getLines()) {
            String t = line.text();
            if (t == null || t.isEmpty()) continue;
            Msg m = parse(t, line.color(), me);
            if (m == null) continue;
            if (matches(s, m)) all.add(m);
        }
        return all;
    }

    private static Msg parse(String raw, int color, String me) {
        String t = raw;
        boolean mine = false, system = false;
        String key = "", sender = "";
        if (t.matches("^\\[\\d{2}:\\d{2}:\\d{2}\\].*")) {
            t = t.substring(11).trim();
        }
        if (t.startsWith("[SYS] ")) { t = t.substring(6); system = true; key = "sys"; }
        else if (t.startsWith("[GS|")) {
            int e = t.indexOf(']');
            if (e > 0) { key = "g:" + t.substring(4, e).trim(); system = true; t = t.substring(e + 1).trim(); }
        }
        else if (t.startsWith("[DM -> ")) {
            int e = t.indexOf(']');
            if (e > 0) { key = "dm:" + t.substring(7, e).trim(); mine = true; t = t.substring(e + 1).trim(); }
        } else if (t.startsWith("[DM ")) {
            int e = t.indexOf(']');
            if (e > 0) {
                String who = t.substring(4, e).trim();
                key = "dm:" + who;
                mine = who.equalsIgnoreCase(me);
                t = t.substring(e + 1).trim();
            }
        } else if (t.startsWith("[留言 ")) {
            int e = t.indexOf(']');
            if (e > 0) { key = "dm:" + t.substring(6, e).trim(); t = t.substring(e + 1).trim(); }
        } else if (t.startsWith("[群留言 ")) {
            int e = t.indexOf(']');
            if (e > 0) { key = "g:" + t.substring(8, e).trim(); t = t.substring(e + 1).trim(); }
        } else if (t.startsWith("[G|")) {
            // [G|group|sender] body ⟦id:xxx⟧ — structured group message from better-chat
            int e = t.indexOf(']');
            if (e > 0) {
                String[] p = t.substring(3, e).split("\\|", -1);
                if (p.length >= 2) {
                    key = "g:" + p[0].trim();
                    sender = p[1].trim();
                    mine = sender.equalsIgnoreCase(me);
                }
                t = t.substring(e + 1).trim();
            }
        } else if (t.startsWith("[GM|")) {
            // [GM|sender|G] body — offline group mail delivered on login
            int e = t.indexOf(']');
            if (e > 0) {
                String[] p = t.substring(4, e).split("\\|", -1);
                if (p.length >= 1) {
                    sender = p[0].trim();
                    // group mail has no group name in the tag; key stays empty -> handled by session filter
                }
                t = t.substring(e + 1).trim();
            }
        } else if (t.startsWith("[我] ")) { mine = true; t = t.substring(4); key = "me"; }
        else if (t.startsWith("[chat] ")) t = t.substring(7);
        else if (t.matches("^\\[[^\\]]+\\].*")) {
            int e = t.indexOf(']');
            if (e > 0) { key = "g:" + t.substring(1, e).trim(); }
        } else if (t.startsWith("[meow]")) return null;
        // strip hidden group msg-id marker: ⟦id:xxx⟧
        String msgId = "";
        int idAt = t.indexOf("\u27e6id:");
        if (idAt >= 0) {
            int idEnd = t.indexOf("\u27e7", idAt);
            if (idEnd > idAt) {
                msgId = t.substring(idAt + 5, idEnd);
                t = t.substring(0, idAt).trim();
            }
        }
        ChatOutbox.Status status = null;
        if (mine && key.startsWith("dm:")) {
            // Match this bubble's own text; history or untracked lines default to SENT.
            ChatOutbox.Status exact = ChatOutbox.peek(key.substring(3), t);
            status = exact != null ? exact : ChatOutbox.Status.SENT;
        }
        return new Msg(t, color, mine, system, key, status, msgId, sender);
    }

    private boolean matches(Session s, Msg m) {
        boolean tpa = m.text().toLowerCase().contains("tpa") || m.text().contains("传送请求")
                || m.text().contains("请求传送") || m.text().toLowerCase().contains("teleport request");
        return switch (s.kind()) {
            case SYSTEM -> m.system() || tpa;
            case GLOBAL -> tpa || (!m.system() && !m.key().startsWith("dm:") && !m.key().startsWith("g:"));
            case DM -> m.key().equalsIgnoreCase("dm:" + s.target());
            case GROUP -> m.key().equalsIgnoreCase("g:" + s.target());
        };
    }

    private static String me() {
        var p = MinecraftClient.getInstance().player;
        return p == null ? "" : p.getName().getString();
    }

    private static String clip(String s, int maxChars) {
        if (s == null) return "";
        return s.length() <= maxChars ? s : s.substring(0, Math.max(0, maxChars - 1)) + "…";
    }

    private void drawButton(DrawContext c, int x, int y, int w, int h, String label, int mx, int my, int bg) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        c.fill(x, y, x + w, y + h, hover ? 0xFF3A5A55 : bg);
        c.fill(x, y, x + w, y + 1, C_ACCENT);
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawCenteredTextWithShadow(tr, label, x + w / 2, y + (h - 8) / 2, C_ACCENT);
    }

    private String groupTypeOf(String g) {
        for (String e : MeowNetwork.groupDirectory()) {
            String[] p = e.split(":", -1);
            if (p.length >= 2 && p[0].equals(g)) return p[1];
        }
        return "public";
    }

    /** True only when the local player is the group owner (creator). */
    private boolean isGroupOwner(String g) {
        return MeowNetwork.isGroupOwner(g);
    }

    private void drawApplyBar(DrawContext c, String group, int y, int mouseX, int mouseY, boolean restricted) {
        var tr = MinecraftClient.getInstance().textRenderer;
        boolean applied = group.equals(appliedGroup);
        c.fill(mx + 10, y, mx + mw - 10, y + 18, applied ? 0xFF24352A : 0xFF2A2410);
        c.fill(mx + 10, y, mx + mw - 10, y + 1, applied ? 0xFF7FD1C1 : 0xFFFFD479);
        String label = applied ? "已申请，等待同意"
                : restricted ? "限制群: 需申请加入" : "公开群: 可直接加入";
        c.drawTextWithShadow(tr, label, mx + 14, y + 4, applied ? 0xFF7FD1C1 : 0xFFFFD479);
        applyX = mx + mw - applyW - 16; applyY = y + 2;
        if (!applied) {
            drawButton(c, applyX, applyY, applyW, applyH,
                    restricted ? "申请加入" : "加入", mouseX, mouseY, 0xFF243835);
        }
    }

    private void drawApplyApproveBar(DrawContext c, String entry, int y, int mouseX, int mouseY) {
        var tr = MinecraftClient.getInstance().textRenderer;
        int barY = y - 20;
        c.fill(mx + 10, barY, mx + mw - 10, barY + 18, 0xFF2A2410);
        c.fill(mx + 10, barY, mx + mw - 10, barY + 1, 0xFFFFD479);
        String[] p = entry.split("\\|", -1);
        String label = "入群申请: " + (p.length > 0 ? p[0] : "?") + " -> " + (p.length > 1 ? p[1] : "?");
        c.drawTextWithShadow(tr, label, mx + 14, barY + 4, 0xFFFFD479);
        apkNoX = mx + mw - apkW - 16; apkYesX = apkNoX - apkW - 6; apkY = barY + 2;
        drawButton(c, apkYesX, apkY, apkW, apkH, "同意", mouseX, mouseY, 0xFF243835);
        drawButton(c, apkNoX, apkY, apkW, apkH, "拒绝", mouseX, mouseY, 0xFF243835);
    }

    private void drawTpaBar(DrawContext c, TpaStore.Request r, int y, int mouseX, int mouseY) {
        var tr = MinecraftClient.getInstance().textRenderer;
        c.fill(mx + 10, y, mx + mw - 10, y + 18, 0xFF3A2E14);
        c.fill(mx + 10, y, mx + mw - 10, y + 1, 0xFFFFD479);
        c.drawTextWithShadow(tr, "传送请求: " + r.player(), mx + 14, y + 4, 0xFFFFD479);
        tpaBtnW = 44; tpaBtnH = 13; tpaBtnY = y + 2;
        tpaDenyX = mx + mw - tpaBtnW - 16;
        tpaAcceptX = tpaDenyX - tpaBtnW - 6;
        drawButton(c, tpaAcceptX, tpaBtnY, tpaBtnW, tpaBtnH, "同意", mouseX, mouseY, 0xFF243835);
        drawButton(c, tpaDenyX, tpaBtnY, tpaBtnW, tpaBtnH, "拒绝", mouseX, mouseY, 0xFF243835);
    }

    // ---- send ----

    void showNotice(String msg) { showViewToast(msg); }

    private void showViewToast(String msg) {
        viewToast = msg == null ? "" : msg;
        viewToastAt = System.currentTimeMillis();
    }

    /** Static entry point for async server notices (e.g. forum post rejected). */
    public static void showGlobalNotice(String msg) {
        synchronized (INSTANCES) {
            for (OverlayScreen s : INSTANCES) s.showViewToast(msg);
        }
    }

    private static final java.util.Set<OverlayScreen> INSTANCES =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private void send() {
        if (input == null) return;
        String text = input.getText().trim();
        if (view == View.FORUM) {
            if (forumView.onSubmit(text, me(), this::showViewToast)) input.setText("");
            return;
        }
        if (view == View.FEATURES) {
            showViewToast("功能视图：使用功能内的按钮操作");
            return;
        }
        if (text.isEmpty()) return;
        input.setText("");
        Session s = current();
        if (s.kind() == Kind.SYSTEM) {
            state.addLine("[SYS] 系统会话只读", 0xFFFF6B6B);
            return;
        }
        if (text.startsWith("/")) { sendCommand(text); return; }

        switch (s.kind()) {
            case DM, GROUP -> {
                String kind = s.kind() == Kind.DM ? ChatProtocol.K_DM : ChatProtocol.K_GROUP;
                boolean ok = MeowNetwork.request(kind, s.target(), text);
                if (ok) {
                    if (s.kind() == Kind.DM) {
                        ChatOutbox.note(s.target(), text, ChatOutbox.Status.SENDING);
                        // Self-chat: server echoes exactly one dm; do NOT add a local bubble (would double).
                        if (!s.target().equalsIgnoreCase(me())) {
                            state.addLine("[DM -> " + s.target() + "] " + text, 0xFF7FD1C1);
                        }
                    } else {
                        // Server echoes group_msg back to the sender; no local bubble (avoids duplicate).
                    }
                    lastSendAt = System.currentTimeMillis();
                } else {
                    state.addLine("[SYS] 未连接服务端，无法发送", 0xFFFF6B6B);
                }
            }
            default -> {
                var mc = MinecraftClient.getInstance();
                if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatMessage(text);
                else state.addLine("[SYS] 未连接，无法发送", 0xFFFF6B6B);
            }
        }
    }

    private void sendCommand(String text) {
        String[] parts = text.substring(1).split("\\s+", 2);
        String cmd = parts[0].toLowerCase();
        String rest = parts.length > 1 ? parts[1].trim() : "";
        String kind = null, target = "", body = "";
        switch (cmd) {
            case "dm", "msg" -> {
                int sp = rest.indexOf(' ');
                if (sp < 0) { state.addLine("[SYS] 用法: /dm <玩家> <内容>", 0xFFFF6B6B); return; }
                target = rest.substring(0, sp); body = rest.substring(sp + 1).trim(); kind = ChatProtocol.K_DM;
            }
            case "g" -> {
                int sp = rest.indexOf(' ');
                if (sp < 0) { state.addLine("[SYS] 用法: /g <频道> <内容>", 0xFFFF6B6B); return; }
                target = rest.substring(0, sp); body = rest.substring(sp + 1).trim(); kind = ChatProtocol.K_GROUP;
            }
            case "join" -> {
                if (rest.isEmpty()) { state.addLine("[SYS] 用法: /join <频道>", 0xFFFF6B6B); return; }
                target = rest; kind = ChatProtocol.K_JOIN;
            }
            case "leave" -> {
                if (rest.isEmpty()) { state.addLine("[SYS] 用法: /leave <频道>", 0xFFFF6B6B); return; }
                target = rest; kind = ChatProtocol.K_LEAVE;
            }
            case "groups" -> kind = ChatProtocol.K_GROUPS;
            case "create" -> {
                if (rest.isEmpty()) { state.addLine("[SYS] 用法: /create <群名>", 0xFFFF6B6B); return; }
                target = rest; kind = ChatProtocol.K_GROUP_CREATE;
            }
            case "invite" -> {
                int sp = rest.indexOf(' ');
                if (sp < 0) { state.addLine("[SYS] 用法: /invite <群> <玩家>", 0xFFFF6B6B); return; }
                target = rest.substring(0, sp); body = rest.substring(sp + 1).trim(); kind = ChatProtocol.K_GROUP_INVITE;
            }
            default -> { state.addLine("[SYS] 未知命令: " + cmd, 0xFFFF6B6B); return; }
        }
        if (!MeowNetwork.request(kind, target, body)) state.addLine("[SYS] 未连接服务端", 0xFFFF6B6B);
    }

    // ---- input events ----

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            View[] views = View.values();
            for (int i = 0; i < views.length; i++) {
                if (hit(mx, my, tabX[i], tabY, tabW - 2, tabH)) {
                    setView(views[i]); return true;
                }
            }
            if (view != View.CHAT && (view == View.FORUM && forumView.needsBottomInput())
                    && hit(mx, my, bx, by, bw, bh)) { send(); return true; }
            if (view == View.FORUM) {
                String me = me();
                return forumView.mouseClicked(mx, my, layout, me, this::showViewToast) || super.mouseClicked(mx, my, button);
            }
            if (view == View.FEATURES) {
                return featureView.mouseClicked(mx, my, layout, me(), this::showViewToast)
                        || super.mouseClicked(mx, my, button);
            }
            if (hit(mx, my, plusX, plusY, plusW, plusH)) {
                MinecraftClient.getInstance().setScreen(new CreateGroupScreen(ctx, this)); return true;
            }
            if (hit(mx, my, setX, setY, setW, setH)) {
                MinecraftClient.getInstance().setScreen(new SettingsScreen(ctx, this));
                return true;
            }
            Session cur = current();
            if (cur.kind() == Kind.GROUP && MeowNetwork.groups().contains(cur.target())
                    && isGroupOwner(cur.target())
                    && hit(mx, my, manageX, manageY, manageW, manageH)) {
                MinecraftClient.getInstance().setScreen(new GroupManageScreen(ctx, this, cur.target()));
                return true;
            }
            if (applyingGroup != null && hit(mx, my, applyX, applyY, applyW, applyH)) {
                String type = groupTypeOf(applyingGroup);
                if (com.meow.overlay.core.ChatProtocol.G_RESTRICTED.equals(type)) {
                    MeowNetwork.applyGroup(applyingGroup);
                    appliedGroup = applyingGroup; // bar turns into "已申请，等待同意"
                } else {
                    MeowNetwork.request(com.meow.overlay.core.ChatProtocol.K_JOIN, applyingGroup, "");
                }
                return true;
            }
            if (hit(mx, my, bx, by, bw, bh)) { send(); return true; }
            if (pendingApplyShown != null) {
                String[] p = pendingApplyShown.split("\\|", -1);
                if (p.length >= 2) {
                    if (hit(mx, my, apkYesX, apkY, apkW, apkH)) {
                        MeowNetwork.decideGroup(p[1], true, p[0]);
                        MeowNetwork.clearPendingApply(pendingApplyShown);
                        MeowNetwork.requestGroupDirectory();
                        return true;
                    }
                    if (hit(mx, my, apkNoX, apkY, apkW, apkH)) {
                        MeowNetwork.decideGroup(p[1], false, p[0]);
                        MeowNetwork.clearPendingApply(pendingApplyShown);
                        return true;
                    }
                }
            }
            if (tpaRequest != null) {
                if (hit(mx, my, tpaAcceptX, tpaBtnY, tpaBtnW, tpaBtnH)) {
                    TpaStore.approve(tpaRequest, ctx); tpaRequest = null; return true;
                }
                if (hit(mx, my, tpaDenyX, tpaBtnY, tpaBtnW, tpaBtnH)) {
                    TpaStore.reject(tpaRequest, ctx); tpaRequest = null; return true;
                }
            }
            List<Session> sessions = sessions();
            int viewTop = sy + LIST_TOP;
            int visible = Math.max(1, (sh - LIST_TOP - 6) / ROW_H);
            int y = viewTop;
            for (int i = scroll; i < sessions.size() && i < scroll + visible; i++) {
                if (hit(mx, my, sx + 4, y, sw - 10, ROW_H - 2)) {
                    selected = i; selectedKey = sessionKey(sessions.get(i)); msgScroll = 0; return true;
                }
                y += ROW_H;
            }
            if (hit(mx, my, sx + 8, sy + 6, sw - 16, 16)) { MeowNetwork.refreshRoster(); return true; }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double amount) {
        if (view == View.FORUM) {
            if (mx >= sx && mx < sx + sw) return false;
            return forumView.mouseScrolled(mx, my, amount, layout);
        }
        if (view == View.FEATURES) {
            if (mx >= sx && mx < sx + sw) return false;
            return featureView.mouseScrolled(mx, my, amount, layout);
        }
        if (mx >= sx && mx < sx + sw) { scroll -= (int) amount; return true; }
        // message area: scroll back through history (amount>0 scrolls up in MC)
        if (mx >= this.mx && mx < this.mx + mw && my >= this.my && my < by) {
            msgScroll = Math.max(0, Math.min(messagesFor(current()).size() - 1,
                    msgScroll + (int) amount));
            return true;
        }
        return super.mouseScrolled(mx, my, amount);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (view == View.FEATURES && featureView.keyTyped(chr, modifiers, layout())) {
            return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { state.setVisible(false); return true; }
        if (view == View.FORUM && forumView.isComposing() && forumView.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        if (view == View.FEATURES && featureView.keyPressed(keyCode, scanCode, modifiers, layout())) {
            return true;
        }
        if (keyCode == 257 || keyCode == 335) {
            if (input != null && input.visible && input.isFocused()) { send(); return true; }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
