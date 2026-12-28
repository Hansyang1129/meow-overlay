package com.meow.overlay.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Shared overlay state. Written by plugins via API, read by OverlayScreen. */
public final class OverlayState {
    public record Line(String text, int color) {}

    private volatile boolean visible = false;
    private final List<Line> lines = Collections.synchronizedList(new ArrayList<>());
    private volatile String title = "Meow Overlay";
    private static final int MAX_LINES = 5000;

    // client-side hook: applies Screen open/close on visibility change
    private volatile Consumer<Boolean> visibilityListener = null;
    private volatile DisplayConfig displayConfig = null;

    public boolean isVisible() { return visible; }
    public void setVisible(boolean v) {
        if (visible != v) {
            visible = v;
            Consumer<Boolean> l = visibilityListener;
            if (l != null) l.accept(v);
        }
    }
    public void toggle() { setVisible(!visible); }

    public void setVisibilityListener(Consumer<Boolean> l) { this.visibilityListener = l; }
    public void setDisplayConfig(DisplayConfig c) { this.displayConfig = c; }
    public DisplayConfig.Mode displayMode() {
        return displayConfig == null ? DisplayConfig.Mode.FULL : displayConfig.getMode();
    }

    public void setTitle(String t) { title = t; }
    public String getTitle() { return title; }

    public void addLine(String text) { addLine(text, 0xFFFFFF); }

    public void addLine(String text, int color) {
        lines.add(new Line(text == null ? "" : text, color));
        while (lines.size() > MAX_LINES) lines.remove(0);
    }

    public void clear() { lines.clear(); }

    public List<Line> getLines() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    public int lineCount() { return lines.size(); }
}
