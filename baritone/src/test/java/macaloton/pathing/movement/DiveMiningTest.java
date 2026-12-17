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

package macaloton.pathing.movement;

import macaloton.process.BreathStateMachine;
import macaloton.process.DropVerificationTracker;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiveMiningTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void computesAccurateUnderwaterMiningMultipliersForAquaAffinityAndSeafloorAnchoring() {
        assertEquals(1.0, DiveMiningHelper.underwaterMiningMultiplier(false, false, false), 1e-6);
        assertEquals(1.0, DiveMiningHelper.underwaterMiningMultiplier(true, true, true), 1e-6);
        assertEquals(5.0, DiveMiningHelper.underwaterMiningMultiplier(true, false, true), 1e-6);
        assertEquals(5.0, DiveMiningHelper.underwaterMiningMultiplier(true, true, false), 1e-6);
        assertEquals(25.0, DiveMiningHelper.underwaterMiningMultiplier(true, false, false), 1e-6);

        assertTrue(DiveMiningHelper.shouldAllowAdjacentFluidBreak(false, true, true, false));
        assertFalse(DiveMiningHelper.shouldAllowAdjacentFluidBreak(true, false, true, false));
        assertFalse(DiveMiningHelper.shouldAllowAdjacentFluidBreak(false, true, false, false));
        assertFalse(DiveMiningHelper.shouldAllowAdjacentFluidBreak(false, true, true, true));
    }

    @Test
    public void steersDownwardOnUnderwaterDescentAndDropsJumpForSeafloorAnchor() {
        // Descending underwater from y=62 to destY=60 -> aims below feet (60.1) instead of surface (63.65)
        double diveTargetY = Movement.computeWaterlineTargetY(63.8, 62.0, 62, 60, true, true);
        assertEquals(60.1, diveTargetY, 1e-6);
        assertTrue(diveTargetY < 62.0);

        // With diveMining disabled, surface waterline still wins
        double surfaceTargetY = Movement.computeWaterlineTargetY(63.8, 62.0, 62, 60, true, false);
        assertTrue(surfaceTargetY > 63.0);

        // While PREPPING underwater and floating off-ground, drop JUMP so player anchors on seafloor
        assertTrue(Movement.shouldDropJumpForSeafloorAnchor(true, false, true, true));
        assertFalse(Movement.shouldDropJumpForSeafloorAnchor(true, true, true, true));
        assertFalse(Movement.shouldDropJumpForSeafloorAnchor(true, false, false, true));
        assertFalse(Movement.shouldDropJumpForSeafloorAnchor(true, false, true, false));
    }

    @Test
    public void coordinatesDropPickupAndBreathRecoveryDuringDiveMining() {
        DropVerificationTracker drops = new DropVerificationTracker(100);
        BreathStateMachine breath = new BreathStateMachine();

        // 1. Break submerged ore -> collect sunken drop before ascending/advancing
        DropVerificationTracker.DropCandidate sunkenOre =
                new DropVerificationTracker.DropCandidate(42, 1.5, 55.0, 1.5, "minecraft:iron_ore", 1, false, true);
        assertEquals(DropVerificationTracker.StepStatus.COLLECTING,
                drops.step(List.of(sunkenOre), 0.0, 56.0, 0.0, 8.0, 60, 1L).status());
        assertEquals(DropVerificationTracker.StepStatus.COLLECTED,
                drops.step(List.of(), 1.5, 55.0, 1.5, 8.0, 60, 2L).status());

        // 2. Low air interrupts dive mining -> ASCENDING -> REPLENISHING -> RESUMING
        BreathStateMachine.BreathDecision ascend = breath.update(
                new BreathStateMachine.BreathSnapshot(true, true, true, false, 95, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.ASCENDING, ascend.phase());
        assertTrue(ascend.shouldTakeControl());

        BreathStateMachine.BreathDecision replenish = breath.update(
                new BreathStateMachine.BreathSnapshot(true, true, false, false, 180, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.REPLENISHING, replenish.phase());
        assertTrue(replenish.shouldTakeControl());

        BreathStateMachine.BreathDecision resume = breath.update(
                new BreathStateMachine.BreathSnapshot(true, true, false, false, 275, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.RESUMING, resume.phase());
        assertFalse(resume.shouldTakeControl());
        assertTrue(resume.canResumeTask());
    }

    @Test
    public void submergedKelpAndSeagrassArePassableAndNotAvoided() {
        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.canWalkThroughBlockState(net.minecraft.world.level.block.Blocks.KELP.defaultBlockState(), List.of()));
        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.canWalkThroughBlockState(net.minecraft.world.level.block.Blocks.KELP_PLANT.defaultBlockState(), List.of()));
        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.canWalkThroughBlockState(net.minecraft.world.level.block.Blocks.SEAGRASS.defaultBlockState(), List.of()));
        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.canWalkThroughBlockState(net.minecraft.world.level.block.Blocks.TALL_SEAGRASS.defaultBlockState(), List.of()));

        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.fullyPassableBlockState(net.minecraft.world.level.block.Blocks.KELP.defaultBlockState()));
        assertEquals(macaloton.pathing.precompute.Ternary.YES,
                MovementHelper.fullyPassableBlockState(net.minecraft.world.level.block.Blocks.KELP_PLANT.defaultBlockState()));

        assertFalse(MovementHelper.avoidWalkingInto(net.minecraft.world.level.block.Blocks.KELP.defaultBlockState()));
        assertFalse(MovementHelper.avoidWalkingInto(net.minecraft.world.level.block.Blocks.KELP_PLANT.defaultBlockState()));
        assertFalse(MovementHelper.avoidWalkingInto(net.minecraft.world.level.block.Blocks.SEAGRASS.defaultBlockState()));
        assertFalse(MovementHelper.avoidWalkingInto(net.minecraft.world.level.block.Blocks.TALL_SEAGRASS.defaultBlockState()));
    }
}
