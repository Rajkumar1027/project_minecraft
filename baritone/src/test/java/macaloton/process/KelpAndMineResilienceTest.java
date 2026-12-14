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

package macaloton.process;

import macaloton.api.utils.BlockOptionalMetaLookup;
import macaloton.pathing.movement.MovementHelper;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class KelpAndMineResilienceTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void expandsKelpFilterToIncludeKelpPlant() {
        BlockOptionalMetaLookup kelpOnly = new BlockOptionalMetaLookup(Blocks.KELP);
        BlockOptionalMetaLookup expanded = MineProcess.expandFilterForKelp(kelpOnly);
        assertNotNull(expanded);
        assertTrue(expanded.has(Blocks.KELP.defaultBlockState()));
        assertTrue(expanded.has(Blocks.KELP_PLANT.defaultBlockState()));
    }

    @Test
    public void submergedPlantsAreRecognizedAsBreakableAndPassable() {
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.KELP.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.KELP_PLANT.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.SEAGRASS.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.TALL_SEAGRASS.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(Blocks.STONE.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(Blocks.WATER.defaultBlockState()));
    }
}
