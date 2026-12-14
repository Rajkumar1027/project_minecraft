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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deterministic, JSON-serializable state snapshot for LlmRouter, diagnostics, and autonomous planners.
 * Never holds or reads {@code secrets.json} values.
 */
public record MacalotonStateSnapshot(
        long capturedAtMs,
        boolean inWorld,
        PlayerVitals vitals,
        InventorySummary inventory,
        TaskStatusSummary task,
        List<StateActionEvent> recentEvents
) {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public record PlayerVitals(
            float health,
            float maxHealth,
            int foodLevel,
            float saturation,
            int airSupply,
            int maxAirSupply,
            boolean inWater,
            boolean underWater,
            boolean inLava,
            boolean onGround,
            String dimensionId,
            double x,
            double y,
            double z
    ) {
        public static PlayerVitals outOfWorld() {
            return new PlayerVitals(0f, 20f, 0, 0f, 0, 300, false, false, false, false, "none", 0.0, 0.0, 0.0);
        }
    }

    public record ToolDurabilitySummary(
            String slotName,
            String itemId,
            int damage,
            int maxDamage,
            int remainingDurability,
            double remainingFraction,
            boolean mending
    ) {
    }

    public record InventorySummary(
            int totalSlots,
            int occupiedSlots,
            int emptySlots,
            int totemOffhandCount,
            int totemReserveCount,
            List<ToolDurabilitySummary> toolsAndArmor,
            Map<String, Integer> itemCounts
    ) {
        public static InventorySummary empty() {
            return new InventorySummary(0, 0, 0, 0, 0, Collections.emptyList(), Collections.emptyMap());
        }
    }

    public record TaskStatusSummary(
            String botState,
            boolean automationEnabled,
            boolean shopEffective,
            boolean ordersEffective,
            boolean pathing,
            String activeProcess,
            String goalSummary
    ) {
        public static TaskStatusSummary idle() {
            return new TaskStatusSummary("IDLE", false, false, false, false, "none", "none");
        }
    }

    public record StateActionEvent(
            long timestampMs,
            String category,
            String action,
            String detail,
            double rewardDelta
    ) {
    }

    public static MacalotonStateSnapshot outOfWorld(long capturedAtMs, TaskStatusSummary task, List<StateActionEvent> recentEvents) {
        return new MacalotonStateSnapshot(
                capturedAtMs,
                false,
                PlayerVitals.outOfWorld(),
                InventorySummary.empty(),
                task == null ? TaskStatusSummary.idle() : task,
                recentEvents == null ? Collections.emptyList() : recentEvents
        );
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public String toPromptSummary() {
        if (!this.inWorld) {
            return "State: out-of-world, botState=" + this.task.botState();
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(
                Locale.ROOT,
                "Vitals: hp=%.1f/%.1f, food=%d, air=%d/%d, water=%s, dim=%s, pos=%.0f %.0f %.0f",
                this.vitals.health(),
                this.vitals.maxHealth(),
                this.vitals.foodLevel(),
                this.vitals.airSupply(),
                this.vitals.maxAirSupply(),
                this.vitals.inWater(),
                this.vitals.dimensionId(),
                this.vitals.x(),
                this.vitals.y(),
                this.vitals.z()
        ));
        sb.append(String.format(
                Locale.ROOT,
                "\nTask: state=%s, pathing=%s, process=%s, goal=%s",
                this.task.botState(),
                this.task.pathing(),
                this.task.activeProcess(),
                this.task.goalSummary()
        ));
        sb.append(String.format(
                Locale.ROOT,
                "\nInventory: emptySlots=%d/%d, totems=%d+%d",
                this.inventory.emptySlots(),
                this.inventory.totalSlots(),
                this.inventory.totemOffhandCount(),
                this.inventory.totemReserveCount()
        ));
        if (!this.inventory.toolsAndArmor().isEmpty()) {
            ToolDurabilitySummary mainHand = this.inventory.toolsAndArmor().get(0);
            sb.append(String.format(
                    Locale.ROOT,
                    ", main=%s(%.0f%%)",
                    mainHand.itemId(),
                    mainHand.remainingFraction() * 100.0
            ));
        }
        return sb.toString();
    }
}
