package com.meow.overlay.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

import java.util.List;
import java.util.function.Consumer;

/**
 * "功能" view: left-hand feature list, right-hand area owned by the selected
 * {@link OverlayFeature}. Register new features via {@link FeatureRegistry#register}.
 */
public final class FeatureView {
    private static final int C_ACCENT = 0xFF7FD1C1;
    private static final int C_DIM = 0xFF7E8B8C;
    private static final int C_PANEL = 0xFF1A2426;
    private static final int C_ROW_SEL = 0xFF2C4A45;

    private static final int ROW_H = 26;
    private String selectedId = null;
    private int rowX, rowY, rowW, rowH = 22;

    private OverlayFeature current() {
        List<OverlayFeature> all = FeatureRegistry.all();
        if (all.isEmpty()) return null;
        for (OverlayFeature f : all) if (f.id().equals(selectedId)) return f;
        selectedId = all.get(0).id();
        all.get(0).onShow();
        return all.get(0);
    }

    public void onShow() { current(); }

    public String placeholder() {
        OverlayFeature f = current();
        return f == null ? "功能视图" : f.placeholder();
    }

    public void render(DrawContext c, int mouseX, int mouseY, OverlayLayout L) {
        var tr = MinecraftClient.getInstance().textRenderer;
        int top = L.sy() + L.tabH();
        c.fill(L.sx(), top, L.sx() + L.sw(), L.sy() + L.sh(), C_PANEL);
        c.fill(L.sx() + L.sw() - 1, top, L.sx() + L.sw(), L.sy() + L.sh(), 0xFF2A3A3C);
        c.drawTextWithShadow(tr, "功能", L.sx() + 12, top + 9, C_ACCENT);
        c.fill(L.sx() + 8, top + 22, L.sx() + L.sw() - 8, top + 23, 0xFF2A3A3C);

        rowX = L.sx() + 8; rowY = top + 26; rowW = L.sw() - 16;
        List<OverlayFeature> all = FeatureRegistry.all();
        int y = rowY;
        for (OverlayFeature f : all) {
            boolean sel = f.id().equals(selectedId);
            boolean hover = hit(mouseX, mouseY, rowX, y, rowW, rowH - 2);
            c.fill(rowX, y, rowX + rowW, y + rowH - 2,
                    sel ? C_ROW_SEL : (hover ? 0xFF243234 : C_PANEL));
            c.drawTextWithShadow(tr, f.label(), rowX + 10, y + 6, sel ? 0xFFFFFFFF : 0xC8D2D2);
            if (sel) c.drawTextWithShadow(tr, "▸", rowX + rowW - 14, y + 6, C_ACCENT);
            y += ROW_H;
        }
        c.drawTextWithShadow(tr, "共 " + all.size() + " 项", L.sx() + 12, L.sy() + L.sh() - 16, C_DIM);

        OverlayFeature f = current();
        if (f != null) f.render(c, mouseX, mouseY, L);
        else c.drawTextWithShadow(tr, "暂无已注册功能", L.mx() + 16, L.my() + 42, C_DIM);
    }

    public boolean mouseClicked(double mx, double my, OverlayLayout L,
                                String me, Consumer<String> feedback) {
        List<OverlayFeature> all = FeatureRegistry.all();
        int y = rowY;
        for (OverlayFeature f : all) {
            if (hit(mx, my, rowX, y, rowW, rowH - 2)) {
                if (!f.id().equals(selectedId)) { selectedId = f.id(); f.onShow(); }
                return true;
            }
            y += ROW_H;
        }
        OverlayFeature f = current();
        return f != null && mx >= L.mx() && f.mouseClicked(mx, my, L, me, feedback);
    }

    public boolean mouseScrolled(double mx, double my, double amount, OverlayLayout L) {
        OverlayFeature f = current();
        return f != null && mx >= L.mx() && f.mouseScrolled(mx, my, amount, L);
    }

    public boolean keyTyped(char chr, int modifiers, OverlayLayout L) {
        OverlayFeature f = current();
        return f != null && f.keyTyped(chr, modifiers, L);
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers, OverlayLayout L) {
        OverlayFeature f = current();
        return f != null && f.keyPressed(keyCode, scanCode, modifiers, L);
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
