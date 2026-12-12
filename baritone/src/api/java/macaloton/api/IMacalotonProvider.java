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

package macaloton.api;

import macaloton.api.cache.IWorldScanner;
import macaloton.api.command.ICommand;
import macaloton.api.command.ICommandSystem;
import macaloton.api.schematic.ISchematicSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;

import java.util.List;
import java.util.Objects;

/**
 * Provides the present {@link IMacaloton} instances, as well as non-macaloton instance related APIs.
 *
 * @author leijurv
 */
public interface IMacalotonProvider {

    /**
     * Returns the primary {@link IMacaloton} instance. This instance is persistent, and
     * is represented by the local player that is created by the game itself, not a "bot"
     * player through Macaloton.
     *
     * @return The primary {@link IMacaloton} instance.
     */
    IMacaloton getPrimaryMacaloton();

    /**
     * Returns all of the active {@link IMacaloton} instances. This includes the local one
     * returned by {@link #getPrimaryMacaloton()}.
     *
     * @return All active {@link IMacaloton} instances.
     * @see #getMacalotonForPlayer(LocalPlayer)
     */
    List<IMacaloton> getAllMacalotons();

    /**
     * Provides the {@link IMacaloton} instance for a given {@link LocalPlayer}.
     *
     * @param player The player
     * @return The {@link IMacaloton} instance.
     */
    default IMacaloton getMacalotonForPlayer(LocalPlayer player) {
        for (IMacaloton macaloton : this.getAllMacalotons()) {
            if (Objects.equals(player, macaloton.getPlayerContext().player())) {
                return macaloton;
            }
        }
        return null;
    }

    /**
     * Provides the {@link IMacaloton} instance for a given {@link Minecraft}.
     *
     * @param minecraft The minecraft
     * @return The {@link IMacaloton} instance.
     */
    default IMacaloton getMacalotonForMinecraft(Minecraft minecraft) {
        for (IMacaloton macaloton : this.getAllMacalotons()) {
            if (Objects.equals(minecraft, macaloton.getPlayerContext().minecraft())) {
                return macaloton;
            }
        }
        return null;
    }

    /**
     * Provides the {@link IMacaloton} instance for the player with the specified connection.
     *
     * @param connection The connection
     * @return The {@link IMacaloton} instance.
     */
    default IMacaloton getMacalotonForConnection(ClientPacketListener connection) {
        for (IMacaloton macaloton : this.getAllMacalotons()) {
            final LocalPlayer player = macaloton.getPlayerContext().player();
            if (player != null && player.connection == connection) {
                return macaloton;
            }
        }
        return null;
    }

    /**
     * Creates and registers a new {@link IMacaloton} instance using the specified {@link Minecraft}. The existing
     * instance is returned if already registered.
     *
     * @param minecraft The minecraft
     * @return The {@link IMacaloton} instance
     */
    IMacaloton createMacaloton(Minecraft minecraft);

    /**
     * Destroys and removes the specified {@link IMacaloton} instance. If the specified instance is the
     * {@link #getPrimaryMacaloton() primary macaloton}, this operation has no effect and will return {@code false}.
     *
     * @param macaloton The macaloton instance to remove
     * @return Whether the macaloton instance was removed
     */
    boolean destroyMacaloton(IMacaloton macaloton);

    /**
     * Returns the {@link IWorldScanner} instance. This is not a type returned by
     * {@link IMacaloton} implementation, because it is not linked with {@link IMacaloton}.
     *
     * @return The {@link IWorldScanner} instance.
     */
    IWorldScanner getWorldScanner();

    /**
     * Returns the {@link ICommandSystem} instance. This is not bound to a specific {@link IMacaloton}
     * instance because {@link ICommandSystem} itself controls global behavior for {@link ICommand}s.
     *
     * @return The {@link ICommandSystem} instance.
     */
    ICommandSystem getCommandSystem();

    /**
     * @return The {@link ISchematicSystem} instance.
     */
    ISchematicSystem getSchematicSystem();
}
