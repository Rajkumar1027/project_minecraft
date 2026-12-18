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

package macaloton.launch;

import macaloton.gui.MacalotonHudOverlay;
import macaloton.gui.MacalotonKeybinds;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.resources.Identifier;

/**
 * Registers Fabric API keybinds and HUD elements when Fabric API is present at runtime.
 */
public final class MacalotonFabricClientHooks {

    private static final Identifier HUD_ID = Identifier.fromNamespaceAndPath("macaloton", "status_hud");

    private MacalotonFabricClientHooks() {
    }

    public static void register() {
        KeyMappingHelper.registerKeyMapping(MacalotonKeybinds.OPEN_GUI_KEY);
        KeyMappingHelper.registerKeyMapping(MacalotonKeybinds.FREECAM_KEY);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, HUD_ID, MacalotonHudOverlay::render);
    }
}
