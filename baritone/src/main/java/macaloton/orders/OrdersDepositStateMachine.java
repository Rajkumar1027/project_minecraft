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

package macaloton.orders;

import macaloton.config.MacalotonConfig;
import macaloton.state.MacalotonStateSnapshot;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure deterministic state machine for /orders auto-deposit execution, allowlist verification, and safety aborts.
 */
public final class OrdersDepositStateMachine {

    public enum State {
        IDLE,
        OPENING_ORDERS,
        MATCHING_ORDER_SLOTS,
        TRANSFERRING_ITEMS,
        CLOSING,
        RESUMING,
        ABORTED
    }

    public record OrderSlotSnapshot(
            int slotIndex,
            boolean playerInventorySlot,
            String itemId,
            String displayName,
            List<String> loreLines,
            int count,
            int maxStackSize
    ) {
    }

    public record OrderMenuSnapshot(
            String title,
            List<OrderSlotSnapshot> slots
    ) {
    }

    public record OrdersSafetySnapshot(
            boolean automationEnabled,
            boolean ordersEnabled,
            boolean killSwitchTriggered,
            boolean survivalTriggered,
            boolean breathTriggered,
            boolean inFluid,
            boolean takingDamage,
            boolean hostileNearby
    ) {
        public boolean isSafeAndArmed() {
            return automationEnabled
                    && ordersEnabled
                    && !killSwitchTriggered
                    && !survivalTriggered
                    && !breathTriggered
                    && !inFluid
                    && !takingDamage
                    && !hostileNearby;
        }
    }

    public record TickAction(
            State state,
            String sendOrdersTarget,
            Integer quickMoveSlotIndex,
            boolean closeContainer,
            String statusReason
    ) {
    }

    public static final int DEFAULT_STEP_TIMEOUT_TICKS = 60;
    public static final int DEFAULT_CLICK_COOLDOWN_TICKS = 4;
    public static final int DEFAULT_MAX_STACKS_PER_RUN = 36;

    private static final Pattern FORMATTING_CODE = Pattern.compile("\u00A7.");

    private State state = State.IDLE;
    private String activeTargetPlayer = "";
    private Set<String> configuredItems = Set.of();
    private Set<String> matchedOrderItems = Set.of();
    private int ticksInStep = 0;
    private int cooldownTicksRemaining = 0;
    private int stacksTransferredThisRun = 0;
    private long totalStacksDepositedSession = 0L;
    private int roundRobinIndex = 0;
    private boolean commandSent = false;
    private String lastOutcomeReason = "";

    public State getState() {
        return state;
    }

    public String getActiveTargetPlayer() {
        return activeTargetPlayer;
    }

    public int getStacksTransferredThisRun() {
        return stacksTransferredThisRun;
    }

    public long getTotalStacksDepositedSession() {
        return totalStacksDepositedSession;
    }

    public String getLastOutcomeReason() {
        return lastOutcomeReason;
    }

    public boolean isBusy() {
        return state != State.IDLE && state != State.RESUMING && state != State.ABORTED;
    }

    public void resetToIdle() {
        this.state = State.IDLE;
        this.ticksInStep = 0;
        this.cooldownTicksRemaining = 0;
        this.commandSent = false;
        this.matchedOrderItems = Set.of();
    }

    public static List<String> validateRuntimeTargetPlayers(MacalotonConfig config) {
        if (config == null) {
            return List.of();
        }
        List<String> rawTargets = config.getOrders().getTargetPlayers();
        if (rawTargets == null || rawTargets.isEmpty()) {
            return List.of();
        }
        List<String> valid = new ArrayList<>();
        for (String target : rawTargets) {
            if (target == null || target.isBlank()) {
                continue;
            }
            String trimmed = target.trim();
            if (!config.isOwner(trimmed)) {
                return List.of(); // Strictly reject entire list if any non-owner target exists
            }
            valid.add(trimmed);
        }
        return List.copyOf(valid);
    }

