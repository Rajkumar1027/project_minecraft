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
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import macaloton.api.MacalotonAPI;
import macaloton.api.IMacaloton;
import macaloton.api.event.events.PlayerUpdateEvent;
import macaloton.api.event.events.SprintStateEvent;
import macaloton.api.event.events.type.EventState;
import macaloton.behavior.LookBehavior;
import macaloton.safety.HookCircuitBreaker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * @author Brady
 * @since 8/1/2018
 */
@Mixin(LocalPlayer.class)
public class MixinClientPlayerEntity {
    @Unique
    private static final MethodHandle MAY_FLY = macaloton$resolveMayFly();

    @Unique
    private static MethodHandle macaloton$resolveMayFly() {
        try {
            var lookup = MethodHandles.publicLookup();
            return lookup.findVirtual(LocalPlayer.class, "mayFly", MethodType.methodType(boolean.class));
        } catch (NoSuchMethodException e) {
            return null;
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    @Inject(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "net/minecraft/client/player/AbstractClientPlayer.tick()V",
                    shift = At.Shift.AFTER
            )
    )
    private void onPreUpdate(CallbackInfo ci) {
        IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this);
        if (macaloton != null) {
            macaloton.getGameEventHandler().onPlayerUpdate(new PlayerUpdateEvent(EventState.PRE));
        }
    }

    @ModifyExpressionValue(
            method = "aiStep",
            at = @At(
                    value = "FIELD",
                    target = "net/minecraft/world/entity/player/Abilities.mayfly:Z"
            )
    )
    @Group(name = "mayFly", min = 1, max = 1)
    private boolean isAllowFlying(boolean original) {
        IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this);
        if (macaloton == null) {
            return original;
        }
        return !macaloton.getPathingBehavior().isPathing() && original;
    }

    @ModifyExpressionValue(
            method = "aiStep",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;mayFly()Z"
            )
    )
    @Group(name = "mayFly", min = 1, max = 1)
    private boolean onMayFlyNeoforge(boolean original) {
        IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this);
        if (macaloton == null) {
            return original;
        }
        return !macaloton.getPathingBehavior().isPathing() && original;
    }

    @ModifyExpressionValue(
            method = "aiStep",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/player/Input;sprint()Z"
            )
    )
    private boolean redirectSprintInput(final boolean original) {
        try {
            if (!HookCircuitBreaker.global().isDisabled("MixinClientPlayerEntity")) {
                IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this);
                if (macaloton == null) {
                    return original;
                }
                SprintStateEvent event = new SprintStateEvent();
                macaloton.getGameEventHandler().onPlayerSprintState(event);
                if (event.getState() != null) {
                    return event.getState();
                }
                if (macaloton != MacalotonAPI.getProvider().getPrimaryMacaloton()) {
                    // hitting control shouldn't make all bots sprint
                    return false;
                }
            }
        } catch (Throwable t) {
            HookCircuitBreaker.global().recordFailure("MixinClientPlayerEntity", t);
        }
        return original;
    }

    @Inject(
            method = "rideTick",
            at = @At(
                    value = "HEAD"
            )
    )
    private void updateRidden(CallbackInfo cb) {
        HookCircuitBreaker.global().runGuarded("MixinClientPlayerEntity", () -> {
            IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this);
            if (macaloton != null) {
                ((LookBehavior) macaloton.getLookBehavior()).pig();
            }
        });
    }

    @WrapOperation(
            method = "aiStep",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;tryToStartFallFlying()Z"
            )
    )
    private boolean tryToStartFallFlying(final LocalPlayer instance, Operation<Boolean> original) {
        IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer(instance);
        if (macaloton != null && macaloton.getPathingBehavior().isPathing()) {
            return false;
        }
        return original.call(instance);
    }
}
