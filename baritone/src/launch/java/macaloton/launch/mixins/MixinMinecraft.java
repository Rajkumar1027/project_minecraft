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

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import macaloton.api.MacalotonAPI;
import macaloton.api.IMacaloton;
import macaloton.api.event.events.PlayerUpdateEvent;
import macaloton.api.event.events.TickEvent;
import macaloton.api.event.events.WorldEvent;
import macaloton.api.event.events.type.EventState;
import macaloton.safety.HookCircuitBreaker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BiFunction;

/**
 * @author Brady
 * @since 7/31/2018
 */
@Mixin(Minecraft.class)
public class MixinMinecraft {

    @Shadow
    public LocalPlayer player;
    @Shadow
    public ClientLevel level;

    @Unique
    private BiFunction<EventState, TickEvent.Type, TickEvent> tickProvider;
    @Unique
    private boolean passEventsSeen = false;
    @Unique
    private int ticksWithoutPassEvents = 0;
    @Unique
    private boolean passEventsSkipLogged = false;

    @Inject(
            method = "<init>",
            at = @At("RETURN")
    )
    private void postInit(CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () -> MacalotonAPI.getProvider().getPrimaryMacaloton());
    }

    @Inject(
            method = "tick",
            at = @At(
                    value = "FIELD",
                    opcode = Opcodes.GETFIELD,
                    target = "net/minecraft/client/Minecraft.gui:Lnet/minecraft/client/gui/Gui;",
                    ordinal = 0,
                    shift = At.Shift.BEFORE
            ),
            slice = @Slice(
                    from = @At(
                            value = "FIELD",
                            opcode = Opcodes.PUTFIELD,
                            target = "net/minecraft/client/Minecraft.missTime:I"
                    )
            )
    )
    private void runTick(CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () -> {
            this.tickProvider = TickEvent.createNextProvider();
            if (!this.passEventsSeen && !this.passEventsSkipLogged && this.player != null) {
                this.ticksWithoutPassEvents++;
                if (this.ticksWithoutPassEvents >= 10) {
                    this.passEventsSkipLogged = true;
                    org.slf4j.LoggerFactory.getLogger("Macaloton").warn(
                            "[Macaloton] MixinMinecraft#passEvents was skipped (Gui#screen() likely redirected by another mod); GUI-open keybind passthrough inactive."
                    );
                }
            }

            for (IMacaloton macaloton : MacalotonAPI.getProvider().getAllMacalotons()) {
                TickEvent.Type type = macaloton.getPlayerContext().player() != null && macaloton.getPlayerContext().world() != null
                        ? TickEvent.Type.IN
                        : TickEvent.Type.OUT;
                macaloton.getGameEventHandler().onTick(this.tickProvider.apply(EventState.PRE, type));
            }
        });
    }

    @Inject(
            method = "tick",
            at = @At("RETURN")
    )
    private void postRunTick(CallbackInfo ci) {
        if (this.tickProvider == null) {
            return;
        }
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () -> {
            for (IMacaloton macaloton : MacalotonAPI.getProvider().getAllMacalotons()) {
                TickEvent.Type type = macaloton.getPlayerContext().player() != null && macaloton.getPlayerContext().world() != null
                        ? TickEvent.Type.IN
                        : TickEvent.Type.OUT;
                macaloton.getGameEventHandler().onPostTick(this.tickProvider.apply(EventState.POST, type));
            }
        });
        this.tickProvider = null;
    }

    @Inject(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "net/minecraft/client/multiplayer/ClientLevel.tickEntities()V",
                    shift = At.Shift.AFTER
            )
    )
    private void postUpdateEntities(CallbackInfo ci) {
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () -> {
            IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer(this.player);
            if (macaloton != null) {
                // Intentionally call this after all entities have been updated. That way, any modification to rotations
                // can be recognized by other entity code. (Fireworks and Pigs, for example)
                macaloton.getGameEventHandler().onPlayerUpdate(new PlayerUpdateEvent(EventState.POST));
            }
        });
    }

    @Inject(
            method = "setLevel",
            at = @At("HEAD")
    )
    private void preLoadWorld(final ClientLevel world, final CallbackInfo ci) {
        // If we're unloading the world but one doesn't exist, ignore it
        if (this.level == null && world == null) {
            return;
        }

        // mc.world changing is only the primary macaloton
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () ->
                MacalotonAPI.getProvider().getPrimaryMacaloton().getGameEventHandler().onWorldEvent(
                        new WorldEvent(world, EventState.PRE)
                ));
    }

    @Inject(
            method = "setLevel",
            at = @At("RETURN")
    )
    private void postLoadWorld(final ClientLevel world, final CallbackInfo ci) {
        // still fire event for both null, as that means we've just finished exiting a world

        // mc.world changing is only the primary macaloton
        HookCircuitBreaker.global().runGuarded("MixinMinecraft", () ->
                MacalotonAPI.getProvider().getPrimaryMacaloton().getGameEventHandler().onWorldEvent(
                        new WorldEvent(world, EventState.POST)
                ));
    }

    @ModifyExpressionValue(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/Gui;screen()Lnet/minecraft/client/gui/screens/Screen;"
            ),
            slice = @Slice(
                    from = @At(
                            value = "FIELD",
                            opcode = Opcodes.PUTFIELD,
                            target = "net/minecraft/client/Minecraft.missTime:I"
                    ),
                    to = @At(
                            value = "CONSTANT",
                            args = "stringValue=Keybindings"
                    )
            ),
            require = 0
    )
    private Screen passEvents(Screen original) {
        this.passEventsSeen = true;
        // allow user input is only the primary macaloton
        try {
            if (player != null && !HookCircuitBreaker.global().isDisabled("MixinMinecraft")
                    && MacalotonAPI.getProvider().getPrimaryMacaloton().getPathingBehavior().isPathing()) {
                return null;
            }
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MixinMinecraft", t);
        }
        return original;
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void onFreecamStartAttack(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (macaloton.freecam.FreecamController.get().isActive()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void onFreecamStartUseItem(CallbackInfo ci) {
        if (macaloton.freecam.FreecamController.get().isActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void onFreecamContinueAttack(boolean leftClick, CallbackInfo ci) {
        if (macaloton.freecam.FreecamController.get().isActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void onFreecamPickBlockOrEntity(CallbackInfo ci) {
        if (macaloton.freecam.FreecamController.get().isActive()) {
            ci.cancel();
        }
    }

    // TODO
    // FIXME
    // bradyfix
    // i cant mixin
    // lol
    // https://discordapp.com/channels/208753003996512258/503692253881958400/674760939681349652
    // https://discordapp.com/channels/208753003996512258/503692253881958400/674756457966862376
    /*@Inject(
            method = "rightClickMouse",
            at = @At(
                    value = "INVOKE",
                    target = "net/minecraft/client/entity/player/ClientPlayerEntity.swingArm(Lnet/minecraft/util/Hand;)V",
                    ordinal = 1
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void onBlockUse(CallbackInfo ci, Hand var1[], int var2, int var3, Hand enumhand, ItemStack itemstack, EntityRayTraceResult rt, Entity ent, ActionResultType art, BlockRayTraceResult raytrace, int i, ActionResultType enumactionresult) {
        // rightClickMouse is only for the main player
        MacalotonAPI.getProvider().getPrimaryMacaloton().getGameEventHandler().onBlockInteract(new BlockInteractEvent(raytrace.getPos(), BlockInteractEvent.Type.USE));
    }*/
}
