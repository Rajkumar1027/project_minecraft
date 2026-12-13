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

import macaloton.safety.HookCircuitBreaker;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fabric client entrypoint that wires Macaloton's keybinds and HUD overlay safely.
 */
public final class MacalotonFabricClientInitializer implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");

    @Override
    public void onInitializeClient() {
        HookCircuitBreaker.global().runGuarded("MacalotonFabricClientInitializer", () -> {
            if (!isFabricApiPresent()) {
                LOGGER.warn("Fabric API keymapping/HUD classes not found; skipping HUD/keybind registration");
                return;
            }
            MacalotonFabricClientHooks.register();
        });
    }

    private static boolean isFabricApiPresent() {
        try {
            Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry", false,
                    MacalotonFabricClientInitializer.class.getClassLoader());
            Class.forName("net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper", false,
                    MacalotonFabricClientInitializer.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
