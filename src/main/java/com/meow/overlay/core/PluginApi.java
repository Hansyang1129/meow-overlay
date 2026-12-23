package com.meow.overlay.core;

import org.graalvm.polyglot.Value;

/**
 * The only host object exposed to JS plugins as global `meow`.
 * Narrow surface: no raw file/network access. Capabilities added explicitly.
 */
public final class PluginApi {
    private final String pluginId;
    private final RuntimeEnv runtime;
    private final EventBus events;
    private final Hotkeys hotkeys;
    private final OverlayState overlay;
    private final PluginStateStore stateStore;
    private final PluginManager manager;

    public PluginApi(String pluginId, RuntimeEnv runtime, EventBus events, Hotkeys hotkeys,
                     OverlayState overlay, PluginStateStore stateStore, PluginManager manager) {
        this.pluginId = pluginId;
        this.runtime = runtime;
        this.events = events;
        this.hotkeys = hotkeys;
        this.overlay = overlay;
        this.stateStore = stateStore;
        this.manager = manager;
    }

    public void log(String msg) {
        System.out.println("[meow][" + pluginId + "] " + msg);
    }

    public void warn(String msg) {
        System.err.println("[meow][" + pluginId + "] WARN " + msg);
    }

    public String id() { return pluginId; }
    public String env() { return runtime.name().toLowerCase(); }
    public boolean isClient() { return runtime == RuntimeEnv.CLIENT; }
    public boolean isServer() { return runtime == RuntimeEnv.SERVER; }

    public void on(String event, Value callback) { events.on(event, callback); }
    public void emit(String event, Object... args) { events.emit(event, args); }

    /** Binds a combo (2+ keys). Single-key bindings are rejected by core. */
    public void bindCombo(int[] keys, Value callback, String label) {
        hotkeys.bind(keys, callback, label);
    }

    // ---- overlay (client-only; no-op on server) ----

    public void toggleOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.toggle(); }
    public void showOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.setVisible(true); }
    public void hideOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.setVisible(false); }
    public boolean isOverlayVisible() { return runtime == RuntimeEnv.CLIENT && overlay.isVisible(); }
    public void setTitle(String title) { if (runtime == RuntimeEnv.CLIENT) overlay.setTitle(title); }
    public void addLine(String text) { if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text); }
    public void addLine(String text, int color) {
        if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text, color);
    }

    /** JS numbers are doubles (0xFF... literals arrive as double); accept and coerce. */
    public void addLine(String text, double color) {
        if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text, (int) color);
    }
    public void clearOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.clear(); }

    // ---- plugin control ----

    public boolean isEnabled(String id) { return !stateStore.isDisabled(id); }
    public void disable(String id) { manager.disable(id); }
    public void enable(String id) { manager.enable(id); }
}
