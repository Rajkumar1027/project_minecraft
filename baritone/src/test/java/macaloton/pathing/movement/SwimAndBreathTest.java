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

import macaloton.api.pathing.movement.MovementStatus;
import macaloton.gui.MacalotonBotState;
import macaloton.process.BreathStateMachine;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SwimAndBreathTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void breathBotStateIsDefined() {
        assertEquals("BREATH", MacalotonBotState.BREATH.name());
    }

    @Test
    public void generatesSwimAndUpwardJumpInputsWithoutStallingWhenGroundedInPool() {
        // Submerged floating swimmer -> sprint + jump + waterline pitch steering
        Movement.SwimDecision floating = Movement.evaluateSwimInputs(
                true, true, true, true, true, false, false,
                20, 260, 300, 100, 62.0, 62.0, MovementStatus.RUNNING
        );
        assertTrue(floating.shouldSwim());
        assertTrue(floating.forceSprint());
        assertTrue(floating.forceJump());
        assertTrue(floating.applyWaterlinePitch());

        // Regression fix: grounded while already in swimming pose (e.g., 2-block pool or current)
        // must still hold JUMP so the bot lifts off the bed cleanly
        Movement.SwimDecision groundedSwim = Movement.evaluateSwimInputs(
                true, true, true, true, true, true, false,
                20, 260, 300, 100, 62.0, 62.0, MovementStatus.RUNNING
        );
        assertTrue(groundedSwim.shouldSwim());
        assertTrue(groundedSwim.forceSprint());
        assertTrue(groundedSwim.forceJump());
        assertTrue(groundedSwim.applyWaterlinePitch());

        // Low air underwater drops sprint-swim and holds JUMP to surface
        Movement.SwimDecision lowAir = Movement.evaluateSwimInputs(
                true, true, true, true, true, false, false,
                20, 80, 300, 100, 60.0, 60.0, MovementStatus.RUNNING
        );
        assertFalse(lowAir.shouldSwim());
        assertFalse(lowAir.forceSprint());
        assertTrue(lowAir.forceJump());

        // Prepping (mining underwater) drops swim pose
        Movement.SwimDecision prepping = Movement.evaluateSwimInputs(
                true, true, true, true, true, false, true,
                20, 280, 300, 100, 61.0, 61.0, MovementStatus.PREPPING
        );
        assertFalse(prepping.shouldSwim());

        // Ascending a 1-block underwater seafloor step (destY > playerY) holds JUMP cleanly even before swim pose engages
        Movement.SwimDecision ascendingStep = Movement.evaluateSwimInputs(
                true, true, true, true, false, false, false,
                20, 260, 300, 100, 55.0, 56.0, MovementStatus.RUNNING
        );
        assertTrue(ascendingStep.shouldSwim());
        assertTrue(ascendingStep.forceJump());

        // Descending underwater (playerY > destY + 0.3) drops JUMP cleanly without oscillation
        Movement.SwimDecision descending = Movement.evaluateSwimInputs(
                true, true, true, true, true, false, false,
                20, 260, 300, 100, 58.0, 56.0, MovementStatus.RUNNING
        );
        assertTrue(descending.shouldSwim());
        assertFalse(descending.forceJump());
    }

    @Test
    public void breathStateMachinePreemptsOnLowAirReplenishesAndResumesTask() {
        BreathStateMachine sm = new BreathStateMachine();

        // 1. Manual play (no active task): stays INACTIVE even at low air
        BreathStateMachine.BreathDecision manual = sm.update(
                new BreathStateMachine.BreathSnapshot(false, true, true, false, 40, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.INACTIVE, manual.phase());
        assertFalse(manual.shouldTakeControl());

        // 2. Active task underwater with ample air -> DIVING (no preemption)
        BreathStateMachine.BreathDecision diving = sm.update(
                new BreathStateMachine.BreathSnapshot(true, true, true, false, 220, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.DIVING, diving.phase());
        assertFalse(diving.shouldTakeControl());

        // 3. Drops to reserve threshold -> ASCENDING (takes control, holds JUMP, suppresses sprint)
        BreathStateMachine.BreathDecision ascending = sm.update(
                new BreathStateMachine.BreathSnapshot(true, true, true, false, 100, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.ASCENDING, ascending.phase());
        assertTrue(ascending.shouldTakeControl());
        assertTrue(ascending.holdJump());
        assertTrue(ascending.suppressSprint());

        // 4. Surfaces into air with air still < 270 -> REPLENISHING
        BreathStateMachine.BreathDecision replenishing = sm.update(
                new BreathStateMachine.BreathSnapshot(true, true, false, false, 150, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.REPLENISHING, replenishing.phase());
        assertTrue(replenishing.shouldTakeControl());
        assertTrue(replenishing.holdJump());
        assertTrue(BreathStateMachine.shouldAvoidNewDive(150, 300, 0.9));

        // 5. Reaches >= 90% (270/300) -> RESUMING and releases control back to active task
        BreathStateMachine.BreathDecision resuming = sm.update(
                new BreathStateMachine.BreathSnapshot(true, true, false, false, 270, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.RESUMING, resuming.phase());
        assertFalse(resuming.shouldTakeControl());
        assertTrue(resuming.canResumeTask());
        assertFalse(BreathStateMachine.shouldAvoidNewDive(270, 300, 0.9));

        // 6. Water Breathing effect prevents preemption
        BreathStateMachine.BreathDecision waterBreathing = sm.update(
                new BreathStateMachine.BreathSnapshot(true, true, true, true, 30, 300, false),
                100, 0.9
        );
        assertEquals(BreathStateMachine.Phase.INACTIVE, waterBreathing.phase());
        assertFalse(waterBreathing.shouldTakeControl());
    }

    @Test
    public void descendingAndSubmergedSwimAvoidsJumpOscillationAndSurfaceDetours() {
        // Descending underwater (playerY 60.0 -> destY 58.0) must NOT hold JUMP
        Movement.SwimDecision descending = Movement.evaluateSwimInputs(
                true, true, true, true, true, false, false,
                20, 250, 300, 100, 60.0, 58.0, MovementStatus.RUNNING
        );
        assertTrue(descending.shouldSwim());
        assertFalse(descending.forceJump());

        // Submerged horizontal swim at y=55 with surface at y=63 must NOT detour up to surface
        double submergedTarget = Movement.computeWaterlineTargetY(63.0, 55.0, 55, 55, true, true);
        assertTrue("Expected submerged target near destY (55.15), got " + submergedTarget, submergedTarget < 56.0);
    }
}
