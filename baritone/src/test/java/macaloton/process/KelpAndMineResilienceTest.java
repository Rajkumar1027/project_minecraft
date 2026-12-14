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
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class KelpAndMineResilienceTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void expandsKelpFilterToIncludeKelpPlantAndLeavesNonKelpUnchanged() {
        BlockOptionalMetaLookup kelpOnly = new BlockOptionalMetaLookup(Blocks.KELP);
        BlockOptionalMetaLookup expanded = MineProcess.expandFilterForKelp(kelpOnly);
        assertNotNull(expanded);
        assertTrue(expanded.has(Blocks.KELP.defaultBlockState()));
        assertTrue(expanded.has(Blocks.KELP_PLANT.defaultBlockState()));

        BlockOptionalMetaLookup diamond = new BlockOptionalMetaLookup(Blocks.DEEPSLATE_DIAMOND_ORE);
        assertSame(diamond, MineProcess.expandFilterForKelp(diamond));
        assertTrue(MineProcess.expandFilterForKelp(diamond).has(Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState()));
        assertFalse(MineProcess.expandFilterForKelp(diamond).has(Blocks.KELP_PLANT.defaultBlockState()));

        BlockOptionalMetaLookup stone = new BlockOptionalMetaLookup(Blocks.STONE);
        assertSame(stone, MineProcess.expandFilterForKelp(stone));
        assertNull(MineProcess.expandFilterForKelp(null));
    }

    @Test
    public void resolveKelpBaseHandlesNullBsiAndNullPosSafely() {
        BlockPos pos = new BlockPos(12, -48, 34);
        assertEquals(pos, MineProcess.resolveKelpBase(null, pos));
        assertNull(MineProcess.resolveKelpBase(null, null));
    }

    @Test
    public void submergedPlantsAreRecognizedAsBreakableAndPassable() {
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.KELP.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.KELP_PLANT.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.SEAGRASS.defaultBlockState()));
        assertTrue(MovementHelper.isSubmergedPlant(Blocks.TALL_SEAGRASS.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(Blocks.STONE.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(Blocks.WATER.defaultBlockState()));
        assertFalse(MovementHelper.isSubmergedPlant(null));
    }
}
