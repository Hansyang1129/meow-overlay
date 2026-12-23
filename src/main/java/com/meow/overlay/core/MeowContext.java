package com.meow.overlay.core;

/** Shared runtime handles passed to screens and plugins. */
public final class MeowContext {
    private final RuntimeEnv runtime;
    private final EventBus events;
    private final Hotkeys hotkeys;
    private final OverlayState overlay;
    private final PluginStateStore stateStore;
    private final DisplayConfig display;
    private PluginManager manager;

    public MeowContext(RuntimeEnv runtime, EventBus events, Hotkeys hotkeys,
                       OverlayState overlay, PluginStateStore stateStore, DisplayConfig display) {
        this.runtime = runtime;
        this.events = events;
        this.hotkeys = hotkeys;
        this.overlay = overlay;
        this.stateStore = stateStore;
        this.display = display;
    }

    public RuntimeEnv runtime() { return runtime; }
    public EventBus events() { return events; }
    public Hotkeys hotkeys() { return hotkeys; }
    public OverlayState overlay() { return overlay; }
    public PluginStateStore stateStore() { return stateStore; }
    public DisplayConfig display() { return display; }
    public PluginManager manager() { return manager; }
    public void setManager(PluginManager m) { this.manager = m; }
}
