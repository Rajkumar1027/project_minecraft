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

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import macaloton.api.MacalotonAPI;
import macaloton.freecam.FreecamController;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Suppresses underwater/lava/powdered-snow fog obstruction while the detached Freecam is inside fluids
 * by falling back to {@link FogType#ATMOSPHERIC} (never {@link FogType#NONE}, which has no FogEnvironment).
 */
@Mixin(FogRenderer.class)
public class MixinFogRenderer {

    @ModifyReturnValue(method = "getFogType", at = @At("RETURN"))
    private FogType onGetFogType(FogType original) {
        return FreecamController.resolveCameraFogType(
                original,
                FreecamController.get().isActive(),
                MacalotonAPI.getSettings().freecamHideSubmersionFog.value
        );
    }
}
