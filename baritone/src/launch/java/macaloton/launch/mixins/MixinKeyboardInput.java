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

import macaloton.freecam.FreecamController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures manual WASD/Space/Shift inputs for Freecam and zeroes out manual player movement
 * so Freecam never moves LocalPlayer while active.
 */
@Mixin(KeyboardInput.class)
public class MixinKeyboardInput extends ClientInput {

    @Shadow
    @Final
    private Options options;

    @Inject(method = "tick", at = @At("TAIL"))
    private void onKeyboardTick(CallbackInfo ci) {
        FreecamController fc = FreecamController.get();
        if (!fc.isActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean guiOpen = mc != null && mc.gui != null && mc.gui.screen() != null;
        if (guiOpen || this.options == null) {
            fc.clearInputs();
        } else {
            fc.captureInputs(
                    this.options.keyUp.isDown(),
                    this.options.keyDown.isDown(),
                    this.options.keyLeft.isDown(),
                    this.options.keyRight.isDown(),
                    this.options.keyJump.isDown(),
                    this.options.keyShift.isDown()
            );
        }
        this.keyPresses = Input.EMPTY;
        this.moveVector = Vec2.ZERO;
    }
}
