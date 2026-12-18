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

import macaloton.api.MacalotonAPI;
import macaloton.api.IMacaloton;
import macaloton.api.Settings;
import macaloton.api.event.events.RotationMoveEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

@Mixin(Entity.class)
public class MixinEntity {

    @Unique
    private static final MethodHandle CAN_START_SWIMMING = resolveCanStartSwimming();

    @Unique
    private static MethodHandle resolveCanStartSwimming() {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodType type = MethodType.methodType(boolean.class);
        try {
            return lookup.findVirtual(Entity.class, "canStartSwimming", type);
        } catch (NoSuchMethodException e) {
            return null; // no NeoForge or LexForge
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    @Shadow
    private float yRot;

    @Shadow
    private float xRot;

    @Unique
    private RotationMoveEvent motionUpdateRotationEvent;

    @Inject(
            method = "moveRelative",
            at = @At("HEAD")
    )
    private void moveRelativeHead(CallbackInfo info) {
        // noinspection ConstantConditions
        if (!LocalPlayer.class.isInstance(this) || MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this) == null) {
            return;
        }
        this.motionUpdateRotationEvent = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE, this.yRot, this.xRot);
        MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) (Object) this).getGameEventHandler().onPlayerRotationMove(motionUpdateRotationEvent);
        this.yRot = this.motionUpdateRotationEvent.getYaw();
        this.xRot = this.motionUpdateRotationEvent.getPitch();
    }

    @Inject(
            method = "moveRelative",
            at = @At("RETURN")
    )
    private void moveRelativeReturn(CallbackInfo info) {
        if (this.motionUpdateRotationEvent != null) {
            this.yRot = this.motionUpdateRotationEvent.getOriginal().getYaw();
            this.xRot = this.motionUpdateRotationEvent.getOriginal().getPitch();
            this.motionUpdateRotationEvent = null;
        }
    }

    @Redirect(
            method = "updateSwimming",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;isUnderWater()Z"
            )
    )
    // With LexForge both redirectors will fire. The results of both calls are or-ed and
    // we do the same in both redirects, so this is correct, albeit a bit silly.
    @Group(name="allowSwimStart", min=1, max=2)
    private boolean allowSwimStart(Entity self) {
        return overrideAllowSimming(self) || self.isUnderWater();
    }

    @Redirect(
            method = "updateSwimming",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;canStartSwimming()Z"
            )
    )
    @Group(name="allowSwimStart")
    private boolean allowSwimStartNeo(Entity self) throws Throwable {
        return overrideAllowSimming(self) || (boolean) CAN_START_SWIMMING.invokeExact(self);
    }

    @Unique
    private boolean overrideAllowSimming(Entity self) {
        // vanilla only latches the swim state once the eye is underwater, which at the surface means
        // bobbing around waiting for gravity (water sink speed is 0.005/tick, it takes forever).
        // while macaloton is actively swimming, pretend the eye is already under so the swim state
        // latches immediately and the pitch steering dives right away
        if (LocalPlayer.class.isInstance(self)) {
            IMacaloton macaloton = MacalotonAPI.getProvider().getMacalotonForPlayer((LocalPlayer) self);
            if (macaloton != null && MacalotonAPI.getSettings().allowSwimming.value
                    && macaloton.getPathingBehavior().isPathing()
                    && self.isInWater() && self.isSprinting()) {
                return true;
            }
        }
        return false;
    }

    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void onFreecamTurn(double yRotDelta, double xRotDelta, CallbackInfo ci) {
        if (LocalPlayer.class.isInstance(this) && macaloton.freecam.FreecamController.get().isActive()) {
            macaloton.freecam.FreecamController.get().onMouseLook(yRotDelta * 0.15, xRotDelta * 0.15);
            ci.cancel();
        }
    }
}
