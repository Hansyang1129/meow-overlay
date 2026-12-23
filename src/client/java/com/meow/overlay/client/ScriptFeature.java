package com.meow.overlay.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import org.graalvm.polyglot.Value;

import java.util.function.Consumer;

/**
 * Generic bridge letting an external JS plugin draw one entry in the "功能" view.
 * The JS callbacks receive a narrow {@link Draw} surface (no raw Minecraft handles).
 */
public final class ScriptFeature implements OverlayFeature {
    private final String id, label;
    private final Value renderer, clickHandler, scrollHandler, keyHandler;

    public ScriptFeature(String id, String label, Value renderer, Value clickHandler, Value scrollHandler) {
        this(id, label, renderer, clickHandler, scrollHandler, null);
    }

    public ScriptFeature(String id, String label, Value renderer, Value clickHandler,
                         Value scrollHandler, Value keyHandler) {
        this.id = id;
        this.label = label;
        this.renderer = renderer;
        this.clickHandler = clickHandler;
        this.scrollHandler = scrollHandler;
        this.keyHandler = keyHandler;
    }

    @Override public String id() { return id; }
    @Override public String label() { return label; }

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, OverlayLayout layout) {
        if (renderer == null || !renderer.canExecute()) return;
        try {
            renderer.executeVoid(new Draw(c, layout, mouseX, mouseY));
        } catch (Exception e) {
            System.err.println("[meow][" + id + "] feature render failed: " + e.getMessage());
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, OverlayLayout layout,
                                String me, Consumer<String> feedback) {
        if (clickHandler == null || !clickHandler.canExecute()) return false;
        try {
            return clickHandler.execute(new Draw(null, layout, (int) mx, (int) my)).asBoolean();
        } catch (Exception e) {
            System.err.println("[meow][" + id + "] feature click failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double amount, OverlayLayout layout) {
        if (scrollHandler == null || !scrollHandler.canExecute()) return false;
        if (mx < layout.mx() || mx > layout.mx() + layout.mw()
                || my < layout.my() || my > layout.my() + layout.mh()) return false;
        try {
            return scrollHandler.execute(new Draw(null, layout, (int) mx, (int) my), amount).asBoolean();
        } catch (Exception e) {
            System.err.println("[meow][" + id + "] feature scroll failed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public boolean keyTyped(char chr, int modifiers, OverlayLayout layout) {
        return fireKey("char", 0, chr, modifiers, layout);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers, OverlayLayout layout) {
        return fireKey("key", keyCode, '\0', modifiers, layout);
    }

    private boolean fireKey(String type, int code, char chr, int modifiers, OverlayLayout layout) {
        if (keyHandler == null || !keyHandler.canExecute()) return false;
        try {
            return keyHandler.execute(new Draw(null, layout, 0, 0), type, code, String.valueOf(chr), modifiers).asBoolean();
        } catch (Exception e) {
            System.err.println("[meow][" + id + "] feature key failed: " + e.getMessage());
            return false;
        }
    }

    /** Narrow drawing surface exposed to plugins. */
    public static final class Draw {
        private final DrawContext ctx;
        private final OverlayLayout layout;
        private final int mouseX, mouseY;

        Draw(DrawContext ctx, OverlayLayout layout, int mouseX, int mouseY) {
            this.ctx = ctx;
            this.layout = layout;
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        public int sx() { return layout.sx(); }
        public int sy() { return layout.sy(); }
        public int sw() { return layout.sw(); }
        public int sh() { return layout.sh(); }
        public int mx() { return layout.mx(); }
        public int my() { return layout.my(); }
        public int mw() { return layout.mw(); }
        public int mh() { return layout.mh(); }
        public int mouseX() { return mouseX; }
        public int mouseY() { return mouseY; }

        // JS passes 0xFFRRGGBB as a double (> Integer.MAX_VALUE); a direct (int)
        // cast saturates to 0x7FFFFFFF (white). Go through long to wrap correctly.
        private static int argb(double color) { return (int) (long) color; }

        public void fill(int x0, int y0, int x1, int y1, double color) {
            if (ctx != null) ctx.fill(x0, y0, x1, y1, argb(color));
        }

        public void text(int x, int y, String value, double color) {
            if (ctx == null) return;
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            ctx.drawTextWithShadow(tr, value == null ? "" : value, x, y, argb(color));
        }

        /** Exact pixel width of a string in the current Minecraft font. */
        public double measure(String value) {
            TextRenderer tr = MinecraftClient.getInstance().textRenderer;
            return tr.getWidth(value == null ? "" : value);
        }

        /** Native Minecraft tooltip drawn above all overlay content. */
        public void tooltip(Value lines, int x, int y) {
            if (ctx == null || lines == null || !lines.hasArrayElements()) return;
            java.util.List<net.minecraft.text.Text> texts = new java.util.ArrayList<>();
            for (long i = 0; i < lines.getArraySize(); i++) {
                String s = lines.getArrayElement(i).asString();
                texts.add(net.minecraft.text.Text.literal(s == null ? "" : s));
            }
            if (!texts.isEmpty()) {
                ctx.drawTooltip(MinecraftClient.getInstance().textRenderer, texts, x, y);
            }
        }
    }
}
