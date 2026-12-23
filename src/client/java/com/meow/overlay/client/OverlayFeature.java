package com.meow.overlay.client;

import net.minecraft.client.gui.DrawContext;

import java.util.function.Consumer;

/**
 * Extension point for the "功能" view.
 * Register a feature via {@link #register(OverlayFeature)} and it appears in the
 * left-hand feature list; its renderer owns the right-hand draw area.
 */
public interface OverlayFeature {
    String id();
    String label();

    /** Render into the right-hand content area (below the header, above the input box). */
    void render(DrawContext c, int mouseX, int mouseY, OverlayLayout layout);

    /** Return true when the click was consumed. */
    default boolean mouseClicked(double mx, double my, OverlayLayout layout,
                                 String me, Consumer<String> feedback) { return false; }

    default boolean mouseScrolled(double mx, double my, double amount, OverlayLayout layout) { return false; }

    /** Return true when a typed character was consumed by this feature. */
    default boolean keyTyped(char chr, int modifiers, OverlayLayout layout) { return false; }

    /** Return true when a key press was consumed by this feature. */
    default boolean keyPressed(int keyCode, int scanCode, int modifiers, OverlayLayout layout) { return false; }

    default String placeholder() { return ""; }

    default void onShow() {}
}
