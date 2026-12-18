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

import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Set;

/**
 * Pure deterministic planner for shallow 1-block water detection, upstream flowing-water
 * plugging, flow-resistant pathfinding penalties, and corner-escape actions.
 */
public final class FlowEscapePlanner {

    public enum EscapeKind {
        NONE,
        PLUG_UPSTREAM,
        PERPENDICULAR_STRAFE,
        JUMP_LEDGE,
        BREAK_SIDE_DRY
    }

    public record FluidNeighbor(
            BlockPos pos,
            boolean isWater,
            boolean isFlowing,
            int fluidAmount,
            boolean hasSolidSupport,
            boolean protectedBlock
    ) {
    }

    public record CornerEscapeDecision(
            EscapeKind kind,
            BlockPos plugTarget,
            int strafeDx,
            int strafeDz
    ) {
    }

    private FlowEscapePlanner() {
    }

    /**
     * Distinguishes shallow 1-block water (solid floor under feet, air/open space above head)
     * from deep water where swimming / waterline steering is needed.
     */
    public static boolean isShallowOneBlockWater(
            boolean inWater,
            boolean underWater,
            boolean onGround,
            boolean headAir,
            boolean floorSolid
    ) {
        return inWater && !underWater && onGround && headAir && floorSolid;
    }

    /**
     * Computes a moderate A* cost penalty when a horizontal step moves directly against
     * strong flowing water (negative dot product between step direction and fluid flow vector).
     */
    public static double computeFlowResistancePenalty(
            int stepDx,
            int stepDz,
            double flowX,
            double flowZ,
            double penaltyScale
    ) {
        if (penaltyScale <= 0.0 || (stepDx == 0 && stepDz == 0)) {
            return 0.0;
        }
        double flowMag = Math.hypot(flowX, flowZ);
        if (flowMag < 0.1) {
            return 0.0;
        }
        double stepMag = Math.hypot(stepDx, stepDz);
        double dot = (stepDx / stepMag) * (flowX / flowMag) + (stepDz / stepMag) * (flowZ / flowMag);
        if (dot >= -0.25) {
            return 0.0;
        }
        return (-dot) * Math.min(1.0, flowMag) * penaltyScale;
    }

    /**
     * Selects the best upstream flowing-water block to plug with a throwaway block,
     * opposing the push vector and never placing over protected/target blocks.
     */
    public static BlockPos selectUpstreamPlugTarget(
            BlockPos playerFeet,
            double flowX,
            double flowZ,
            List<FluidNeighbor> neighbors,
            Set<BlockPos> protectedTargets
    ) {
        if (playerFeet == null || neighbors == null || neighbors.isEmpty()) {
            return null;
        }
        double flowMag = Math.hypot(flowX, flowZ);
        BlockPos best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (FluidNeighbor cand : neighbors) {
            if (cand == null || cand.pos() == null || !cand.isWater() || !cand.hasSolidSupport() || cand.protectedBlock()) {
                continue;
            }
            if (protectedTargets != null && protectedTargets.contains(cand.pos())) {
                continue;
            }
            if (cand.pos().distSqr(playerFeet) > 20.25) {
                continue;
            }
            int dx = cand.pos().getX() - playerFeet.getX();
            int dy = cand.pos().getY() - playerFeet.getY();
            int dz = cand.pos().getZ() - playerFeet.getZ();

            double score = cand.fluidAmount() * 2.0 + (cand.isFlowing() ? 2.0 : 0.0);
            if (flowMag >= 0.05) {
                double upstreamDot = dx * (-flowX / flowMag) + dz * (-flowZ / flowMag);
                if (upstreamDot <= 0.0 && !(dx == 0 && dz == 0 && dy >= 0)) {
                    continue;
                }
                score += upstreamDot * 10.0;
            }
            if (dy > 0) {
                score += 1.5;
            }
            if (score > bestScore) {
                bestScore = score;
                best = cand.pos();
            }
        }
        return best;
    }

    /**
     * Chooses a deterministic corner-escape action when pinned by flowing water:
     * 1) plug upstream water if throwaway available, 2) perpendicular strafe,
     * 3) jump onto reachable ledge, 4) break safe dry side/upward block.
     */
    public static CornerEscapeDecision selectCornerEscapeAction(
            double flowX,
            double flowZ,
            BlockPos plugTarget,
            boolean canPlug,
            boolean hasPerpOpen,
            int perpDx,
            int perpDz,
            boolean canStepUp,
            boolean canBreakSideDry,
            boolean allowBreak
    ) {
        if (canPlug && plugTarget != null) {
            return new CornerEscapeDecision(EscapeKind.PLUG_UPSTREAM, plugTarget, 0, 0);
        }
        if (hasPerpOpen && (perpDx != 0 || perpDz != 0)) {
            return new CornerEscapeDecision(EscapeKind.PERPENDICULAR_STRAFE, null, perpDx, perpDz);
        }
        if (canStepUp) {
            return new CornerEscapeDecision(EscapeKind.JUMP_LEDGE, null, 0, 0);
        }
        if (canBreakSideDry && allowBreak) {
            return new CornerEscapeDecision(EscapeKind.BREAK_SIDE_DRY, null, 0, 0);
        }
        return new CornerEscapeDecision(EscapeKind.NONE, null, 0, 0);
    }
}
