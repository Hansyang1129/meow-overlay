package com.meow.overlay.client;

import com.meow.overlay.core.ChatProtocol;
import com.meow.overlay.core.MeowContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.List;

/** Manage a group: rename, kick members, add members (online + offline), dismiss. Owner-only on server. */
public final class GroupManageScreen extends Screen {
    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_DIM = 0xFF7E8B8C;
    private static final int C_WARN = 0xFFFF6B6B;

    private final MeowContext ctx;
    private final Screen parent;
    private final String group;
    private TextFieldWidget renameField;
    private final java.util.Set<String> toAdd = new java.util.LinkedHashSet<>();

    private int px, py, pw = 400, ph = 420;
    private int renameX, renameY, renameW = 60, renameH = 14;
    private int addX, addY, addW = 52, addH = 14;
    private int dismissX, dismissY, dismissW = 60, dismissH = 14;
    private int typeX, typeY, typeW = 44, typeH = 13;
    private final java.util.List<int[]> typeBtns = new java.util.ArrayList<>();
    private final java.util.List<String> typeVals = java.util.List.of(
            ChatProtocol.G_PUBLIC, ChatProtocol.G_RESTRICTED, ChatProtocol.G_PRIVATE);
    private int closeX, closeY;
    private final java.util.List<int[]> kickBtns = new java.util.ArrayList<>();
    private final java.util.List<int[]> addRows = new java.util.ArrayList<>();

