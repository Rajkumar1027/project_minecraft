/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package macaloton.launch.mixins;

import macaloton.Macaloton;
import macaloton.api.MacalotonAPI;
import macaloton.api.IMacaloton;
import macaloton.safety.HookCircuitBreaker;
import macaloton.whisper.WhisperParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures incoming whispers ({@code /w}, {@code /msg}, and plugin system whispers)
 * for Macaloton's owner-authenticated LLM whisper router.
 */
@Mixin(ChatListener.class)
public abstract class MixinChatListener {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(
            method = "handlePlayerChatMessage",
            at = @At("HEAD")
    )
    private void onPlayerChatMessage(PlayerChatMessage message, GameProfile sender, ChatType.Bound bound, CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinChatListener", () -> {
            if (!macaloton$isReadyForChat() || bound == null || message == null) {
                return;
            }
            Component decorated = message.decoratedContent();
            String body = decorated != null ? decorated.getString() : null;
            if (bound.chatType().is(ChatType.MSG_COMMAND_INCOMING)) {
                String senderName = sender != null && sender.name() != null
                        ? sender.name()
                        : (bound.name() != null ? bound.name().getString() : null);
                macaloton$forwardWhisper(senderName, body);
            } else if (body != null) {
                String localName = this.minecraft.getUser() != null ? this.minecraft.getUser().getName() : null;
                WhisperParser.IncomingWhisper parsed = WhisperParser.parseSystemWhisper(body, localName);
                if (parsed != null) {
                    macaloton$forwardWhisper(parsed.sender(), parsed.message());
                }
            }
        });
    }

    @Inject(
            method = "handleDisguisedChatMessage",
            at = @At("HEAD")
    )
    private void onDisguisedChatMessage(Component message, ChatType.Bound bound, CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinChatListener", () -> {
            if (!macaloton$isReadyForChat() || bound == null || message == null) {
                return;
            }
            String text = message.getString();
            if (bound.chatType().is(ChatType.MSG_COMMAND_INCOMING)) {
                String senderName = bound.name() != null ? bound.name().getString() : null;
                macaloton$forwardWhisper(senderName, text);
            } else {
                String localName = this.minecraft.getUser() != null ? this.minecraft.getUser().getName() : null;
                WhisperParser.IncomingWhisper parsed = WhisperParser.parseSystemWhisper(text, localName);
                if (parsed != null) {
                    macaloton$forwardWhisper(parsed.sender(), parsed.message());
                }
            }
        });
    }

    @Inject(
            method = "handleSystemMessage",
            at = @At("HEAD")
    )
    private void onSystemMessage(Component message, boolean overlay, CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinChatListener", () -> {
            if (overlay || message == null || !macaloton$isReadyForChat()) {
                return;
            }
            String localName = this.minecraft.getUser() != null ? this.minecraft.getUser().getName() : null;
            WhisperParser.IncomingWhisper parsed = WhisperParser.parseSystemWhisper(message.getString(), localName);
            if (parsed != null) {
                macaloton$forwardWhisper(parsed.sender(), parsed.message());
            }
        });
    }

    @Unique
    private boolean macaloton$isReadyForChat() {
        return this.minecraft != null && this.minecraft.player != null && this.minecraft.level != null;
    }

    @Unique
    private void macaloton$forwardWhisper(String sender, String body) {
        if (!macaloton$isReadyForChat() || sender == null || sender.isBlank() || body == null || body.isBlank()) {
            return;
        }
        String cleanSender = WhisperParser.stripFormattingCodes(sender).trim();
        String cleanBody = WhisperParser.stripFormattingCodes(body).trim();
        if (cleanSender.isEmpty() || cleanBody.isEmpty()) {
            return;
        }
        IMacaloton imacaloton = MacalotonAPI.getProvider().getMacalotonForPlayer(this.minecraft.player);
        if (imacaloton instanceof Macaloton macaloton) {
            macaloton.getMacalotonRuntime().onIncomingWhisper(cleanSender, cleanBody);
        }
    }
}
