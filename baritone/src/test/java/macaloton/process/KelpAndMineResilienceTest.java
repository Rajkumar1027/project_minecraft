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

    @Test
    public void selectsThreeTierPriorityTargetsWithOpportunisticRadius() {
        BlockPos player = new BlockPos(0, -54, 0);
        BlockPos farP1 = new BlockPos(20, -54, 0);
        BlockPos closeP2 = new BlockPos(3, -54, 0);
        BlockPos closeP3 = new BlockPos(2, -54, 0);
        BlockPos outsideP2 = new BlockPos(12, -54, 0);
        BlockPos outsideP3 = new BlockPos(15, -54, 0);

        // 1. Any P1 target overrides closer P2/P3
        java.util.List<BlockPos> pickedP1 = MineProcess.selectPriorityTargets(
                java.util.List.of(farP1),
                java.util.List.of(closeP2),
                java.util.List.of(closeP3),
                player,
                8
        );
        assertEquals(java.util.List.of(farP1), pickedP1);

        // 2. When no P1 is known, P2 within radius beats closer P3
        java.util.List<BlockPos> pickedP2 = MineProcess.selectPriorityTargets(
                java.util.List.of(),
                java.util.List.of(closeP2, outsideP2),
                java.util.List.of(closeP3),
                player,
                8
        );
        assertEquals(java.util.List.of(closeP2), pickedP2);

        // 3. When P1 and nearby P2 are absent, P3 within radius is picked
        java.util.List<BlockPos> pickedP3 = MineProcess.selectPriorityTargets(
                java.util.List.of(),
                java.util.List.of(outsideP2),
                java.util.List.of(closeP3, outsideP3),
                player,
                8
        );
        assertEquals(java.util.List.of(closeP3), pickedP3);

        // 4. Outside radius, P2/P3 are ignored so MineProcess continues hunting P1
        java.util.List<BlockPos> noneInRange = MineProcess.selectPriorityTargets(
                java.util.List.of(),
                java.util.List.of(outsideP2),
                java.util.List.of(outsideP3),
                player,
                8
        );
        assertTrue(noneInRange.isEmpty());
    }

    @Test
    public void safePaletteReadRetriesTransientMissingPaletteAndResumeDescribeUsesShortIds() {
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        net.minecraft.world.level.block.state.BlockState recovered = macaloton.utils.BlockStateInterface.safePaletteRead(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new net.minecraft.world.level.chunk.MissingPaletteEntryException(12);
            }
            return Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState();
        });
        assertEquals(Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(), recovered);
        assertEquals(2, attempts.get());

        // Persistent MissingPaletteEntryException returns null instead of crashing A*
        net.minecraft.world.level.block.state.BlockState fallback = macaloton.utils.BlockStateInterface.safePaletteRead(() -> {
            throw new net.minecraft.world.level.chunk.MissingPaletteEntryException(12);
        });
        assertNull(fallback);

        // ResumeSnapshot.describe() emits short block IDs instead of BlockOptionalMeta{...}
        macaloton.api.utils.BlockOptionalMeta p1 = new macaloton.api.utils.BlockOptionalMeta(Blocks.DEEPSLATE_DIAMOND_ORE);
        macaloton.api.utils.BlockOptionalMeta p2 = new macaloton.api.utils.BlockOptionalMeta(Blocks.DEEPSLATE_REDSTONE_ORE);
        macaloton.api.utils.BlockOptionalMeta p3 = new macaloton.api.utils.BlockOptionalMeta(Blocks.DEEPSLATE_GOLD_ORE);
        MineProcess.ResumeSnapshot snap = new MineProcess.ResumeSnapshot(
                0,
                new macaloton.api.utils.BlockOptionalMetaLookup(p1, p2, p3),
                java.util.List.of(p1, p2, p3)
        );
        assertEquals("deepslate_diamond_ore > deepslate_redstone_ore > deepslate_gold_ore", snap.describe());
    }
}