    public GroupManageScreen(MeowContext ctx, Screen parent, String group) {
        super(Text.literal("管理群聊"));
        this.ctx = ctx;
        this.parent = parent;
        this.group = group;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        super.init();
        pw = Math.min(440, this.width - 40);
        ph = Math.min(460, this.height - 40);
        px = (this.width - pw) / 2;
        py = (this.height - ph) / 2;
        var tr = MinecraftClient.getInstance().textRenderer;
        renameField = new TextFieldWidget(tr, px + 52, py + 26, pw - 124, 16, Text.literal(""));
        renameField.setMaxLength(32);
        renameField.setPlaceholder(Text.literal("新群名"));
        addDrawableChild(renameField);
        closeX = px + pw - 22; closeY = py + 6;
        renameX = px + pw - renameW - 12; renameY = py + 26;
        dismissX = px + 12; dismissY = py + ph - 28;
        addX = px + pw - addW - 12; addY = py + ph - 28;
    }

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, float delta) {
        c.fill(0, 0, this.width, this.height, 0x90000000);
        c.fill(px, py, px + pw, py + ph, 0xFF1A2426);
        frame(c, px, py, pw, ph);
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawTextWithShadow(tr, "管理群聊 - " + group, px + 12, py + 10, C_ACCENT);
        button(c, closeX, closeY, 16, 14, "×", mouseX, mouseY, 0xFF243835);

        // rename
        c.drawTextWithShadow(tr, "改名:", px + 12, py + 31, C_DIM);
        renameField.render(c, mouseX, mouseY, delta);
        button(c, renameX, renameY, renameW, renameH, "改名", mouseX, mouseY, 0xFF2E5A52);

        // visibility type switch (owner only)
        c.drawTextWithShadow(tr, "类型:", px + 12, py + 49, C_DIM);
        typeBtns.clear();
        String curType = MeowNetwork.groupType(group);
        int tx = px + 52;
        for (int i = 0; i < typeVals.size(); i++) {
            String v = typeVals.get(i);
            String label = switch (v) {
                case ChatProtocol.G_RESTRICTED -> "限制";
                case ChatProtocol.G_PRIVATE -> "私密";
                default -> "公开";
            };
            boolean active = v.equals(curType);
            button(c, tx, py + 44, typeW, typeH, label, mouseX, mouseY,
                    active ? 0xFF2E5A52 : 0xFF243835);
            typeBtns.add(new int[]{tx, py + 44, typeW, typeH});
            tx += typeW + 4;
        }

        // members with kick
        c.drawTextWithShadow(tr, "群成员 (点 × 移除):", px + 12, py + 68, C_DIM);
        kickBtns.clear();
        List<String> members = MeowNetwork.groupMembers(group);
        int rowY = py + 86;
        int maxRows = 6;
        for (String m : members) {
            if (maxRows-- <= 0) break;
            c.drawTextWithShadow(tr, m, px + 16, rowY + 3, 0xFFFFFFFF);
            int kx = px + pw - 32;
            kickBtns.add(new int[]{kx, rowY, 20, 13});
            button(c, kx, rowY, 20, 13, "×", mouseX, mouseY, 0xFF3A2020);
            rowY += 18;
        }
        if (members.isEmpty()) c.drawTextWithShadow(tr, "(无成员)", px + 16, rowY, C_DIM);

        // add candidates: online + offline
        int listTop = rowY + 14;
        c.drawTextWithShadow(tr, "添加成员 (在线 + 离线):", px + 12, listTop, C_DIM);
        addRows.clear();
        int arY = listTop + 18;
        int addMax = 6;
        for (String p : candidates()) {
            if (addMax-- <= 0) break;
            boolean on = toAdd.contains(p);
            c.fill(px + 12, arY, px + 26, arY + 13, on ? 0xFF2E5A52 : 0xFF243234);
            if (on) c.drawCenteredTextWithShadow(tr, "✓", px + 19, arY + 2, C_ACCENT);
            boolean offline = MeowNetwork.offline().contains(p);
            c.drawTextWithShadow(tr, p + (offline ? " (离线)" : ""), px + 32, arY + 2,
                    offline ? 0xFF8B9596 : 0xFFFFFFFF);
            addRows.add(new int[]{px + 12, arY, pw - 24, 13});
            arY += 16;
        }
        if (candidates().isEmpty()) c.drawTextWithShadow(tr, "(暂无可选玩家)", px + 12, arY, C_DIM);

        // footer
        button(c, dismissX, dismissY, dismissW, dismissH, "解散群", mouseX, mouseY, 0xFF3A2020);
        button(c, addX, addY, addW, addH, "加成员", mouseX, mouseY, 0xFF2E5A52);
    }

    private List<String> candidates() {
        List<String> out = new java.util.ArrayList<>();
        String me = me();
        List<String> members = MeowNetwork.groupMembers(group);
        for (String p : MeowNetwork.online()) if (!p.equalsIgnoreCase(me) && !members.contains(p)) out.add(p);
        for (String p : MeowNetwork.offline()) if (!p.equalsIgnoreCase(me) && !members.contains(p)) out.add(p);
        return out;
    }

    private String me() {
        var p = MinecraftClient.getInstance().player;
        return p == null ? "" : p.getName().getString();
    }

    private void frame(DrawContext c, int x, int y, int w, int h) {
        c.fill(x, y, x + w, y + 1, C_ACCENT);
        c.fill(x, y + h - 1, x + w, y + h, C_ACCENT);
        c.fill(x, y, x + 1, y + h, C_ACCENT);
        c.fill(x + w - 1, y, x + w, y + h, C_ACCENT);
    }

    private void button(DrawContext c, int x, int y, int w, int h, String s, int mx, int my, int bg) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        c.fill(x, y, x + w, y + h, hover ? 0xFF4A5A55 : bg);
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawCenteredTextWithShadow(tr, s, x + w / 2, y + (h - 8) / 2, bg == C_WARN ? C_WARN : C_ACCENT);
    }

    private void doRename() {
        String name = renameField.getText().trim();
        if (name.isEmpty()) { ctx.overlay().addLine("[SYS] 新群名不能为空", C_WARN); return; }
        MeowNetwork.renameGroup(group, name);
        MinecraftClient.getInstance().setScreen(parent);
    }

    private void doAdd() {
        int n = toAdd.size();
        for (String p : toAdd) MeowNetwork.request(ChatProtocol.K_GROUP_INVITE, group, p);
        ctx.overlay().addLine("[SYS] 已添加 " + n + " 人到 " + group, C_ACCENT);
        toAdd.clear();
        // refresh roster so the panel/overlay shows the new members
        MeowNetwork.requestGroupMembers(group);
        MeowNetwork.refreshRoster();
        MinecraftClient.getInstance().setScreen(parent);
    }

    private void doDismiss() {
        MeowNetwork.dismissGroup(group);
        ctx.overlay().addLine("[SYS] 已解散群 " + group, C_WARN);
        MinecraftClient.getInstance().setScreen(parent);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (hit(mx, my, closeX, closeY, 16, 14)) { MinecraftClient.getInstance().setScreen(parent); return true; }
            if (hit(mx, my, renameX, renameY, renameW, renameH)) { doRename(); return true; }
            if (hit(mx, my, addX, addY, addW, addH)) { doAdd(); return true; }
            if (hit(mx, my, dismissX, dismissY, dismissW, dismissH)) { doDismiss(); return true; }
            for (int i = 0; i < typeBtns.size(); i++) {
                int[] b = typeBtns.get(i);
                if (hit(mx, my, b[0], b[1], b[2], b[3])) {
                    MeowNetwork.setGroupType(group, typeVals.get(i));
                    MinecraftClient.getInstance().setScreen(parent);
                    return true;
                }
            }
            for (int[] b : kickBtns) {
                if (hit(mx, my, b[0], b[1], b[2], b[3])) {
                    int idx = kickBtns.indexOf(b);
                    List<String> members = MeowNetwork.groupMembers(group);
                    if (idx >= 0 && idx < members.size()) {
                        MeowNetwork.kickGroupMember(group, members.get(idx));
                        MeowNetwork.requestGroupMembers(group);
                    }
                    return true;
                }
            }
            for (int[] r : addRows) {
                if (hit(mx, my, r[0], r[1], r[2], r[3])) {
                    int idx = addRows.indexOf(r);
                    List<String> c = candidates();
                    if (idx >= 0 && idx < c.size()) {
                        String p = c.get(idx);
                        if (!toAdd.add(p)) toAdd.remove(p);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { MinecraftClient.getInstance().setScreen(parent); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
