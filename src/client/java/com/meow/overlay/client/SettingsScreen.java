package com.meow.overlay.client;

import com.meow.overlay.core.DisplayConfig;
import com.meow.overlay.core.MeowContext;
import com.meow.overlay.core.PluginManager;
import com.meow.overlay.core.PluginStateStore;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Settings: display mode + plugin enable/disable + status. */
public final class SettingsScreen extends Screen {
    private final MeowContext ctx;
    private final Screen parent;
    private final PluginManager manager;
    private final PluginStateStore stateStore;
    private final DisplayConfig display;

    private static final int ROW_H = 20;
    private static final int PAD = 16;
    private static final int TITLE_Y = 12;
    private static final int BAR_Y = 30;      // mode + back buttons row
    private static final int HEADER_Y = 56;   // column header
    private static final int LIST_TOP = 70;   // first plugin row
    private static final int BTN_H = 18;

    private int listX, listW, listBottom;
    private int modeBtnX, modeBtnW = 110;
    private int backBtnX, backBtnW = 60;
    private int scroll = 0, maxScroll = 0;

    private record Row(String id, String name, String version, String source,
                       String status, boolean enabled, String error) {}

    public SettingsScreen(MeowContext ctx, Screen parent) {
        super(Text.literal("Meow Settings"));
        this.ctx = ctx;
        this.parent = parent;
        this.manager = ctx.manager();
        this.stateStore = ctx.stateStore();
        this.display = ctx.display();
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        super.init();
        listX = PAD;
        listW = Math.min(600, this.width - PAD * 2);
        listBottom = this.height - 12;
        modeBtnX = listX;
        backBtnX = listX + listW - backBtnW;
    }

    private List<Row> rows() {
        List<Row> out = new ArrayList<>();
        for (Map.Entry<String, PluginManager.Candidate> e : manager.known().entrySet()) {
            String id = e.getKey();
            PluginManager.Candidate c = e.getValue();
            var m = c.meta();
            String src = c.source().builtin() ? "builtin" : "external";
            boolean enabled = !stateStore.isDisabled(id);
            PluginManager.LoadedPlugin lp = manager.loaded().get(id);
            String status = !enabled ? "DISABLED" : (lp != null ? lp.status() : "PENDING");
            out.add(new Row(id, m.name(), m.version(), src, status,
                    enabled, manager.errorOf(id)));
        }
        out.sort(Comparator.comparing(Row::source).thenComparing(Row::id));
        return out;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, this.width, this.height, 0xF0000000);
        var tr = MinecraftClient.getInstance().textRenderer;

        // title (own row, no overlap)
        context.drawTextWithShadow(tr, "Meow Overlay - Settings", listX, TITLE_Y, 0xFF7FD1C1);

        // control buttons
        boolean modeHover = hit(mouseX, mouseY, modeBtnX, BAR_Y, modeBtnW, BTN_H);
        context.fill(modeBtnX, BAR_Y, modeBtnX + modeBtnW, BAR_Y + BTN_H,
                modeHover ? 0xFF3A5A55 : 0xFF243835);
        context.drawCenteredTextWithShadow(tr, "Mode: " + display.getMode().name(),
                modeBtnX + modeBtnW / 2, BAR_Y + 5, 0xFF7FD1C1);

        boolean backHover = hit(mouseX, mouseY, backBtnX, BAR_Y, backBtnW, BTN_H);
        context.fill(backBtnX, BAR_Y, backBtnX + backBtnW, BAR_Y + BTN_H,
                backHover ? 0xFF3A5A55 : 0xFF243835);
        context.drawCenteredTextWithShadow(tr, "Back", backBtnX + backBtnW / 2, BAR_Y + 5, 0xFF7FD1C1);

        // column headers (own row)
        context.drawTextWithShadow(tr, "Plugin (id / version / source)", listX + 4, HEADER_Y, 0xFF9AA5B1);
        context.drawTextWithShadow(tr, "state / toggle", listX + listW - 110, HEADER_Y, 0xFF9AA5B1);

        List<Row> rows = rows();
        int visibleRows = Math.max(1, (listBottom - LIST_TOP) / ROW_H);
        maxScroll = Math.max(0, rows.size() - visibleRows);
        scroll = Math.max(0, Math.min(maxScroll, scroll));

        int sy = LIST_TOP;
        for (int i = scroll; i < rows.size() && i < scroll + visibleRows; i++) {
            Row r = rows.get(i);
            boolean rowHover = mouseY >= sy && mouseY < sy + ROW_H;
            context.fill(listX, sy, listX + listW, sy + ROW_H - 1,
                    rowHover ? 0xFF223533 : 0xFF162422);
            int color = switch (r.status) {
                case "OK" -> 0xFFFFFFFF;
                case "FAILED" -> 0xFFFF6B6B;
                default -> 0xFF9AA5B1;
            };
            // label on left, status + toggle on right - never same x
            String label = r.name + "  (" + r.id + " v" + r.version + " / " + r.source + ")";
            context.drawTextWithShadow(tr, label, listX + 6, sy + 4, color);
            String state = r.status + (r.error != null ? "!" : "");
            context.drawTextWithShadow(tr, state, listX + listW - 106, sy + 4, color);
            String toggle = r.enabled ? "[ON]" : "[OFF]";
            context.drawTextWithShadow(tr, toggle, listX + listW - 48, sy + 4,
                    r.enabled ? 0xFF7FD1C1 : 0xFF9AA5B1);
            sy += ROW_H;
        }

        // error tooltip for hovered row (separate line below list, no overlap)
        if (mouseY >= LIST_TOP && mouseY < sy) {
            int idx = (int) ((mouseY - LIST_TOP) / ROW_H) + scroll;
            if (idx >= 0 && idx < rows.size()) {
                Row r = rows.get(idx);
                if (r.error != null) {
                    context.fill(listX, listBottom - 14, listX + listW, listBottom, 0xE0201010);
                    context.drawTextWithShadow(tr, "! " + r.error, listX + 6, listBottom - 12, 0xFFFF6B6B);
                }
            }
        }
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return super.mouseClicked(mx, my, button);

        if (hit(mx, my, modeBtnX, BAR_Y, modeBtnW, BTN_H)) {
            display.toggle();
            ctx.overlay().setDisplayConfig(display);
            return true;
        }
        if (hit(mx, my, backBtnX, BAR_Y, backBtnW, BTN_H)) {
            MinecraftClient.getInstance().setScreen(parent);
            return true;
        }

        List<Row> rows = rows();
        int visibleRows = Math.max(1, (listBottom - LIST_TOP) / ROW_H);
        int idx = (int) ((my - LIST_TOP) / ROW_H) + scroll;
        // only the toggle column triggers enable/disable - prevents accidental row clicks
        int toggleX = listX + listW - 52;
        if (mx >= toggleX && mx < listX + listW && my >= LIST_TOP && my < listBottom
                && idx >= 0 && idx < rows.size() && idx < scroll + visibleRows) {
            Row r = rows.get(idx);
            if (r.enabled) manager.disable(r.id); else manager.enable(r.id);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double amount) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) amount));
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { // ESC -> back to overlay
            MinecraftClient.getInstance().setScreen(parent);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
