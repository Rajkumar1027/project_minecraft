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

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure deterministic planner for M7 auto-hunger (safe food selection) and Mending auto-repair.
 */
public final class MaintenancePlanner {

    public enum Mode {
        IDLE,
        EATING,
        REPAIRING_XP_BOTTLE,
        REPAIRING_XP_ORB
    }

    public record FoodSlotCandidate(
            int slotIndex,
            String itemId,
            int nutrition,
            float saturation,
            boolean edible
    ) {
    }

    public record MaintenanceSnapshot(
            boolean hasActiveTask,
            boolean safeToMaintain,
            boolean autoEatEnabled,
            int foodLevel,
            int eatThreshold,
            boolean hasSafeFood,
            boolean mendingEnabled,
            boolean hasDamagedMending,
            boolean hasXpBottle,
            boolean hasNearbyXpOrb,
            boolean creativeOrSpectator
    ) {
    }

    private static final Set<String> UNSAFE_FOODS = Set.of(
            "minecraft:rotten_flesh",
            "minecraft:spider_eye",
            "minecraft:pufferfish",
            "minecraft:poisonous_potato",
            "minecraft:chorus_fruit",
            "minecraft:suspicious_stew"
    );

    private MaintenancePlanner() {
    }

    public static boolean isSafeFoodId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return false;
        }
        return !UNSAFE_FOODS.contains(itemId.trim().toLowerCase(Locale.ROOT));
    }

    public static FoodSlotCandidate selectBestFoodSlot(List<FoodSlotCandidate> slots, boolean allowUnsafeFallback) {
        if (slots == null || slots.isEmpty()) {
            return null;
        }
        FoodSlotCandidate bestSafe = null;
        FoodSlotCandidate bestUnsafe = null;

        for (FoodSlotCandidate c : slots) {
            if (c == null || !c.edible() || c.nutrition() <= 0) {
                continue;
            }
            if (isSafeFoodId(c.itemId())) {
                if (isBetterFood(c, bestSafe)) {
                    bestSafe = c;
                }
            } else if (allowUnsafeFallback) {
                if (isBetterFood(c, bestUnsafe)) {
                    bestUnsafe = c;
                }
            }
        }
        return bestSafe != null ? bestSafe : bestUnsafe;
    }

    private static boolean isBetterFood(FoodSlotCandidate candidate, FoodSlotCandidate currentBest) {
        if (currentBest == null) {
            return true;
        }
        if (candidate.nutrition() != currentBest.nutrition()) {
            return candidate.nutrition() > currentBest.nutrition();
        }
        if (Float.compare(candidate.saturation(), currentBest.saturation()) != 0) {
            return candidate.saturation() > currentBest.saturation();
        }
        boolean candHotbar = candidate.slotIndex() >= 0 && candidate.slotIndex() < 9;
        boolean bestHotbar = currentBest.slotIndex() >= 0 && currentBest.slotIndex() < 9;
        if (candHotbar != bestHotbar) {
            return candHotbar;
        }
        return candidate.slotIndex() < currentBest.slotIndex();
    }

    public static MacalotonStateSnapshot.ToolDurabilitySummary findDamagedMendingTool(
            List<MacalotonStateSnapshot.ToolDurabilitySummary> tools,
            double minDurabilityFraction,
            double resumeFraction,
            boolean currentlyRepairing
    ) {
        if (tools == null || tools.isEmpty()) {
            return null;
        }
        double minFrac = Math.max(0.01, Math.min(0.95, minDurabilityFraction));
        double resumeFrac = Math.max(minFrac, Math.min(1.0, resumeFraction));
        double threshold = currentlyRepairing ? resumeFrac : minFrac;

        MacalotonStateSnapshot.ToolDurabilitySummary worst = null;
        for (MacalotonStateSnapshot.ToolDurabilitySummary tool : tools) {
            if (tool == null || !tool.mending() || tool.maxDamage() <= 0) {
                continue;
            }
            if (tool.remainingFraction() < threshold) {
                if (worst == null || tool.remainingFraction() < worst.remainingFraction()) {
                    worst = tool;
                }
            }
        }
        return worst;
    }

    public static Mode evaluateMode(MaintenanceSnapshot snapshot) {
        if (snapshot == null
                || !snapshot.hasActiveTask()
                || !snapshot.safeToMaintain()
                || snapshot.creativeOrSpectator()) {
            return Mode.IDLE;
        }
        if (snapshot.autoEatEnabled()
                && snapshot.foodLevel() <= snapshot.eatThreshold()
                && snapshot.hasSafeFood()) {
            return Mode.EATING;
        }
        if (snapshot.mendingEnabled() && snapshot.hasDamagedMending()) {
            if (snapshot.hasXpBottle()) {
                return Mode.REPAIRING_XP_BOTTLE;
            }
            if (snapshot.hasNearbyXpOrb()) {
                return Mode.REPAIRING_XP_ORB;
            }
        }
        return Mode.IDLE;
    }
}
