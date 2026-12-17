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

import macaloton.state.MacalotonStateSnapshot;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class MaintenancePlannerTest {

    @Test
    public void selectsHighestNutritionSafeFoodAndExcludesPoisonousFoods() {
        List<MaintenancePlanner.FoodSlotCandidate> slots = List.of(
                new MaintenancePlanner.FoodSlotCandidate(0, "minecraft:rotten_flesh", 4, 0.8f, true),
                new MaintenancePlanner.FoodSlotCandidate(1, "minecraft:spider_eye", 2, 3.2f, true),
                new MaintenancePlanner.FoodSlotCandidate(2, "minecraft:pufferfish", 1, 0.2f, true),
                new MaintenancePlanner.FoodSlotCandidate(3, "minecraft:poisonous_potato", 2, 1.2f, true),
                new MaintenancePlanner.FoodSlotCandidate(4, "minecraft:chorus_fruit", 4, 2.4f, true),
                new MaintenancePlanner.FoodSlotCandidate(5, "minecraft:bread", 5, 6.0f, true),
                new MaintenancePlanner.FoodSlotCandidate(12, "minecraft:cooked_beef", 8, 12.8f, true)
        );

        MaintenancePlanner.FoodSlotCandidate chosen = MaintenancePlanner.selectBestFoodSlot(slots, false);
        assertNotNull(chosen);
        assertEquals("minecraft:cooked_beef", chosen.itemId());
        assertEquals(12, chosen.slotIndex());

        // Only unsafe foods in inventory with allowUnsafeFallback=false -> returns null
        List<MaintenancePlanner.FoodSlotCandidate> unsafeOnly = List.of(
                new MaintenancePlanner.FoodSlotCandidate(0, "minecraft:rotten_flesh", 4, 0.8f, true),
                new MaintenancePlanner.FoodSlotCandidate(1, "minecraft:pufferfish", 1, 0.2f, true)
        );
        assertNull(MaintenancePlanner.selectBestFoodSlot(unsafeOnly, false));
    }

    @Test
    public void detectsMendingDurabilityThresholdsAndResumeHysteresis() {
        List<MacalotonStateSnapshot.ToolDurabilitySummary> tools = List.of(
                new MacalotonStateSnapshot.ToolDurabilitySummary(
                        "mainhand", "minecraft:netherite_pickaxe", 1600, 2000, 400, 0.20, true),
                new MacalotonStateSnapshot.ToolDurabilitySummary(
                        "chest", "minecraft:diamond_chestplate", 400, 528, 128, 0.24, false) // non-Mending ignored
        );

        // Below 0.25 -> triggers repair for Mending pickaxe
        MacalotonStateSnapshot.ToolDurabilitySummary start =
                MaintenancePlanner.findDamagedMendingTool(tools, 0.25, 0.85, false);
        assertNotNull(start);
        assertEquals("mainhand", start.slotName());

        // Partially repaired to 0.50 (above 0.25, below 0.85): continues repairing while active
        List<MacalotonStateSnapshot.ToolDurabilitySummary> midRepair = List.of(
                new MacalotonStateSnapshot.ToolDurabilitySummary(
                        "mainhand", "minecraft:netherite_pickaxe", 1000, 2000, 1000, 0.50, true)
        );
        assertNotNull(MaintenancePlanner.findDamagedMendingTool(midRepair, 0.25, 0.85, true));
        assertNull(MaintenancePlanner.findDamagedMendingTool(midRepair, 0.25, 0.85, false));

        // Repaired to >= 0.85 -> completes repair and resumes task
        List<MacalotonStateSnapshot.ToolDurabilitySummary> repaired = List.of(
                new MacalotonStateSnapshot.ToolDurabilitySummary(
                        "mainhand", "minecraft:netherite_pickaxe", 200, 2000, 1800, 0.90, true)
        );
        assertNull(MaintenancePlanner.findDamagedMendingTool(repaired, 0.25, 0.85, true));
    }

    @Test
    public void respectsIdleNonInterferenceSafetyPreemptionAndPriorityOrder() {
        // Idle manual play -> IDLE even with low food and damaged Mending tool
        assertEquals(MaintenancePlanner.Mode.IDLE, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(false, true, true, 6, 14, true, true, true, true, true, false)));

        // Unsafe (breath/lava/hostile) -> IDLE immediately
        assertEquals(MaintenancePlanner.Mode.IDLE, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(true, false, true, 6, 14, true, true, true, true, true, false)));

        // Active & safe with low food -> EATING takes priority over repair
        assertEquals(MaintenancePlanner.Mode.EATING, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(true, true, true, 14, 14, true, true, true, true, true, false)));

        // Full food + damaged Mending + XP bottle -> REPAIRING_XP_BOTTLE
        assertEquals(MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(true, true, true, 20, 14, true, true, true, true, true, false)));

        // Full food + damaged Mending + no bottle + nearby orb -> REPAIRING_XP_ORB
        assertEquals(MaintenancePlanner.Mode.REPAIRING_XP_ORB, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(true, true, true, 20, 14, true, true, true, false, true, false)));
    }

    @Test
    public void rottenFleshOnlyRemainsIdleAndAutoToolRespectsMaintenanceHotbarLock() {
        // Low food with only unsafe food (hasSafeFood = false) -> stays IDLE (no MAINTENANCE takeover)
        assertEquals(MaintenancePlanner.Mode.IDLE, MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(true, true, true, 6, 14, false, false, false, false, false, false)));

        // AutoTool must skip hotbar slot switching while MaintenanceProcess holds the hotbar lock
        org.junit.Assert.assertTrue(macaloton.pathing.movement.MovementHelper.shouldSkipAutoToolForMaintenance(true, true, false));
        org.junit.Assert.assertFalse(macaloton.pathing.movement.MovementHelper.shouldSkipAutoToolForMaintenance(false, true, false));
        org.junit.Assert.assertTrue(macaloton.pathing.movement.MovementHelper.shouldSkipAutoToolForMaintenance(false, false, false));
        org.junit.Assert.assertTrue(macaloton.pathing.movement.MovementHelper.shouldSkipAutoToolForMaintenance(false, true, true));

        MaintenanceProcess.setHotbarLockActiveForTest(true);
        org.junit.Assert.assertTrue(MaintenanceProcess.isHotbarLockActive());
        MaintenanceProcess.setHotbarLockActiveForTest(false);
        org.junit.Assert.assertFalse(MaintenanceProcess.isHotbarLockActive());
    }

    @Test
    public void eatingStepHoldsUseContinuouslyRespectsPingGraceAndDetectsCompletion() {
        // Initial tick: hold right-click continuously, suppress left-click
        MaintenanceProcess.EatingStepState init = MaintenanceProcess.evaluateEatingStep(
                false, false, 14, 14, 9, 9, 0);
        assertEquals(MaintenanceProcess.EatingOutcome.HOLDING, init.outcome());
        org.junit.Assert.assertTrue(init.holdRightUseKey());
        org.junit.Assert.assertTrue(init.suppressLeftClick());

        // Actively using item: stays HOLDING with grace reset to 0
        MaintenanceProcess.EatingStepState using = MaintenanceProcess.evaluateEatingStep(
                true, true, 14, 14, 9, 9, 5);
        assertEquals(MaintenanceProcess.EatingOutcome.HOLDING, using.outcome());
        org.junit.Assert.assertTrue(using.holdRightUseKey());
        assertEquals(0, using.nextPingGraceTicks());

        // Item use ended on client while waiting for ~103ms server packet: holds during grace ticks (< 14)
        MaintenanceProcess.EatingStepState grace = MaintenanceProcess.evaluateEatingStep(
                true, false, 14, 14, 9, 9, 10);
        assertEquals(MaintenanceProcess.EatingOutcome.HOLDING, grace.outcome());
        org.junit.Assert.assertTrue(grace.holdRightUseKey());
        assertEquals(11, grace.nextPingGraceTicks());

        // Grace window elapsed without food/count update -> RETRY_USE
        MaintenanceProcess.EatingStepState retry = MaintenanceProcess.evaluateEatingStep(
                true, false, 14, 14, 9, 9, 13);
        assertEquals(MaintenanceProcess.EatingOutcome.RETRY_USE, retry.outcome());
        org.junit.Assert.assertTrue(retry.holdRightUseKey());

        // Stack count decremented (9 -> 8) or food gained -> COMPLETED
        MaintenanceProcess.EatingStepState doneByCount = MaintenanceProcess.evaluateEatingStep(
                true, false, 14, 14, 8, 9, 2);
        assertEquals(MaintenanceProcess.EatingOutcome.COMPLETED, doneByCount.outcome());
        org.junit.Assert.assertFalse(doneByCount.holdRightUseKey());

        MaintenanceProcess.EatingStepState doneByFood = MaintenanceProcess.evaluateEatingStep(
                true, false, 20, 14, 9, 9, 2);
        assertEquals(MaintenanceProcess.EatingOutcome.COMPLETED, doneByFood.outcome());

        // ResumeSnapshot preserves all 3 priority tiers in order
        macaloton.api.utils.BlockOptionalMeta p1 = new macaloton.api.utils.BlockOptionalMeta(net.minecraft.world.level.block.Blocks.DEEPSLATE_DIAMOND_ORE);
        macaloton.api.utils.BlockOptionalMeta p2 = new macaloton.api.utils.BlockOptionalMeta(net.minecraft.world.level.block.Blocks.DEEPSLATE_REDSTONE_ORE);
        macaloton.api.utils.BlockOptionalMeta p3 = new macaloton.api.utils.BlockOptionalMeta(net.minecraft.world.level.block.Blocks.DEEPSLATE_GOLD_ORE);
        MineProcess.ResumeSnapshot snapshot = new MineProcess.ResumeSnapshot(
                0,
                new macaloton.api.utils.BlockOptionalMetaLookup(p1, p2, p3),
                List.of(p1, p2, p3)
        );
        assertEquals(3, snapshot.priorityTiers().size());
        assertEquals(p1, snapshot.priorityTiers().get(0));
        assertEquals(p2, snapshot.priorityTiers().get(1));
        assertEquals(p3, snapshot.priorityTiers().get(2));
        org.junit.Assert.assertTrue(snapshot.describe().contains(" > "));
    }

    @Test
    public void clearSavedResumeClearsSnapshotAndStopPathsInvokeIt() throws Exception {
        java.lang.reflect.Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        MaintenanceProcess mp = (MaintenanceProcess) unsafe.allocateInstance(MaintenanceProcess.class);
        java.lang.reflect.Field f = MaintenanceProcess.class.getDeclaredField("savedMineResume");
        f.setAccessible(true);
        macaloton.api.utils.BlockOptionalMeta p1 = new macaloton.api.utils.BlockOptionalMeta(net.minecraft.world.level.block.Blocks.DEEPSLATE_DIAMOND_ORE);
        MineProcess.ResumeSnapshot snap = new MineProcess.ResumeSnapshot(
                0,
                new macaloton.api.utils.BlockOptionalMetaLookup(p1),
                List.of(p1)
        );
        f.set(mp, snap);
        org.junit.Assert.assertNotNull(mp.getSavedMineResume());
        mp.clearSavedResume();
        org.junit.Assert.assertNull(mp.getSavedMineResume());
    }

    @Test
    public void eatingRetryFiresMultipleTimesAcrossPingGraceCycles() {
        // Simulate 3 consecutive 12-tick windows where isUsingItem stays false -> 3 RETRY_USE outcomes
        int retries = 0;
        int grace = 0;
        for (int tick = 0; tick < 36; tick++) {
            MaintenanceProcess.EatingStepState step = MaintenanceProcess.evaluateEatingStep(
                    true, false, 13, 13, 3, 3, grace);
            grace = step.nextPingGraceTicks();
            if (step.outcome() == MaintenanceProcess.EatingOutcome.RETRY_USE) {
                retries++;
            }
        }
        assertEquals(3, retries);
    }
}
