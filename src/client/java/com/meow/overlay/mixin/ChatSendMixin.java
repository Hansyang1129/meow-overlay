package com.meow.overlay.mixin;

import com.meow.overlay.client.MeowNetwork;
import net.minecraft.client.gui.screen.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Intercepts /dm /g /join /leave /groups typed in chat and routes them
 * through the mod's C2S channel instead of vanilla commands.
 */
@Mixin(ChatScreen.class)
public abstract class ChatSendMixin {
    @Inject(method = "sendMessage", at = @At("HEAD"), cancellable = true)
    private void onSendMessage(String text, boolean addToHistory,
                               CallbackInfoReturnable<Boolean> cir) {
        if (text == null) return;
        String s = text.trim();
        if (!s.startsWith("/")) return;

        String[] parts = s.substring(1).split("\\s+", 2);
        String cmd = parts[0].toLowerCase();
        String rest = parts.length > 1 ? parts[1].trim() : "";

        String kind = null;
        String target = "";
        String body = "";
        switch (cmd) {
            case "dm", "msg" -> {
                int sp = rest.indexOf(' ');
                if (sp < 0) return; // let vanilla handle malformed
                target = rest.substring(0, sp);
                body = rest.substring(sp + 1).trim();
                kind = "dm";
            }
            case "g" -> {
                int sp = rest.indexOf(' ');
                if (sp < 0) return;
                target = rest.substring(0, sp);
                body = rest.substring(sp + 1).trim();
                kind = "g";
            }
            case "join", "leave" -> {
                if (rest.isEmpty()) return;
                target = rest;
                kind = cmd;
            }
            case "groups" -> {
                kind = "groups";
            }
            default -> { return; } // vanilla command: pass through
        }

        if (MeowNetwork.request(kind, target, body)) {
            cir.setReturnValue(true); // consumed
        }
    }
}