    public static Set<String> normalizeOrderItems(MacalotonConfig config) {
        if (config == null || config.getOrders().getItems() == null) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String item : config.getOrders().getItems()) {
            if (item != null && !item.isBlank()) {
                set.add(item.trim().toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(set);
    }

    public static boolean hasConfiguredOrderItem(MacalotonStateSnapshot.InventorySummary inv, Set<String> orderItems) {
        if (inv == null || orderItems == null || orderItems.isEmpty() || inv.itemCounts() == null) {
            return false;
        }
        for (String itemId : orderItems) {
            if (inv.itemCounts().getOrDefault(itemId, 0) > 0) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFullnessTriggered(MacalotonStateSnapshot.InventorySummary inv, MacalotonConfig config) {
        if (inv == null || config == null || !config.isOrdersEffective() || inv.totalSlots() <= 0) {
            return false;
        }
        Set<String> items = normalizeOrderItems(config);
        if (!hasConfiguredOrderItem(inv, items)) {
            return false;
        }
        double fillRatio = (double) inv.occupiedSlots() / (double) inv.totalSlots();
        return fillRatio >= config.getOrders().getFullnessThreshold();
    }

    public String startDeposit(
            MacalotonConfig config,
            MacalotonStateSnapshot.InventorySummary inventory,
            OrdersSafetySnapshot safety
    ) {
        if (safety == null || !safety.isSafeAndArmed()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders blocked: automation/orders disabled or unsafe";
            return this.lastOutcomeReason;
        }
        if (config == null) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders config missing";
            return this.lastOutcomeReason;
        }
        List<String> validTargets = validateRuntimeTargetPlayers(config);
        if (validTargets.isEmpty()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders blocked: targetPlayers empty or contains non-owner";
            return this.lastOutcomeReason;
        }
        Set<String> orderItems = normalizeOrderItems(config);
        if (orderItems.isEmpty()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders blocked: no orders.items configured";
            return this.lastOutcomeReason;
        }
        if (!hasConfiguredOrderItem(inventory, orderItems)) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders skipped: no configured items in inventory";
            return this.lastOutcomeReason;
        }

        int idx = Math.floorMod(this.roundRobinIndex, validTargets.size());
        this.roundRobinIndex = (idx + 1) % validTargets.size();
        this.activeTargetPlayer = validTargets.get(idx);
        this.configuredItems = orderItems;
        this.matchedOrderItems = Set.of();
        this.ticksInStep = 0;
        this.cooldownTicksRemaining = 0;
        this.stacksTransferredThisRun = 0;
        this.commandSent = false;
        this.state = State.OPENING_ORDERS;
        this.lastOutcomeReason = "";
        return null;
    }

    public void abort(String reason) {
        this.state = State.ABORTED;
        this.lastOutcomeReason = reason == null ? "Aborted" : reason;
    }

    public TickAction tick(
            OrdersSafetySnapshot safety,
            OrderMenuSnapshot openMenu,
            int stepTimeoutTicks,
            int clickCooldownTicks,
            int maxStacksPerRun
    ) {
        if (!isBusy()) {
            return new TickAction(this.state, null, null, false, this.lastOutcomeReason);
        }
        if (safety == null || !safety.isSafeAndArmed()) {
            abort("Safety or kill-switch interrupted /orders");
            return new TickAction(this.state, null, null, openMenu != null, this.lastOutcomeReason);
        }

        int safeTimeout = Math.max(10, stepTimeoutTicks);
        this.ticksInStep++;
        if (this.ticksInStep > safeTimeout) {
            abort("Timed out in " + this.state.name());
            return new TickAction(this.state, null, null, openMenu != null, this.lastOutcomeReason);
        }

        return switch (this.state) {
            case OPENING_ORDERS -> handleOpeningOrders(openMenu);
            case MATCHING_ORDER_SLOTS -> handleMatchingSlots(openMenu);
            case TRANSFERRING_ITEMS -> handleTransferringItems(openMenu, clickCooldownTicks, maxStacksPerRun);
            case CLOSING -> handleClosing(openMenu);
            default -> new TickAction(this.state, null, null, false, this.lastOutcomeReason);
        };
    }

    private TickAction handleOpeningOrders(OrderMenuSnapshot openMenu) {
        if (!this.commandSent) {
            this.commandSent = true;
            return new TickAction(this.state, this.activeTargetPlayer, null, false,
                    "Sending /orders " + this.activeTargetPlayer);
        }
        if (openMenu != null) {
            this.state = State.MATCHING_ORDER_SLOTS;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, false, "Inspecting order slots");
        }
        return new TickAction(this.state, null, null, false, "Waiting for /orders container");
    }

    private TickAction handleMatchingSlots(OrderMenuSnapshot openMenu) {
        if (openMenu == null) {
            abort("Order container closed unexpectedly");
            return new TickAction(this.state, null, null, false, this.lastOutcomeReason);
        }
        Set<String> matched = findMatchingOrderItems(openMenu, this.configuredItems);
        if (matched.isEmpty()) {
            abort("No matching active order slots found for " + this.activeTargetPlayer);
            return new TickAction(this.state, null, null, true, this.lastOutcomeReason);
        }
        this.matchedOrderItems = matched;
        this.state = State.TRANSFERRING_ITEMS;
        this.ticksInStep = 0;
        return new TickAction(this.state, null, null, false, "Matched order items: " + String.join(", ", matched));
    }

    private TickAction handleTransferringItems(
            OrderMenuSnapshot openMenu,
            int clickCooldownTicks,
            int maxStacksPerRun
    ) {
        if (openMenu == null) {
            this.lastOutcomeReason = "Order menu closed after " + this.stacksTransferredThisRun + " stack(s)";
            this.state = State.RESUMING;
            return new TickAction(this.state, null, null, false, this.lastOutcomeReason);
        }
        if (this.cooldownTicksRemaining > 0) {
            this.cooldownTicksRemaining--;
            return new TickAction(this.state, null, null, false, "Transfer click cooldown");
        }
        int safeCap = Math.max(1, maxStacksPerRun);
        if (this.stacksTransferredThisRun >= safeCap) {
            this.lastOutcomeReason = "Reached per-run deposit cap (" + safeCap + " stacks)";
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, true, this.lastOutcomeReason);
        }

        // Re-check that the order container still has room or matching slots
        if (findMatchingOrderItems(openMenu, this.matchedOrderItems).isEmpty()) {
            this.lastOutcomeReason = "Order full or fulfilled (" + this.stacksTransferredThisRun + " stack(s) deposited)";
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, true, this.lastOutcomeReason);
        }

