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

/**
 * Pure deterministic underwater mining cost and dive-anchoring heuristics.
 */
public final class DiveMiningHelper {

    private DiveMiningHelper() {
    }

    public static double underwaterMiningMultiplier(boolean submerged, boolean hasAquaAffinity, boolean anchoredOnSolid) {
        if (!submerged) {
            return 1.0;
        }
        double waterPenalty = hasAquaAffinity ? 1.0 : 5.0;
        double floatPenalty = anchoredOnSolid ? 1.0 : 5.0;
        return waterPenalty * floatPenalty;
    }

    public static boolean shouldAllowAdjacentFluidBreak(boolean isLava, boolean isWater, boolean diveMining, boolean strictLiquidCheck) {
        if (isLava) {
            return false;
        }
        return diveMining && isWater && !strictLiquidCheck;
    }
}
