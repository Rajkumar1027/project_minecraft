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

import macaloton.Macaloton;
import macaloton.MacalotonRuntime;
import macaloton.api.pathing.goals.Goal;
import macaloton.api.process.IMacalotonProcess;
import macaloton.config.MacalotonConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Samples live Minecraft player vitals, inventory, tool durability, and task state on the client thread.
 */
public final class MacalotonStateProvider {

    public record StackEntry(String itemId, int count) {
    }

    private MacalotonStateProvider() {
    }

    public static MacalotonStateSnapshot capture(
            Minecraft mc,
            Macaloton macaloton,
            MacalotonRuntime runtime,
            StateEventHistory history
    ) {
        long now = System.currentTimeMillis();
        List<MacalotonStateSnapshot.StateActionEvent> recent = history == null
                ? Collections.emptyList()
                : history.snapshot();
        MacalotonStateSnapshot.TaskStatusSummary task = captureTaskSummary(macaloton, runtime);

        if (mc == null || mc.player == null || mc.level == null) {
            return MacalotonStateSnapshot.outOfWorld(now, task, recent);
        }

        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        String dimId = level.dimension().identifier().toString();

        MacalotonStateSnapshot.PlayerVitals vitals = new MacalotonStateSnapshot.PlayerVitals(
                player.getHealth(),
                player.getMaxHealth(),
                player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(),
                player.getAirSupply(),
                player.getMaxAirSupply(),
                player.isInWater(),
                player.isUnderWater(),
                player.isInLava(),
                player.onGround(),
                dimId,
                player.position().x,
                player.position().y,
                player.position().z
        );

        MacalotonStateSnapshot.InventorySummary invSummary = captureInventorySummary(player);
        return new MacalotonStateSnapshot(now, true, vitals, invSummary, task, recent);
    }

    public static MacalotonStateSnapshot.TaskStatusSummary captureTaskSummary(Macaloton macaloton, MacalotonRuntime runtime) {
        String botState = runtime == null ? "IDLE" : runtime.resolveBotState().name();
        MacalotonConfig cfg = runtime == null ? null : runtime.getConfigManager().getConfig();
        boolean automationEnabled = cfg != null && cfg.isAutomationEnabled();
        boolean shopEffective = cfg != null && cfg.isShopEffective();
        boolean ordersEffective = cfg != null && cfg.isOrdersEffective();

        if (macaloton == null) {
            return new MacalotonStateSnapshot.TaskStatusSummary(
                    botState, automationEnabled, shopEffective, ordersEffective, false, "none", "none"
            );
        }
        boolean pathing = macaloton.getPathingBehavior().isPathing();
        Optional<IMacalotonProcess> active = macaloton.getPathingControlManager().mostRecentInControl();
        String procName = active.map(IMacalotonProcess::displayName).orElse("none");
        Goal goal = macaloton.getPathingBehavior().getGoal();
        String goalStr = goal == null ? "none" : goal.toString();

        return new MacalotonStateSnapshot.TaskStatusSummary(
                botState, automationEnabled, shopEffective, ordersEffective, pathing, procName, goalStr
        );
    }

    public static MacalotonStateSnapshot.InventorySummary captureInventorySummary(LocalPlayer player) {
        if (player == null) {
            return MacalotonStateSnapshot.InventorySummary.empty();
        }
        Inventory inv = player.getInventory();
        // Main inventory + hotbar is strictly 36 slots (0..35); exclude armor/offhand from fullness math.
        int size = Math.min(36, inv.getContainerSize());
        List<StackEntry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty() || stack.getItem() == Items.AIR) {
                entries.add(null);
            } else {
                Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                String id = key == null ? "minecraft:unknown" : key.toString().toLowerCase(Locale.ROOT);
                entries.add(new StackEntry(id, stack.getCount()));
            }
        }

        ItemStack offhand = player.getItemBySlot(EquipmentSlot.OFFHAND);
        int offhandTotems = (offhand != null && !offhand.isEmpty() && offhand.getItem() == Items.TOTEM_OF_UNDYING)
                ? offhand.getCount()
                : 0;

        List<MacalotonStateSnapshot.ToolDurabilitySummary> tools = new ArrayList<>();
        collectSlotDurability(tools, "mainhand", player.getItemBySlot(EquipmentSlot.MAINHAND));
        collectSlotDurability(tools, "offhand", offhand);
        collectSlotDurability(tools, "head", player.getItemBySlot(EquipmentSlot.HEAD));
        collectSlotDurability(tools, "chest", player.getItemBySlot(EquipmentSlot.CHEST));
        collectSlotDurability(tools, "legs", player.getItemBySlot(EquipmentSlot.LEGS));
        collectSlotDurability(tools, "feet", player.getItemBySlot(EquipmentSlot.FEET));

        return summarizeInventoryFromStacks(entries, offhandTotems, tools);
    }

    public static MacalotonStateSnapshot.InventorySummary summarizeInventoryFromStacks(
            List<StackEntry> slots,
            int offhandTotemCount,
            List<MacalotonStateSnapshot.ToolDurabilitySummary> toolsAndArmor
    ) {
        if (slots == null) {
            return MacalotonStateSnapshot.InventorySummary.empty();
        }
        int totalSlots = slots.size();
        int occupied = 0;
        int empty = 0;
        int totalTotemsInSlots = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();

        for (StackEntry entry : slots) {
            if (entry == null || entry.count() <= 0 || entry.itemId() == null || "minecraft:air".equals(entry.itemId())) {
                empty++;
                continue;
            }
            occupied++;
            String id = entry.itemId().trim().toLowerCase(Locale.ROOT);
            counts.merge(id, entry.count(), Integer::sum);
            if ("minecraft:totem_of_undying".equals(id)) {
                totalTotemsInSlots += entry.count();
            }
        }

        int reserveTotems = Math.max(0, totalTotemsInSlots - Math.max(0, offhandTotemCount));
        List<MacalotonStateSnapshot.ToolDurabilitySummary> safeTools = toolsAndArmor == null
                ? Collections.emptyList()
                : List.copyOf(toolsAndArmor);

        return new MacalotonStateSnapshot.InventorySummary(
                totalSlots,
                occupied,
                empty,
                Math.max(0, offhandTotemCount),
                reserveTotems,
                safeTools,
                Collections.unmodifiableMap(counts)
        );
    }

    private static void collectSlotDurability(
            List<MacalotonStateSnapshot.ToolDurabilitySummary> out,
            String slotName,
            ItemStack stack
    ) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String id = key == null ? "minecraft:unknown" : key.toString().toLowerCase(Locale.ROOT);
        int maxDamage = Math.max(1, stack.getMaxDamage());
        int damage = Math.max(0, stack.getDamageValue());
        int remaining = Math.max(0, maxDamage - damage);
        double frac = remaining / (double) maxDamage;
        out.add(new MacalotonStateSnapshot.ToolDurabilitySummary(
                slotName,
                id,
                damage,
                maxDamage,
                remaining,
                frac,
                isMendingEnchanted(stack)
        ));
    }

    public static boolean isMendingEnchanted(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        for (var entry : stack.getEnchantments().entrySet()) {
            Holder<Enchantment> holder = entry.getKey();
            if (holder != null && holder.is(Enchantments.MENDING) && entry.getIntValue() > 0) {
                return true;
            }
        }
        return false;
    }
}