        OrderSlotSnapshot nextPlayerSlot = findNextTransferablePlayerSlot(openMenu, this.matchedOrderItems);
        if (nextPlayerSlot == null) {
            this.lastOutcomeReason = "Deposited " + this.stacksTransferredThisRun + " stack(s) to " + this.activeTargetPlayer;
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, true, this.lastOutcomeReason);
        }

        this.cooldownTicksRemaining = Math.max(1, clickCooldownTicks);
        this.stacksTransferredThisRun++;
        this.totalStacksDepositedSession++;
        this.ticksInStep = 0;
        return new TickAction(this.state, null, nextPlayerSlot.slotIndex(), false,
                "Depositing " + nextPlayerSlot.itemId() + " from slot " + nextPlayerSlot.slotIndex());
    }

    private TickAction handleClosing(OrderMenuSnapshot openMenu) {
        if (openMenu == null) {
            this.state = State.RESUMING;
            return new TickAction(this.state, null, null, false, this.lastOutcomeReason);
        }
        return new TickAction(this.state, null, null, true, "Closing /orders container");
    }

    public static Set<String> findMatchingOrderItems(OrderMenuSnapshot menu, Set<String> configuredItems) {
        if (menu == null || menu.slots() == null || configuredItems == null || configuredItems.isEmpty()) {
            return Set.of();
        }
        Set<String> matched = new LinkedHashSet<>();
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot == null || slot.playerInventorySlot()) {
                continue;
            }
            String slotId = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
            if (!slotId.isEmpty() && configuredItems.contains(slotId)) {
                // Only match if slot has room (empty-like or below max stack) or is an order icon with lore
                if (slot.count() < Math.max(1, slot.maxStackSize()) || hasOrderIndicatorLore(slot.loreLines())) {
                    matched.add(slotId);
                }
                continue;
            }
            // Fallback: check display name / lore referencing a configured item ID short name
            String displayLower = stripFormatting(slot.displayName()).toLowerCase(Locale.ROOT);
            for (String targetId : configuredItems) {
                String shortName = targetId.contains(":") ? targetId.substring(targetId.indexOf(':') + 1) : targetId;
                String readable = shortName.replace('_', ' ');
                if (!readable.isBlank() && displayLower.contains(readable) && hasOrderIndicatorLore(slot.loreLines())) {
                    matched.add(targetId);
                }
            }
        }
        return Set.copyOf(matched);
    }

    private static boolean hasOrderIndicatorLore(List<String> loreLines) {
        if (loreLines == null || loreLines.isEmpty()) {
            return false;
        }
        for (String line : loreLines) {
            if (line == null) {
                continue;
            }
            String lower = stripFormatting(line).toLowerCase(Locale.ROOT);
            if (lower.contains("order") || lower.contains("deliver") || lower.contains("deposit")
                    || lower.contains("needed") || lower.contains("remaining") || lower.contains("/")) {
                return true;
            }
        }
        return false;
    }

    public static OrderSlotSnapshot findNextTransferablePlayerSlot(
            OrderMenuSnapshot menu,
            Set<String> matchedItems
    ) {
        if (menu == null || menu.slots() == null || matchedItems == null || matchedItems.isEmpty()) {
            return null;
        }
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot == null || !slot.playerInventorySlot() || slot.count() <= 0) {
                continue;
            }
            String slotId = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
            if (matchedItems.contains(slotId)) {
                return slot;
            }
        }
        return null;
    }

    public static String stripFormatting(String raw) {
        if (raw == null) {
            return "";
        }
        return FORMATTING_CODE.matcher(raw).replaceAll("");
    }
}
