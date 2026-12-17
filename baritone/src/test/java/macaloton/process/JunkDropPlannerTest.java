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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class JunkDropPlannerTest {

    private static List<JunkDropPlanner.InventorySlotInfo> buildFullInventoryWithExtraJunk(int occupiedCount) {
        List<JunkDropPlanner.InventorySlotInfo> slots = new ArrayList<>();
        // 0: pickaxe (tool)
        slots.add(new JunkDropPlanner.InventorySlotInfo(0, "minecraft:netherite_pickaxe", 1, false, true, false));
        // 1: golden carrot (safe food)
        slots.add(new JunkDropPlanner.InventorySlotInfo(1, "minecraft:golden_carrot", 8, false, false, true));
        // 2: totem
        slots.add(new JunkDropPlanner.InventorySlotInfo(2, "minecraft:totem_of_undying", 1, false, false, false));
        // 3: experience bottle
        slots.add(new JunkDropPlanner.InventorySlotInfo(3, "minecraft:experience_bottle", 16, false, false, false));
        // 4: deepslate diamond ore (hard protected)
        slots.add(new JunkDropPlanner.InventorySlotInfo(4, "minecraft:deepslate_diamond_ore", 12, false, false, false));
        // 5: sculk (orders.items protected)
        slots.add(new JunkDropPlanner.InventorySlotInfo(5, "minecraft:sculk", 64, false, false, false));
        // 6: cobbled deepslate in hotbar (throwaway #1)
        slots.add(new JunkDropPlanner.InventorySlotInfo(6, "minecraft:cobbled_deepslate", 64, true, false, false));
        // 7..occupiedCount-1: filler non-hotbar items
        for (int i = 7; i < JunkDropPlanner.MAIN_INVENTORY_SLOTS; i++) {
            if (i < occupiedCount) {
                String id = (i == 12) ? "minecraft:diorite" : "minecraft:raw_iron";
                slots.add(new JunkDropPlanner.InventorySlotInfo(i, id, 64, false, false, false));
            } else {
                slots.add(new JunkDropPlanner.InventorySlotInfo(i, "", 0, false, false, false));
            }
        }
        return slots;
    }

    @Test
    public void dropsOnlyWhenFullnessReachedAndProtectsValuablesAndReserveThrowaway() {
        Set<String> junkIds = Set.of("minecraft:cobbled_deepslate", "minecraft:diorite");
        Set<String> protectedIds = Set.of("minecraft:sculk");

        // Below 0.75 fullness (20/36 = 0.55) -> -1
        assertEquals(-1, JunkDropPlanner.selectJunkSlotToDrop(
                buildFullInventoryWithExtraJunk(20), junkIds, protectedIds, 0.75, 1, Map.of(), 100L));

        // Above 0.75 fullness (28/36 = 0.77) -> drops non-hotbar slot 12 (diorite)
        assertEquals(12, JunkDropPlanner.selectJunkSlotToDrop(
                buildFullInventoryWithExtraJunk(28), junkIds, protectedIds, 0.75, 1, Map.of(), 100L));

        // If diorite is in recentlyDropped ignore window -> cobbled_deepslate in slot 6 is STILL protected by reserveThrowawayStacks=1!
        assertEquals(-1, JunkDropPlanner.selectJunkSlotToDrop(
                buildFullInventoryWithExtraJunk(28),
                junkIds,
                protectedIds,
                0.75,
                1,
                Map.of("minecraft:diorite", 250L),
                100L));

        // Once ignore window expires (tick 251 > 250), diorite becomes eligible again
        assertEquals(12, JunkDropPlanner.selectJunkSlotToDrop(
                buildFullInventoryWithExtraJunk(28),
                junkIds,
                protectedIds,
                0.75,
                1,
                Map.of("minecraft:diorite", 250L),
                251L));

        // Never drops tools, safe food, totems, xp bottles, ores, or orders.items even if mistakenly added to junkIds
        Set<String> everything = Set.of(
                "minecraft:netherite_pickaxe",
                "minecraft:golden_carrot",
                "minecraft:totem_of_undying",
                "minecraft:experience_bottle",
                "minecraft:deepslate_diamond_ore",
                "minecraft:sculk",
                "minecraft:raw_iron"
        );
        assertEquals(-1, JunkDropPlanner.selectJunkSlotToDrop(
                buildFullInventoryWithExtraJunk(28), everything, protectedIds, 0.75, 1, Map.of(), 100L));
    }
}
