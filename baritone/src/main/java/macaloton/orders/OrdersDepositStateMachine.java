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
        HANDLING_ORDERS_LIST,
        WAIT_FOR_DELIVER_GUI,
        FILLING_DELIVERY_GUI,
        WAIT_AFTER_DELIVERY,
        CLOSING,
        RESUMING,
        ABORTED
    }

    public enum ClickActionType {
        NONE,
        PICKUP,
        QUICK_MOVE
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
            int containerId,
            String title,
            List<OrderSlotSnapshot> slots
    ) {
        public OrderMenuSnapshot(String title, List<OrderSlotSnapshot> slots) {
            this(1, title, slots);
        }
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
            String sendOrdersCommand,
            Integer clickSlotIndex,
            ClickActionType clickType,
            boolean closeContainer,
            String statusReason
    ) {
    }

    public static final int DEFAULT_STEP_TIMEOUT_TICKS = 160;
    public static final int DEFAULT_OPEN_TIMEOUT_TICKS = 200;
    public static final int DEFAULT_CLICK_COOLDOWN_TICKS = 1;
    public static final int DEFAULT_MAX_STACKS_PER_RUN = 36;
    private static final int DELIVER_SETTLE_TICKS = 2;
    private static final int AFTER_DELIVERY_MIN_WAIT_TICKS = 5;
    private static final int AFTER_DELIVERY_REOPEN_TICKS = 35;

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
    private boolean dryRun = false;
    private int ordersListContainerId = -1;
    private int lastClosedContainerId = -1;
    private int deliveryCyclesThisRun = 0;
    private String lastOutcomeReason = "";

    public State getState() {
        return state;
    }

    public boolean isDryRun() {
        return dryRun;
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
        this.dryRun = false;
        this.matchedOrderItems = Set.of();
        this.ordersListContainerId = -1;
        this.lastClosedContainerId = -1;
        this.deliveryCyclesThisRun = 0;
    }

    /**
     * Validates configured buyer usernames at runtime. Buyers do NOT need to be on the owner allowlist.
     */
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
            String trimmed = macaloton.config.MacalotonConfigValidator.normalizeOrdersTargetBuyer(target);
            if (trimmed.isBlank()) {
                continue;
            }
            if (macaloton.config.MacalotonConfigValidator.isValidMinecraftUsername(trimmed)) {
                valid.add(trimmed);
            }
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

    public static double computeFillRatio(MacalotonStateSnapshot.InventorySummary inv) {
        if (inv == null || inv.totalSlots() <= 0) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, (double) inv.occupiedSlots() / (double) inv.totalSlots()));
    }

    public static boolean isFullnessTriggered(MacalotonStateSnapshot.InventorySummary inv, MacalotonConfig config) {
        if (inv == null || config == null || !config.isOrdersEffective() || inv.totalSlots() <= 0) {
            return false;
        }
        Set<String> items = normalizeOrderItems(config);
        if (!hasConfiguredOrderItem(inv, items)) {
            return false;
        }
        double fillRatio = computeFillRatio(inv);
        return fillRatio >= config.getOrders().getFullnessThreshold();
    }

    public String startDeposit(
            MacalotonConfig config,
            MacalotonStateSnapshot.InventorySummary inventory,
            OrdersSafetySnapshot safety
    ) {
        return startDeposit(config, inventory, safety, false);
    }

    public String startDeposit(
            MacalotonConfig config,
            MacalotonStateSnapshot.InventorySummary inventory,
            OrdersSafetySnapshot safety,
            boolean dryRun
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
        // Empty targetPlayers is allowed: dispatches global `/orders` and matches configured items across any buyer.
        List<String> rawTargets = config.getOrders().getTargetPlayers();
        if (rawTargets != null && !rawTargets.isEmpty() && validTargets.isEmpty()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Orders blocked: targetPlayers contains only invalid usernames";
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

        if (validTargets.isEmpty()) {
            this.activeTargetPlayer = "";
        } else {
            int idx = Math.floorMod(this.roundRobinIndex, validTargets.size());
            this.roundRobinIndex = (idx + 1) % validTargets.size();
            this.activeTargetPlayer = validTargets.get(idx);
        }
        this.configuredItems = orderItems;
        this.matchedOrderItems = Set.of();
        this.ticksInStep = 0;
        this.cooldownTicksRemaining = 0;
        this.stacksTransferredThisRun = 0;
        this.commandSent = false;
        this.dryRun = dryRun;
        this.ordersListContainerId = -1;
        this.lastClosedContainerId = -1;
        this.deliveryCyclesThisRun = 0;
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
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        }
        if (safety == null || !safety.isSafeAndArmed()) {
            abort("Safety or kill-switch interrupted /orders");
            return new TickAction(this.state, null, null, ClickActionType.NONE, openMenu != null, this.lastOutcomeReason);
        }

        int safeTimeout = Math.max(10, stepTimeoutTicks);
        this.ticksInStep++;
        if (this.ticksInStep > safeTimeout) {
            abort("Timed out in " + this.state.name());
            return new TickAction(this.state, null, null, ClickActionType.NONE, openMenu != null, this.lastOutcomeReason);
        }

        return switch (this.state) {
            case OPENING_ORDERS -> handleOpeningOrders(openMenu);
            case HANDLING_ORDERS_LIST -> handleOrdersList(openMenu);
            case WAIT_FOR_DELIVER_GUI -> handleWaitForDeliverGui(openMenu);
            case FILLING_DELIVERY_GUI -> handleFillingDeliveryGui(openMenu, clickCooldownTicks, maxStacksPerRun);
            case WAIT_AFTER_DELIVERY -> handleWaitAfterDelivery(openMenu, maxStacksPerRun);
            case CLOSING -> handleClosing(openMenu);
            default -> new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        };
    }

    private String buildOrdersCommand() {
        return this.activeTargetPlayer == null || this.activeTargetPlayer.isBlank()
                ? "orders"
                : "orders " + this.activeTargetPlayer;
    }

    private static boolean isDeliverScreenTitle(String title) {
        if (title == null) {
            return false;
        }
        String lower = stripFormatting(title).toLowerCase(Locale.ROOT);
        return lower.contains("deliver") || lower.contains("deposit");
    }

    private static boolean isOrderListScreenTitle(String title) {
        if (title == null) {
            return false;
        }
        String lower = stripFormatting(title).toLowerCase(Locale.ROOT);
        return lower.contains("order") && !isDeliverScreenTitle(title);
    }

    private static boolean hasContainerLoadedItems(OrderMenuSnapshot menu) {
        if (menu == null || menu.slots() == null) {
            return false;
        }
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot != null && !slot.playerInventorySlot() && slot.count() > 0 && slot.itemId() != null && !slot.itemId().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private TickAction handleOpeningOrders(OrderMenuSnapshot openMenu) {
        if (!this.commandSent) {
            this.commandSent = true;
            String cmd = buildOrdersCommand();
            return new TickAction(this.state, cmd, null, ClickActionType.NONE, false, "Sending /" + cmd);
        }
        if (openMenu != null) {
            this.ticksInStep = 0;
            if (isDeliverScreenTitle(openMenu.title())) {
                if (this.dryRun) {
                    this.lastOutcomeReason = "Dry-run opened delivery GUI"
                            + (this.activeTargetPlayer.isBlank() ? "" : " for " + this.activeTargetPlayer);
                    this.state = State.CLOSING;
                    return new TickAction(this.state, null, null, ClickActionType.NONE, true, this.lastOutcomeReason);
                }
                this.matchedOrderItems = this.configuredItems;
                this.state = State.FILLING_DELIVERY_GUI;
                return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Opened delivery GUI");
            }
            this.ordersListContainerId = openMenu.containerId();
            this.state = State.HANDLING_ORDERS_LIST;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Opened orders list GUI");
        }
        return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting for /orders GUI");
    }

    private TickAction handleOrdersList(OrderMenuSnapshot openMenu) {
        if (openMenu == null) {
            abort("Orders list GUI closed unexpectedly");
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        }
        if (isDeliverScreenTitle(openMenu.title())) {
            this.matchedOrderItems = this.configuredItems;
            this.state = State.FILLING_DELIVERY_GUI;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Switched to delivery GUI");
        }
        if (!hasContainerLoadedItems(openMenu)) {
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting for order slots to populate");
        }
        OrderSlotSnapshot targetOrderSlot = findOrderListSlot(openMenu, this.configuredItems, this.activeTargetPlayer);
        if (targetOrderSlot == null) {
            String who = this.activeTargetPlayer == null || this.activeTargetPlayer.isBlank()
                    ? "any buyer"
                    : this.activeTargetPlayer;
            abort("No matching active order slots found for " + who);
            return new TickAction(this.state, null, null, ClickActionType.NONE, true, this.lastOutcomeReason);
        }
        String matchedId = resolveMatchedItemId(targetOrderSlot, this.configuredItems);
        this.matchedOrderItems = matchedId != null ? Set.of(matchedId) : this.configuredItems;
        this.ordersListContainerId = openMenu.containerId();
        if (this.dryRun) {
            this.lastOutcomeReason = "Dry-run matched slot " + targetOrderSlot.slotIndex()
                    + " (" + targetOrderSlot.itemId() + ")"
                    + (this.activeTargetPlayer.isBlank() ? "" : " for " + this.activeTargetPlayer);
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, ClickActionType.NONE, true, this.lastOutcomeReason);
        }
        this.state = State.WAIT_FOR_DELIVER_GUI;
        this.ticksInStep = 0;
        return new TickAction(
                this.state,
                null,
                targetOrderSlot.slotIndex(),
                ClickActionType.PICKUP,
                false,
                "Selecting order slot " + targetOrderSlot.slotIndex() + " (" + targetOrderSlot.itemId() + ")"
        );
    }

    private TickAction handleWaitForDeliverGui(OrderMenuSnapshot openMenu) {
        if (openMenu == null) {
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting for delivery GUI");
        }
        if (isDeliverScreenTitle(openMenu.title()) || openMenu.containerId() != this.ordersListContainerId) {
            this.state = State.FILLING_DELIVERY_GUI;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Delivery GUI opened");
        }
        return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting for delivery GUI transition");
    }

    private TickAction handleFillingDeliveryGui(
            OrderMenuSnapshot openMenu,
            int clickCooldownTicks,
            int maxStacksPerRun
    ) {
        if (openMenu == null) {
            this.lastOutcomeReason = "Delivery GUI closed after " + this.stacksTransferredThisRun + " stack(s)";
            this.state = State.RESUMING;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        }
        if (this.ticksInStep < DELIVER_SETTLE_TICKS) {
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Settling delivery GUI");
        }
        if (this.cooldownTicksRemaining > 0) {
            this.cooldownTicksRemaining--;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Transfer click cooldown");
        }
        int safeCap = Math.max(1, maxStacksPerRun);
        if (this.stacksTransferredThisRun >= safeCap) {
            this.lastClosedContainerId = openMenu.containerId();
            this.deliveryCyclesThisRun++;
            this.lastOutcomeReason = "Reached per-run deposit cap (" + safeCap + " stacks)";
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, ClickActionType.NONE, true, this.lastOutcomeReason);
        }

        int openContainerCapacity = countOpenDeliverySlots(openMenu, this.matchedOrderItems);
        OrderSlotSnapshot nextPlayerSlot = findNextTransferablePlayerSlot(openMenu, this.matchedOrderItems);
        if (openContainerCapacity <= 0 || nextPlayerSlot == null) {
            this.lastClosedContainerId = openMenu.containerId();
            this.deliveryCyclesThisRun++;
            this.lastOutcomeReason = "Deposited " + this.stacksTransferredThisRun + " stack(s)"
                    + (this.activeTargetPlayer.isBlank() ? "" : " to " + this.activeTargetPlayer);
            this.state = State.WAIT_AFTER_DELIVERY;
            this.ticksInStep = 0;
            return new TickAction(this.state, null, null, ClickActionType.NONE, true, this.lastOutcomeReason);
        }

        this.cooldownTicksRemaining = Math.max(0, clickCooldownTicks);
        this.stacksTransferredThisRun++;
        this.totalStacksDepositedSession++;
        return new TickAction(
                this.state,
                null,
                nextPlayerSlot.slotIndex(),
                ClickActionType.QUICK_MOVE,
                false,
                "Depositing " + nextPlayerSlot.itemId() + " from slot " + nextPlayerSlot.slotIndex()
        );
    }

    private TickAction handleWaitAfterDelivery(OrderMenuSnapshot openMenu, int maxStacksPerRun) {
        if (this.ticksInStep < AFTER_DELIVERY_MIN_WAIT_TICKS) {
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting after delivery");
        }
        if (openMenu != null && openMenu.containerId() != this.lastClosedContainerId) {
            boolean hasItemsLeft = findNextTransferablePlayerSlot(openMenu, this.configuredItems) != null;
            if (!hasItemsLeft || this.stacksTransferredThisRun >= Math.max(1, maxStacksPerRun)) {
                this.state = State.CLOSING;
                this.ticksInStep = 0;
                return new TickAction(this.state, null, null, ClickActionType.NONE, true, "Delivery complete");
            }
            if (isDeliverScreenTitle(openMenu.title())) {
                this.matchedOrderItems = this.configuredItems;
                this.state = State.FILLING_DELIVERY_GUI;
                this.ticksInStep = 0;
                return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Continuing next delivery GUI");
            }
            if (isOrderListScreenTitle(openMenu.title())) {
                this.ordersListContainerId = openMenu.containerId();
                this.state = State.HANDLING_ORDERS_LIST;
                this.ticksInStep = 0;
                return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Continuing next order in list");
            }
        }
        if (openMenu == null && this.ticksInStep >= AFTER_DELIVERY_REOPEN_TICKS) {
            this.state = State.RESUMING;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        }
        return new TickAction(this.state, null, null, ClickActionType.NONE, false, "Waiting post-delivery");
    }

    private TickAction handleClosing(OrderMenuSnapshot openMenu) {
        if (openMenu == null) {
            this.state = State.RESUMING;
            return new TickAction(this.state, null, null, ClickActionType.NONE, false, this.lastOutcomeReason);
        }
        return new TickAction(this.state, null, null, ClickActionType.NONE, true, "Closing /orders container");
    }

    public static OrderSlotSnapshot findOrderListSlot(
            OrderMenuSnapshot menu,
            Set<String> configuredItems,
            String buyerFilter
    ) {
        if (menu == null || menu.slots() == null || configuredItems == null || configuredItems.isEmpty()) {
            return null;
        }
        String buyerLower = buyerFilter == null ? "" : buyerFilter.trim().toLowerCase(Locale.ROOT);
        OrderSlotSnapshot firstItemMatch = null;
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot == null || slot.playerInventorySlot() || slot.count() <= 0) {
                continue;
            }
            String matchedId = resolveMatchedItemId(slot, configuredItems);
            if (matchedId == null) {
                continue;
            }
            if (firstItemMatch == null) {
                firstItemMatch = slot;
            }
            if (buyerLower.isEmpty() || slotMentionsBuyer(slot, buyerLower)) {
                return slot;
            }
        }
        // If /orders <buyer> already filtered on server, slots may not repeat the buyer name in lore
        return firstItemMatch;
    }

    private static boolean slotMentionsBuyer(OrderSlotSnapshot slot, String buyerLower) {
        if (stripFormatting(slot.displayName()).toLowerCase(Locale.ROOT).contains(buyerLower)) {
            return true;
        }
        if (slot.loreLines() != null) {
            for (String line : slot.loreLines()) {
                if (line != null && stripFormatting(line).toLowerCase(Locale.ROOT).contains(buyerLower)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String resolveMatchedItemId(OrderSlotSnapshot slot, Set<String> configuredItems) {
        String slotId = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
        if (!slotId.isEmpty() && configuredItems.contains(slotId)) {
            return slotId;
        }
        String displayLower = stripFormatting(slot.displayName()).toLowerCase(Locale.ROOT);
        for (String targetId : configuredItems) {
            String shortName = targetId.contains(":") ? targetId.substring(targetId.indexOf(':') + 1) : targetId;
            String readable = shortName.replace('_', ' ');
            if (!readable.isBlank() && displayLower.contains(readable)) {
                return targetId;
            }
        }
        return null;
    }

    public static int countOpenDeliverySlots(OrderMenuSnapshot menu, Set<String> matchedItems) {
        if (menu == null || menu.slots() == null) {
            return 0;
        }
        int open = 0;
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot == null || slot.playerInventorySlot()) {
                continue;
            }
            String slotId = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
            if (slotId.isEmpty() || slot.count() <= 0) {
                open++;
            } else if (matchedItems != null && matchedItems.contains(slotId) && slot.count() < Math.max(1, slot.maxStackSize())) {
                open++;
            }
        }
        return open;
    }

    public static Set<String> findMatchingOrderItems(OrderMenuSnapshot menu, Set<String> configuredItems) {
        if (menu == null || menu.slots() == null || configuredItems == null || configuredItems.isEmpty()) {
            return Set.of();
        }
        Set<String> matched = new LinkedHashSet<>();
        for (OrderSlotSnapshot slot : menu.slots()) {
            if (slot == null || slot.playerInventorySlot() || slot.count() <= 0) {
                continue;
            }
            String resolved = resolveMatchedItemId(slot, configuredItems);
            if (resolved != null) {
                matched.add(resolved);
            }
        }
        return Set.copyOf(matched);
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
