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

package macaloton;

import macaloton.api.IMacaloton;
import macaloton.api.IMacalotonProvider;
import macaloton.api.cache.IWorldScanner;
import macaloton.api.command.ICommandSystem;
import macaloton.api.schematic.ISchematicSystem;
import macaloton.cache.FasterWorldScanner;
import macaloton.command.CommandSystem;
import macaloton.command.ExampleMacalotonControl;
import macaloton.utils.schematic.SchematicSystem;
import net.minecraft.client.Minecraft;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * @author Brady
 * @since 9/29/2018
 */
public final class MacalotonProvider implements IMacalotonProvider {

    private final List<IMacaloton> all;
    private final List<IMacaloton> allView;

    public MacalotonProvider() {
        this.all = new CopyOnWriteArrayList<>();
        this.allView = Collections.unmodifiableList(this.all);

        // Setup chat control, just for the primary instance
        final Macaloton primary = (Macaloton) this.createMacaloton(Minecraft.getInstance());
        primary.registerBehavior(ExampleMacalotonControl::new);
    }

    @Override
    public IMacaloton getPrimaryMacaloton() {
        return this.all.get(0);
    }

    @Override
    public List<IMacaloton> getAllMacalotons() {
        return this.allView;
    }

    @Override
    public synchronized IMacaloton createMacaloton(Minecraft minecraft) {
        IMacaloton macaloton = this.getMacalotonForMinecraft(minecraft);
        if (macaloton == null) {
            this.all.add(macaloton = new Macaloton(minecraft));
        }
        return macaloton;
    }

    @Override
    public synchronized boolean destroyMacaloton(IMacaloton macaloton) {
        return macaloton != this.getPrimaryMacaloton() && this.all.remove(macaloton);
    }

    @Override
    public IWorldScanner getWorldScanner() {
        return FasterWorldScanner.INSTANCE;
    }

    @Override
    public ICommandSystem getCommandSystem() {
        return CommandSystem.INSTANCE;
    }

    @Override
    public ISchematicSystem getSchematicSystem() {
        return SchematicSystem.INSTANCE;
    }
}
