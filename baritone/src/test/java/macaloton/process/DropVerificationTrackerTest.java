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

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DropVerificationTrackerTest {

    @Test
    public void selectsNearestReachableDropAndCompletesOnPickup() {
        DropVerificationTracker tracker = new DropVerificationTracker(100);
        List<DropVerificationTracker.DropCandidate> candidates = List.of(
                new DropVerificationTracker.DropCandidate(1, 5.0, 64.0, 0.0, "minecraft:oak_log", 1, false, true),
                new DropVerificationTracker.DropCandidate(2, 2.0, 64.0, 0.0, "minecraft:oak_log", 2, false, true),
                new DropVerificationTracker.DropCandidate(3, 25.0, 64.0, 0.0, "minecraft:oak_log", 1, false, true)
        );

        DropVerificationTracker.StepOutcome tick1 = tracker.step(candidates, 0.0, 64.0, 0.0, 8.0, 60, 1L);
        assertEquals(DropVerificationTracker.StepStatus.COLLECTING, tick1.status());
        assertNotNull(tick1.target());
        assertEquals(2, tick1.target().entityId());

        // Entity 2 disappears after pickup -> COLLECTED
        DropVerificationTracker.StepOutcome tick2 = tracker.step(
                List.of(candidates.get(0)),
                0.0, 64.0, 0.0, 8.0, 60, 2L
        );
        assertEquals(DropVerificationTracker.StepStatus.COLLECTED, tick2.status());
        assertNull(tracker.getActiveEntityId());
    }

    @Test
    public void skipsTimedOutDropWithCooldownAndRespectsHazardAndUnreachableAborts() {
        DropVerificationTracker tracker = new DropVerificationTracker(50);

        DropVerificationTracker.DropCandidate stuckDrop =
                new DropVerificationTracker.DropCandidate(10, 3.0, 64.0, 0.0, "minecraft:iron_ore", 1, false, true);

        // Timeout = 2 ticks -> tick 1 & 2 collect, tick 3 aborts cleanly
        assertEquals(DropVerificationTracker.StepStatus.COLLECTING,
                tracker.step(List.of(stuckDrop), 0, 64, 0, 8.0, 2, 1L).status());
        assertEquals(DropVerificationTracker.StepStatus.COLLECTING,
                tracker.step(List.of(stuckDrop), 0, 64, 0, 8.0, 2, 2L).status());
        DropVerificationTracker.StepOutcome timedOut =
                tracker.step(List.of(stuckDrop), 0, 64, 0, 8.0, 2, 3L);
        assertEquals(DropVerificationTracker.StepStatus.SKIPPED_TIMEOUT, timedOut.status());
        assertEquals("timeout", timedOut.skipReason());
        assertTrue(tracker.isOnCooldown(10, 10L));

        // During cooldown, entity 10 is skipped
        assertEquals(DropVerificationTracker.StepStatus.NONE,
                tracker.step(List.of(stuckDrop), 0, 64, 0, 8.0, 2, 10L).status());

        // Hazard and unreachable drops are skipped immediately
        DropVerificationTracker.DropCandidate lavaDrop =
                new DropVerificationTracker.DropCandidate(11, 2.0, 64.0, 0.0, "minecraft:diamond", 1, true, true);
        DropVerificationTracker.DropCandidate unreachableDrop =
                new DropVerificationTracker.DropCandidate(12, 2.0, 75.0, 0.0, "minecraft:diamond", 1, false, false);
        assertEquals(DropVerificationTracker.StepStatus.NONE,
                tracker.step(List.of(lavaDrop, unreachableDrop), 0, 64, 0, 8.0, 2, 60L).status());
        assertTrue(tracker.isOnCooldown(11, 61L));
        assertTrue(tracker.isOnCooldown(12, 61L));
    }
}
