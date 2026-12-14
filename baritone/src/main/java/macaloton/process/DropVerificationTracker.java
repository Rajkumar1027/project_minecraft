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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tracks bounded drop pickup targets, skip cooldowns, and hazard/timeout aborts.
 */
public final class DropVerificationTracker {

    public static final int DEFAULT_SKIP_COOLDOWN_TICKS = 100;

    public record DropCandidate(
            int entityId,
            double x,
            double y,
            double z,
            String itemId,
            int count,
            boolean inHazard,
            boolean reachable
    ) {
        public double distanceSq(double px, double py, double pz) {
            double dx = this.x - px;
            double dy = this.y - py;
            double dz = this.z - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    public enum StepStatus {
        NONE,
        COLLECTING,
        COLLECTED,
        SKIPPED_TIMEOUT,
        SKIPPED_HAZARD,
        SKIPPED_UNREACHABLE
    }

    public record StepOutcome(
            StepStatus status,
            DropCandidate target,
            String skipReason
    ) {
    }

    private final int skipCooldownTicks;
    private final Map<Integer, Long> skippedUntilTick = new HashMap<>();

    private Integer activeEntityId;
    private String activeItemId;
    private int ticksOnCurrentTarget;

    public DropVerificationTracker() {
        this(DEFAULT_SKIP_COOLDOWN_TICKS);
    }

    public DropVerificationTracker(int skipCooldownTicks) {
        this.skipCooldownTicks = Math.max(1, skipCooldownTicks);
    }

    public Integer getActiveEntityId() {
        return activeEntityId;
    }

    public int getTicksOnCurrentTarget() {
        return ticksOnCurrentTarget;
    }

    public boolean isOnCooldown(int entityId, long nowTick) {
        Long until = this.skippedUntilTick.get(entityId);
        if (until == null) {
            return false;
        }
        if (nowTick >= until) {
            this.skippedUntilTick.remove(entityId);
            return false;
        }
        return true;
    }

    public void markSkipped(int entityId, long nowTick) {
        this.skippedUntilTick.put(entityId, nowTick + this.skipCooldownTicks);
    }

    public void reset() {
        this.activeEntityId = null;
        this.activeItemId = null;
        this.ticksOnCurrentTarget = 0;
    }

    public void clearAll() {
        reset();
        this.skippedUntilTick.clear();
    }

    public DropCandidate selectNextDrop(
            List<DropCandidate> candidates,
            double playerX,
            double playerY,
            double playerZ,
            double maxRadius,
            long nowTick
    ) {
        if (candidates == null || candidates.isEmpty() || maxRadius <= 0.0) {
            return null;
        }
        double maxDistSq = maxRadius * maxRadius;
        DropCandidate best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (DropCandidate c : candidates) {
            if (c == null || c.count() <= 0) {
                continue;
            }
            if (isOnCooldown(c.entityId(), nowTick)) {
                continue;
            }
            if (c.inHazard()) {
                markSkipped(c.entityId(), nowTick);
                continue;
            }
            if (!c.reachable()) {
                markSkipped(c.entityId(), nowTick);
                continue;
            }
            double distSq = c.distanceSq(playerX, playerY, playerZ);
            if (distSq > maxDistSq) {
                continue;
            }
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = c;
            }
        }
        return best;
    }

    public StepOutcome step(
            List<DropCandidate> candidates,
            double playerX,
            double playerY,
            double playerZ,
            double maxRadius,
            int timeoutTicks,
            long nowTick
    ) {
        int safeTimeout = Math.max(1, timeoutTicks);

        if (this.activeEntityId != null) {
            DropCandidate matching = findById(candidates, this.activeEntityId);
            if (matching == null) {
                String collectedItem = this.activeItemId;
                reset();
                return new StepOutcome(StepStatus.COLLECTED,
                        collectedItem == null ? null : new DropCandidate(-1, 0, 0, 0, collectedItem, 0, false, true),
                        null);
            }
            if (matching.inHazard()) {
                markSkipped(matching.entityId(), nowTick);
                reset();
                return new StepOutcome(StepStatus.SKIPPED_HAZARD, matching, "hazard");
            }
            if (!matching.reachable()) {
                markSkipped(matching.entityId(), nowTick);
                reset();
                return new StepOutcome(StepStatus.SKIPPED_UNREACHABLE, matching, "unreachable");
            }
            this.ticksOnCurrentTarget++;
            if (this.ticksOnCurrentTarget > safeTimeout) {
                markSkipped(matching.entityId(), nowTick);
                reset();
                return new StepOutcome(StepStatus.SKIPPED_TIMEOUT, matching, "timeout");
            }
            return new StepOutcome(StepStatus.COLLECTING, matching, null);
        }

        DropCandidate next = selectNextDrop(candidates, playerX, playerY, playerZ, maxRadius, nowTick);
        if (next == null) {
            return new StepOutcome(StepStatus.NONE, null, null);
        }
        this.activeEntityId = next.entityId();
        this.activeItemId = next.itemId();
        this.ticksOnCurrentTarget = 1;
        return new StepOutcome(StepStatus.COLLECTING, next, null);
    }

    private static DropCandidate findById(List<DropCandidate> candidates, int entityId) {
        if (candidates == null) {
            return null;
        }
        for (DropCandidate c : candidates) {
            if (c != null && c.entityId() == entityId) {
                return c;
            }
        }
        return null;
    }
}
