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
import macaloton.freecam.FreecamController;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Detaches the MC 26.2 {@link Camera} in read-only Freecam mode without altering LocalPlayer state.
 */
@Mixin(Camera.class)
public abstract class MixinCamera {

    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void onAlignWithEntity(float partialTicks, CallbackInfo ci) {
        FreecamController fc = FreecamController.get();
        if (!fc.isActive()) {
            return;
        }
        setRotation(fc.getInterpolatedYaw(partialTicks), fc.getInterpolatedPitch(partialTicks));
        setPosition(
                fc.getInterpolatedX(partialTicks),
                fc.getInterpolatedY(partialTicks),
                fc.getInterpolatedZ(partialTicks)
        );
        if (MacalotonAPI.getSettings().freecamShowPlayerBody.value) {
            this.detached = true;
        }
    }
}
