package com.meow.overlay.mixin;

import com.meow.overlay.client.MeowOverlayClient;
import net.minecraft.client.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Intercepts key presses and dispatches to plugin hotkeys. */
@Mixin(Keyboard.class)
public abstract class KeyboardMixin {
    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void onKeyPress(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        // Ignore raw IME process keys (-1 / VK_PROCESSKEY) so candidate selection never triggers hotkeys.
        if (key == -1 || key == 229) {
            return;
        }
        if (MeowOverlayClient.HOTKEYS.fire(key, scancode, action)) {
            ci.cancel();
        }
    }
}
