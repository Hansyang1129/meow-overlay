package com.meow.overlay.mixin;

import com.meow.overlay.client.MeowOverlayClient;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Periodic plugin hot-reload scan (once per second). */
@Mixin(MinecraftClient.class)
public abstract class ClientTickMixin {
    private int meowTick = 0;

    @Inject(method = "tick", at = @At("TAIL"))
    private void onTick(CallbackInfo ci) {
        if (MeowOverlayClient.PLUGINS == null) return;
        if (++meowTick >= 20) {
            meowTick = 0;
            MeowOverlayClient.PLUGINS.scanHotReload();
        }
    }
}
