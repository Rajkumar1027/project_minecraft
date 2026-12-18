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

package macaloton.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Holds configurable Minecraft {@link KeyMapping} definitions for Macaloton.
 */
public final class MacalotonKeybinds {

    public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("macaloton", "controls")
    );

    public static final KeyMapping OPEN_GUI_KEY = new KeyMapping(
            "key.macaloton.open_gui",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_M,
            CATEGORY
    );

    public static final KeyMapping FREECAM_KEY = new KeyMapping(
            "key.macaloton.freecam",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F6,
            CATEGORY
    );

    private MacalotonKeybinds() {
    }

    public static boolean consumeOpenGuiPress() {
        return OPEN_GUI_KEY.consumeClick();
    }

    public static boolean consumeFreecamPress() {
        return FREECAM_KEY.consumeClick();
    }
}
