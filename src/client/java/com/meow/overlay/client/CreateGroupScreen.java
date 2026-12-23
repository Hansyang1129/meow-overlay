package com.meow.overlay.client;

import com.meow.overlay.core.ChatProtocol;
import com.meow.overlay.core.MeowContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

import java.util.List;

/** Standalone create-group dialog: name + online players checklist. Own screen = no z-order issues. */
public final class CreateGroupScreen extends Screen {
    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_DIM = 0xFF7E8B8C;

    private final MeowContext ctx;
    private final Screen parent;
    private TextFieldWidget nameField;
    private final java.util.Set<String> checked = new java.util.LinkedHashSet<>();

    private int px, py, pw = 320, ph = 320;
    private int createX, createY, createW = 70, createH = 16;
    private int closeX, closeY, closeW = 16, closeH = 14;
    private String selectedType = com.meow.overlay.core.ChatProtocol.G_PUBLIC;
    private int typeX1, typeX2, typeX3, typeY, typeW = 52, typeH = 14;

    public CreateGroupScreen(MeowContext ctx, Screen parent) {
        super(Text.literal("创建群聊"));
        this.ctx = ctx;
        this.parent = parent;
    }

    /** Candidate players: online first, then offline (from the server-known roster). */
    private List<String> candidates() {
        List<String> out = new java.util.ArrayList<>();
        String me = me();
        for (String p : MeowNetwork.online()) if (!p.equalsIgnoreCase(me)) out.add(p);
        for (String p : MeowNetwork.offline()) if (!p.equalsIgnoreCase(me)) out.add(p);
        return out;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        super.init();
        pw = Math.min(340, this.width - 40);
        ph = Math.min(360, this.height - 40);
        px = (this.width - pw) / 2;
        py = (this.height - ph) / 2;
        var tr = MinecraftClient.getInstance().textRenderer;
        nameField = new TextFieldWidget(tr, px + 58, py + 28, pw - 70, 16, Text.literal(""));
        nameField.setMaxLength(32);
        nameField.setPlaceholder(Text.literal("输入群名"));
        addDrawableChild(nameField);
        setInitialFocus(nameField);
        createX = px + pw - createW - 12; createY = py + ph - 28;
        closeX = px + pw - 22; closeY = py + 6;
    }

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, float delta) {
        c.fill(0, 0, this.width, this.height, 0x90000000);
        c.fill(px, py, px + pw, py + ph, 0xFF1A2426);
        frame(c, px, py, pw, ph);
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawTextWithShadow(tr, "创建群聊", px + 12, py + 10, C_ACCENT);
        button(c, closeX, closeY, closeW, closeH, "×", mouseX, mouseY, 0xFF243835);
        c.drawTextWithShadow(tr, "群名:", px + 12, py + 32, C_DIM);
        nameField.render(c, mouseX, mouseY, delta);

        c.drawTextWithShadow(tr, "类型:", px + 12, py + 54, C_DIM);
        typeX1 = px + 52; typeX2 = typeX1 + typeW + 6; typeX3 = typeX2 + typeW + 6; typeY = py + 51;
        typeBtn(c, typeX1, typeY, "公开", selectedType.equals(com.meow.overlay.core.ChatProtocol.G_PUBLIC), mouseX, mouseY);
        typeBtn(c, typeX2, typeY, "限制", selectedType.equals(com.meow.overlay.core.ChatProtocol.G_RESTRICTED), mouseX, mouseY);
        typeBtn(c, typeX3, typeY, "私密", selectedType.equals(com.meow.overlay.core.ChatProtocol.G_PRIVATE), mouseX, mouseY);

        c.drawTextWithShadow(tr, "选择成员 (在线 + 离线):", px + 12, py + 76, C_DIM);

        List<String> candidates = candidates();
        int rowY = py + 94;
        int maxRows = 9;
        for (String p : candidates) {
            if (maxRows-- <= 0) break;
            boolean on = checked.contains(p);
            c.fill(px + 12, rowY, px + 26, rowY + 14, on ? 0xFF2E5A52 : 0xFF243234);
            if (on) c.drawCenteredTextWithShadow(tr, "✓", px + 19, rowY + 3, C_ACCENT);
            boolean offline = MeowNetwork.offline().contains(p);
            int col = offline ? 0xFF8B9596 : 0xFFFFFFFF;
            c.drawTextWithShadow(tr, p + (offline ? " (离线)" : ""), px + 32, rowY + 3, col);
            rowY += 18;
        }
        if (candidates.isEmpty()) c.drawTextWithShadow(tr, "(暂无可选玩家)", px + 12, rowY, C_DIM);

        button(c, createX, createY, createW, createH, "创建", mouseX, mouseY, 0xFF2E5A52);
    }

    private void frame(DrawContext c, int x, int y, int w, int h) {
        c.fill(x, y, x + w, y + 1, C_ACCENT);
        c.fill(x, y + h - 1, x + w, y + h, C_ACCENT);
        c.fill(x, y, x + 1, y + h, C_ACCENT);
        c.fill(x + w - 1, y, x + w, y + h, C_ACCENT);
    }

    private void typeBtn(DrawContext c, int x, int y, String label, boolean on, int mx, int my) {
        boolean hover = mx >= x && mx < x + typeW && my >= y && my < y + typeH;
        c.fill(x, y, x + typeW, y + typeH, on ? 0xFF2E5A52 : (hover ? 0xFF3A5A55 : 0xFF243835));
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawCenteredTextWithShadow(tr, label, x + typeW / 2, y + 3, on ? C_ACCENT : C_DIM);
    }

    private void button(DrawContext c, int x, int y, int w, int h, String s, int mx, int my, int bg) {
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        c.fill(x, y, x + w, y + h, hover ? 0xFF3A5A55 : bg);
        c.fill(x, y, x + w, y + 1, C_ACCENT);
        var tr = MinecraftClient.getInstance().textRenderer;
        c.drawCenteredTextWithShadow(tr, s, x + w / 2, y + (h - 8) / 2, C_ACCENT);
    }

    private String me() {
        var p = MinecraftClient.getInstance().player;
        return p == null ? "" : p.getName().getString();
    }

    private void create() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            ctx.overlay().addLine("[SYS] 群名不能为空", 0xFFFF6B6B);
            return;
        }
        MeowNetwork.createGroup(name, selectedType);
        for (String p : checked) MeowNetwork.request(ChatProtocol.K_GROUP_INVITE, name, p);
        ctx.overlay().addLine("[SYS] 已创建群 " + name + "，邀请 " + checked.size() + " 人", 0xFF8FD3C7);
        MinecraftClient.getInstance().setScreen(parent);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (hit(mx, my, closeX, closeY, closeW, closeH)) {
                MinecraftClient.getInstance().setScreen(parent); return true;
            }
            if (hit(mx, my, createX, createY, createW, createH)) { create(); return true; }
            if (hit(mx, my, typeX1, typeY, typeW, typeH)) { selectedType = com.meow.overlay.core.ChatProtocol.G_PUBLIC; return true; }
            if (hit(mx, my, typeX2, typeY, typeW, typeH)) { selectedType = com.meow.overlay.core.ChatProtocol.G_RESTRICTED; return true; }
            if (hit(mx, my, typeX3, typeY, typeW, typeH)) { selectedType = com.meow.overlay.core.ChatProtocol.G_PRIVATE; return true; }
            int rowY = py + 94;
            int max = 9;
            for (String p : candidates()) {
                if (max-- <= 0) break;
                if (hit(mx, my, px + 12, rowY, pw - 24, 14)) {
                    if (!checked.add(p)) checked.remove(p);
                    return true;
                }
                rowY += 18;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { MinecraftClient.getInstance().setScreen(parent); return true; }
        if (keyCode == 257 || keyCode == 335) { create(); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
