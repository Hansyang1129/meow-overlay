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

        // Screen-based overlay: open/close via visibility, captures input, no pause
        OVERLAY.setVisibilityListener(visible -> {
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

        // client: external plugins come from enabled resource packs (vanilla UI manages them)
        PLUGINS = new PluginManager(RuntimeEnv.CLIENT, EVENTS, HOTKEYS,
                OVERLAY, CONTEXT.stateStore(), new ResourcePackSource());
        CONTEXT.setManager(PLUGINS);
        PLUGINS.loadAll();
        MeowNetwork.init();
        EVENTS.emit("core:ready");

        // Server-side chat routing in single-player (idempotent guard prevents dup).
        new com.meow.overlay.server.MeowOverlayServer().onInitialize();
    }
}
