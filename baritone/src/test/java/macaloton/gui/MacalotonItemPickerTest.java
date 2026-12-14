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

package macaloton.gui;

import macaloton.config.MacalotonConfigValidator;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonItemPickerTest {

    @Test
    public void filtersByIdAndDisplayNameAndExcludesAir() {
        List<MacalotonItemPickerScreen.PickerItemEntry> catalog = List.of(
                new MacalotonItemPickerScreen.PickerItemEntry("minecraft:air", "Air"),
                new MacalotonItemPickerScreen.PickerItemEntry("minecraft:iron_ingot", "Iron Ingot"),
                new MacalotonItemPickerScreen.PickerItemEntry("minecraft:iron_block", "Block of Iron"),
                new MacalotonItemPickerScreen.PickerItemEntry("minecraft:golden_apple", "Golden Apple"),
                new MacalotonItemPickerScreen.PickerItemEntry("minecraft:oak_log", "Oak Log")
        );

        List<MacalotonItemPickerScreen.PickerItemEntry> all = MacalotonItemPickerScreen.filterItems(catalog, "");
        assertEquals(4, all.size());
        assertFalse(all.stream().anyMatch(e -> "minecraft:air".equals(e.registryId())));

        List<MacalotonItemPickerScreen.PickerItemEntry> byId = MacalotonItemPickerScreen.filterItems(catalog, "minecraft:iron_in");
        assertEquals(1, byId.size());
        assertEquals("minecraft:iron_ingot", byId.get(0).registryId());

        List<MacalotonItemPickerScreen.PickerItemEntry> byDisplay = MacalotonItemPickerScreen.filterItems(catalog, "GOLDEN APPLE");
        assertEquals(1, byDisplay.size());
        assertEquals("minecraft:golden_apple", byDisplay.get(0).registryId());
    }

    @Test
    public void paginatesGridSlicesWithinBounds() {
        List<MacalotonItemPickerScreen.PickerItemEntry> items = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            items.add(new MacalotonItemPickerScreen.PickerItemEntry("minecraft:item_" + i, "Item " + i));
        }

        assertEquals(2, MacalotonItemPickerScreen.totalPages(items.size(), MacalotonItemPickerScreen.ITEMS_PER_PAGE));
        assertEquals(54, MacalotonItemPickerScreen.pageSlice(items, 0, MacalotonItemPickerScreen.ITEMS_PER_PAGE).size());
        assertEquals(6, MacalotonItemPickerScreen.pageSlice(items, 1, MacalotonItemPickerScreen.ITEMS_PER_PAGE).size());
        assertEquals(6, MacalotonItemPickerScreen.pageSlice(items, 99, MacalotonItemPickerScreen.ITEMS_PER_PAGE).size());
        assertEquals(54, MacalotonItemPickerScreen.pageSlice(items, -3, MacalotonItemPickerScreen.ITEMS_PER_PAGE).size());
        assertEquals(0, MacalotonItemPickerScreen.pageSlice(List.of(), 0, 54).size());
    }

    @Test
    public void appendsSelectedItemsIntoOrdersDraftWithoutDuplicates() {
        String s1 = MacalotonConfigValidator.appendUniqueItemId("", "minecraft:iron_ingot");
        assertEquals("minecraft:iron_ingot", s1);

        String s2 = MacalotonConfigValidator.appendUniqueItemId(s1, "Minecraft:Oak_Log");
        assertEquals("minecraft:iron_ingot, minecraft:oak_log", s2);

        String s3 = MacalotonConfigValidator.appendUniqueItemId(s2, "minecraft:iron_ingot");
        assertEquals("minecraft:iron_ingot, minecraft:oak_log", s3);
    }

    @Test
    public void keepsPickerLayoutStrictlyInsideCompactViewports() {
        int[][] viewports = {
                {480, 240},
                {480, 250},
                {480, 270},
                {320, 240},
                {854, 480}
        };

        for (int[] vp : viewports) {
            int w = vp[0];
            int h = vp[1];
            MacalotonItemPickerScreen.PickerLayoutMetrics m = MacalotonItemPickerScreen.computeLayout(w, h);

            assertTrue("panelLeft >= 0 for " + w + "x" + h, m.panelLeft() >= 0);
            assertTrue("panelTop >= 0 for " + w + "x" + h, m.panelTop() >= 0);
            assertTrue("panel right <= screenWidth for " + w + "x" + h, m.panelLeft() + m.panelWidth() <= w);
            assertTrue("panelBottom <= screenHeight for " + w + "x" + h, m.panelBottom() <= h);
            assertTrue("search below title", m.titleY() + 9 < m.searchY());
            assertTrue("grid below search", m.searchY() + m.searchHeight() < m.gridTop());
            assertTrue("grid above footer", m.gridBottom() <= m.footerY());
            assertTrue("footer strictly inside panelBottom", m.footerBottom() <= m.panelBottom());
            assertTrue("footer strictly within screenHeight", m.footerBottom() <= h);
        }
    }
}
