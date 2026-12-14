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

package macaloton.state;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonStateProviderTest {

    @Test
    public void degradesSafelyOutOfWorldAndExcludesSecrets() {
        StateEventHistory history = new StateEventHistory(4, () -> 1234L);
        history.record("system", "init", "ready", 0.0);

        MacalotonStateSnapshot out = MacalotonStateProvider.capture(null, null, null, history);
        assertFalse(out.inWorld());
        assertEquals("IDLE", out.task().botState());
        assertEquals(1, out.recentEvents().size());

        String json = out.toJson();
        assertTrue(json.contains("\"inWorld\":false"));
        assertFalse(json.toLowerCase().contains("secret"));
        assertFalse(json.toLowerCase().contains("apikey"));
        assertFalse(json.toLowerCase().contains("sk-"));

        String summary = out.toPromptSummary();
        assertTrue(summary.contains("out-of-world"));
    }

    @Test
    public void summarizesInventoryTotemsAndToolDurability() {
        List<MacalotonStateProvider.StackEntry> slots = new ArrayList<>();
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:netherite_pickaxe", 1));
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:oak_log", 16));
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:oak_log", 8));
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:totem_of_undying", 1)); // offhand
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:totem_of_undying", 1)); // reserve
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:totem_of_undying", 1)); // reserve
        slots.add(null);
        slots.add(new MacalotonStateProvider.StackEntry("minecraft:air", 1));

        List<MacalotonStateSnapshot.ToolDurabilitySummary> tools = List.of(
                new MacalotonStateSnapshot.ToolDurabilitySummary(
                        "mainhand", "minecraft:netherite_pickaxe", 200, 2031, 1831, 1831.0 / 2031.0, true
                )
        );

        MacalotonStateSnapshot.InventorySummary summary =
                MacalotonStateProvider.summarizeInventoryFromStacks(slots, 1, tools);

        assertEquals(8, summary.totalSlots());
        assertEquals(6, summary.occupiedSlots());
        assertEquals(2, summary.emptySlots());
        assertEquals(1, summary.totemOffhandCount());
        assertEquals(2, summary.totemReserveCount());
        assertEquals(Integer.valueOf(24), summary.itemCounts().get("minecraft:oak_log"));
        assertTrue(summary.toolsAndArmor().get(0).mending());

        MacalotonStateSnapshot inWorld = new MacalotonStateSnapshot(
                999L,
                true,
                new MacalotonStateSnapshot.PlayerVitals(
                        18f, 20f, 16, 4.0f, 280, 300, false, false, false, true,
                        "minecraft:overworld", 10.0, 64.0, -20.0
                ),
                summary,
                new MacalotonStateSnapshot.TaskStatusSummary(
                        "MINING", true, false, false, true, "Mine oak_log", "GoalBlock{10,64,-20}"
                ),
                List.of()
        );
        String prompt = inWorld.toPromptSummary();
        assertTrue(prompt.contains("hp=18.0/20.0"));
        assertTrue(prompt.contains("minecraft:overworld"));
        assertTrue(prompt.contains("totems=1+2"));
        assertTrue(prompt.contains("minecraft:netherite_pickaxe"));
    }

    @Test
    public void boundsEventHistoryAndIsolatesObserversAndSink() {
        AtomicLong clock = new AtomicLong(100L);
        StateEventHistory history = new StateEventHistory(3, clock::incrementAndGet);
        AtomicInteger sinkCount = new AtomicInteger();
        history.setRewardSink(e -> {
            sinkCount.incrementAndGet();
            if ("boom".equals(e.action())) {
                throw new RuntimeException("sink error");
            }
        });
        history.addObserver(s -> {
            throw new RuntimeException("observer error");
        });

        history.record("drops", "a", "1", 0.5);
        history.record("drops", "boom", "2", -0.5);
        history.record("drops", "c", "3", 1.0);
        history.record("drops", "d", "4", 1.0);

        List<MacalotonStateSnapshot.StateActionEvent> events = history.snapshot();
        assertEquals(3, events.size());
        assertEquals("boom", events.get(0).action());
        assertEquals("c", events.get(1).action());
        assertEquals("d", events.get(2).action());
        assertEquals(4, sinkCount.get());

        history.notifyObservers(MacalotonStateProvider.capture(null, null, null, history));
    }
}
