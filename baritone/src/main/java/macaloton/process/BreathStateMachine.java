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

/**
 * Pure state machine governing proactive underwater breath recovery without interfering with manual play.
 */
public final class BreathStateMachine {

    public enum Phase {
        INACTIVE,
        DIVING,
        ASCENDING,
        REPLENISHING,
        RESUMING
    }

    public record BreathSnapshot(
            boolean hasActiveTask,
            boolean inWater,
            boolean underWater,
            boolean hasWaterBreathing,
            int airSupply,
            int maxAirSupply,
            boolean creativeOrSpectator
    ) {
    }

    public record BreathDecision(
            Phase phase,
            boolean shouldTakeControl,
            boolean holdJump,
            boolean suppressSprint,
            boolean canResumeTask
    ) {
    }

    private Phase phase = Phase.INACTIVE;

    public Phase getPhase() {
        return phase;
    }

    public void reset() {
        this.phase = Phase.INACTIVE;
    }

    public static int computeEffectiveReserve(int maxAirSupply, int reserveTicks) {
        int safeMax = Math.max(40, maxAirSupply);
        return Math.min(safeMax - 20, Math.max(20, reserveTicks));
    }

    public static int computeResumeTarget(int maxAirSupply, double resumeFraction) {
        int safeMax = Math.max(40, maxAirSupply);
        double clamped = Math.max(0.5, Math.min(1.0, Double.isNaN(resumeFraction) ? 0.9 : resumeFraction));
        return (int) Math.ceil(safeMax * clamped);
    }

    public static boolean shouldAvoidNewDive(int airSupply, int maxAirSupply, double resumeFraction) {
        return airSupply < computeResumeTarget(maxAirSupply, resumeFraction);
    }

    public BreathDecision update(BreathSnapshot snapshot, int reserveTicks, double resumeFraction) {
        if (snapshot == null
                || !snapshot.hasActiveTask()
                || snapshot.creativeOrSpectator()
                || snapshot.hasWaterBreathing()) {
            this.phase = Phase.INACTIVE;
            return new BreathDecision(this.phase, false, false, false, false);
        }

        int effectiveReserve = computeEffectiveReserve(snapshot.maxAirSupply(), reserveTicks);
        int resumeTarget = computeResumeTarget(snapshot.maxAirSupply(), resumeFraction);

        if (this.phase == Phase.ASCENDING || this.phase == Phase.REPLENISHING) {
            if (snapshot.underWater()) {
                this.phase = Phase.ASCENDING;
                return new BreathDecision(this.phase, true, true, true, false);
            }
            if (snapshot.airSupply() < resumeTarget) {
                this.phase = Phase.REPLENISHING;
                return new BreathDecision(this.phase, true, snapshot.inWater(), true, false);
            }
            this.phase = Phase.RESUMING;
            return new BreathDecision(this.phase, false, false, false, true);
        }

        if (this.phase == Phase.RESUMING) {
            this.phase = snapshot.underWater() ? Phase.DIVING : Phase.INACTIVE;
        }

        if (snapshot.underWater() && snapshot.airSupply() <= effectiveReserve) {
            this.phase = Phase.ASCENDING;
            return new BreathDecision(this.phase, true, true, true, false);
        }

        if (snapshot.underWater()) {
            this.phase = Phase.DIVING;
        } else {
            this.phase = Phase.INACTIVE;
        }
        return new BreathDecision(this.phase, false, false, false, false);
    }
}
