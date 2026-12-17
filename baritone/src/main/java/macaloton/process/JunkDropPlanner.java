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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure deterministic planner for safe, opt-in auto-dropping of configured junk items
 * when inventory fullness exceeds a threshold during active mining.
 */
public final class JunkDropPlanner {

    public static final int MAIN_INVENTORY_SLOTS = 36;

    public record InventorySlotInfo(
            int slotIndex,
            String itemId,
            int count,
            boolean isThrowawayBlock,
            boolean isToolOrArmor,
            boolean isSafeFood
    ) {
    }

    private JunkDropPlanner() {
    }

    public static boolean isHardProtectedItemId(String rawItemId) {
        if (rawItemId == null || rawItemId.isBlank()) {
            return true;
        }
        String id = rawItemId.trim().toLowerCase(Locale.ROOT);
        if ("minecraft:totem_of_undying".equals(id) || "minecraft:experience_bottle".equals(id)) {
            return true;
        }
        return id.contains("_ore")
                || id.contains("raw_")
                || id.contains("_ingot")
                || id.contains("diamond")
                || id.contains("emerald")
                || id.contains("ancient_debris")
                || id.contains("netherite")
                || id.contains("lapis_lazuli")
                || id.contains("redstone")
                || id.contains("quartz")
                || id.contains("amethyst_shard");
    }

    /**
     * Selects a single inventory slot index (0..35) to drop via {@code ContainerInput.THROW},
     * or {@code -1} if fullness is below threshold or no safe junk slot is eligible.
     */
    public static int selectJunkSlotToDrop(
            List<InventorySlotInfo> slots,
            Set<String> configuredJunkIds,
            Set<String> protectedIds,
            double minFullness,
            int reserveThrowawayStacks,
            Map<String, Long> recentlyDroppedUntilTick,
            long currentTick
    ) {
        if (slots == null || slots.isEmpty() || configuredJunkIds == null || configuredJunkIds.isEmpty()) {
            return -1;
        }

        int occupied = 0;
        int throwawayCount = 0;
        for (InventorySlotInfo slot : slots) {
            if (slot != null && slot.count() > 0) {
                occupied++;
                if (slot.isThrowawayBlock()) {
                    throwawayCount++;
                }
            }
        }

        double clampedMinFullness = Math.max(0.1, Math.min(1.0, minFullness));
        if ((double) occupied / (double) MAIN_INVENTORY_SLOTS < clampedMinFullness) {
            return -1;
        }

        int safeReserve = Math.max(0, reserveThrowawayStacks);

        // Prefer dropping from non-hotbar slots (9..35) first, then hotbar (0..8).
        int bestNonHotbar = -1;
        int bestHotbar = -1;
        for (InventorySlotInfo slot : slots) {
            if (slot == null || slot.count() <= 0 || slot.slotIndex() < 0 || slot.slotIndex() >= MAIN_INVENTORY_SLOTS) {
                continue;
            }
            if (slot.isToolOrArmor() || slot.isSafeFood()) {
                continue;
            }
            String id = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
            if (isHardProtectedItemId(id)) {
                continue;
            }
            if (protectedIds != null && protectedIds.contains(id)) {
                continue;
            }
            if (!configuredJunkIds.contains(id)) {
                continue;
            }
            if (recentlyDroppedUntilTick != null) {
                Long ignoreUntil = recentlyDroppedUntilTick.get(id);
                if (ignoreUntil != null && ignoreUntil > currentTick) {
                    continue;
                }
            }
            if (slot.isThrowawayBlock() && throwawayCount <= safeReserve) {
                continue;
            }
            if (slot.slotIndex() >= 9) {
                if (bestNonHotbar < 0) {
                    bestNonHotbar = slot.slotIndex();
                }
            } else {
                if (bestHotbar < 0) {
                    bestHotbar = slot.slotIndex();
                }
            }
        }
        return bestNonHotbar >= 0 ? bestNonHotbar : bestHotbar;
    }
}
