package com.meow.overlay.client;

import com.meow.overlay.core.*;
import net.fabricmc.api.ClientModInitializer;

public final class MeowOverlayClient implements ClientModInitializer {
    public static final EventBus EVENTS = new EventBus();
    public static final Hotkeys HOTKEYS = new Hotkeys();
    public static final OverlayState OVERLAY = new OverlayState();
    public static final DisplayConfig DISPLAY = new DisplayConfig();
    public static final MeowContext CONTEXT = new MeowContext(
            RuntimeEnv.CLIENT, EVENTS, HOTKEYS, OVERLAY, new PluginStateStore(), DISPLAY);
    public static PluginManager PLUGINS;

    @Override
    public void onInitializeClient() {
        System.out.println("[meow] core init");
        OVERLAY.setDisplayConfig(DISPLAY);
        PluginApi.setTaskDispatcher(task -> net.minecraft.client.MinecraftClient.getInstance().execute(task));
        PluginApi.setFeatureRegistrar(new PluginApi.FeatureRegistrar() {
            @Override public void register(String id, String label, org.graalvm.polyglot.Value renderer,
                                           org.graalvm.polyglot.Value clickHandler,
                                           org.graalvm.polyglot.Value scrollHandler,
                                           org.graalvm.polyglot.Value keyHandler) {
                FeatureRegistry.register(new ScriptFeature(id, label, renderer, clickHandler, scrollHandler, keyHandler));
            }
            @Override public void unregister(String id) { FeatureRegistry.unregister(id); }
        });

        // Screen-based overlay: open/close via visibility, captures input, no pause
        OVERLAY.setVisibilityListener(visible -> {
            System.out.println("[meow] overlay toggle -> " + visible);
            var mc = net.minecraft.client.MinecraftClient.getInstance();
            if (visible) {
                if (!(mc.currentScreen instanceof OverlayScreen)) {
                    mc.setScreen(new OverlayScreen(CONTEXT));
                }
            } else if (mc.currentScreen instanceof OverlayScreen
                    || mc.currentScreen instanceof SettingsScreen) {
                mc.setScreen(null);
            }
        });

        // kernel-level toggle hotkey (C=67, M=77) - survives any plugin being disabled
        HOTKEYS.bindCore(new int[]{67, 77}, OVERLAY::toggle, "core.toggle");

        // client: external plugins come from the root meow-plugins/ dir (hot-reload, no game restart)
        PLUGINS = new PluginManager(RuntimeEnv.CLIENT, EVENTS, HOTKEYS,
                OVERLAY, CONTEXT.stateStore(), new com.meow.overlay.core.PluginSource.Directory(
                        com.meow.overlay.MeowOverlay.PLUGIN_DIR));
        CONTEXT.setManager(PLUGINS);
        PluginInstaller.startAsync();
        PLUGINS.loadAll();
        MeowNetwork.init();
        EVENTS.emit("core:ready");

        // Server-side chat routing in single-player (idempotent guard prevents dup).
        new com.meow.overlay.server.MeowOverlayServer().onInitialize();
    }
}
