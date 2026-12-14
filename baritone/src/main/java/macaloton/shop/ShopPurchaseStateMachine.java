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

package macaloton.shop;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure deterministic state machine for /shop container navigation, verification, and spend-cap enforcement.
 */
public final class ShopPurchaseStateMachine {

    public enum State {
        IDLE,
        OPENING_SHOP,
        NAVIGATING_CATEGORY,
        SELECTING_ITEM,
        CONFIRMING_PURCHASE,
        CLOSING,
        DONE,
        ABORTED
    }

    public record ContainerSlotSnapshot(
            int slotIndex,
            String itemId,
            String displayName,
            List<String> loreLines,
            int stackCount
    ) {
    }

    public record ContainerMenuSnapshot(
            String title,
            List<ContainerSlotSnapshot> slots
    ) {
    }

    public record ShopSafetySnapshot(
            boolean automationEnabled,
            boolean shopEnabled,
            boolean killSwitchTriggered,
            boolean survivalTriggered,
            boolean breathTriggered,
            boolean inFluid,
            boolean takingDamage,
            boolean hostileNearby
    ) {
        public boolean isSafeAndArmed() {
            return automationEnabled
                    && shopEnabled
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
            boolean sendShopCommand,
            Integer clickSlotIndex,
            boolean closeContainer,
            String statusReason
    ) {
    }

    private static final Pattern FORMATTING_CODE = Pattern.compile("\u00A7.");
    private static final Pattern PRICE_PATTERN = Pattern.compile("(?:price|cost|\\$)\\s*:?\\s*([0-9][0-9,]*)", Pattern.CASE_INSENSITIVE);

    private final Map<String, Integer> itemPurchasesThisRun = new HashMap<>();
    private long sessionSpendTotal = 0L;

    private State state = State.IDLE;
    private String targetItemId;
    private List<ShopCatalogConfig.ClickStep> activePath = List.of();
    private int stepIndex = 0;
    private int ticksInStep = 0;
    private int cooldownTicksRemaining = 0;
    private boolean dryRun = false;
    private boolean commandSent = false;
    private int initialTargetCount = 0;
    private long pendingPurchasePrice = 0L;
    private String lastOutcomeReason = "";

    public State getState() {
        return state;
    }

    public long getSessionSpendTotal() {
        return sessionSpendTotal;
    }

    public int getPurchasesForItem(String itemId) {
        if (itemId == null) {
            return 0;
        }
        return this.itemPurchasesThisRun.getOrDefault(itemId.trim().toLowerCase(Locale.ROOT), 0);
    }

    public String getLastOutcomeReason() {
        return lastOutcomeReason;
    }

    public boolean isBusy() {
        return state != State.IDLE && state != State.DONE && state != State.ABORTED;
    }

    public String startPurchase(
            String rawItemId,
            ShopCatalogConfig catalog,
            ShopSafetySnapshot safety,
            int currentInventoryCount,
            boolean dryRunOverride
    ) {
        if (safety == null || !safety.isSafeAndArmed()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Shop blocked: automation/shop disabled or unsafe";
            return this.lastOutcomeReason;
        }
        if (catalog == null || rawItemId == null || rawItemId.isBlank()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Invalid shop item request";
            return this.lastOutcomeReason;
        }
        String normId = rawItemId.trim().toLowerCase(Locale.ROOT);
        if (!catalog.isItemAllowed(normId)) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Item '" + normId + "' is not on shop allowlist";
            return this.lastOutcomeReason;
        }
        List<ShopCatalogConfig.ClickStep> path = catalog.getClickPath(normId);
        if (path.isEmpty()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "No click path configured for '" + normId + "'";
            return this.lastOutcomeReason;
        }
        int purchasedCount = getPurchasesForItem(normId);
        if (purchasedCount >= catalog.getMaxPurchasesPerItemPerRun()) {
            this.state = State.ABORTED;
            this.lastOutcomeReason = "Purchase cap reached for '" + normId + "'";
            return this.lastOutcomeReason;
        }

        this.targetItemId = normId;
        this.activePath = List.copyOf(path);
        this.stepIndex = 0;
        this.ticksInStep = 0;
        this.cooldownTicksRemaining = 0;
        this.dryRun = dryRunOverride || catalog.isDryRun();
        this.commandSent = false;
        this.initialTargetCount = Math.max(0, currentInventoryCount);
        this.pendingPurchasePrice = 0L;
        this.state = State.OPENING_SHOP;
        this.lastOutcomeReason = "";
        return null;
    }

    public void abort(String reason) {
        this.state = State.ABORTED;
        this.lastOutcomeReason = reason == null ? "Aborted" : reason;
    }

    public TickAction tick(
            ShopCatalogConfig catalog,
            ShopSafetySnapshot safety,
            ContainerMenuSnapshot openMenu,
            int currentInventoryCount
    ) {
        if (!isBusy()) {
            return new TickAction(this.state, false, null, false, this.lastOutcomeReason);
        }
        if (safety == null || !safety.isSafeAndArmed()) {
            abort("Safety or arming guard interrupted shop");
            return new TickAction(this.state, false, null, openMenu != null, this.lastOutcomeReason);
        }

        int timeoutTicks = catalog == null ? 60 : catalog.getStepTimeoutTicks();
        this.ticksInStep++;
        if (this.ticksInStep > timeoutTicks) {
            abort("Timed out in " + this.state.name());
            return new TickAction(this.state, false, null, openMenu != null, this.lastOutcomeReason);
        }

        return switch (this.state) {
            case OPENING_SHOP -> handleOpeningShop(openMenu);
            case NAVIGATING_CATEGORY, SELECTING_ITEM -> handleStepNavigation(catalog, openMenu);
            case CONFIRMING_PURCHASE -> handleConfirmingPurchase(currentInventoryCount);
            case CLOSING -> handleClosing(openMenu);
            default -> new TickAction(this.state, false, null, false, this.lastOutcomeReason);
        };
    }

    private TickAction handleOpeningShop(ContainerMenuSnapshot openMenu) {
        if (!this.commandSent) {
            this.commandSent = true;
            return new TickAction(this.state, true, null, false, "Sending /shop");
        }
        if (openMenu != null) {
            this.ticksInStep = 0;
            this.state = this.activePath.size() > 1 ? State.NAVIGATING_CATEGORY : State.SELECTING_ITEM;
            return new TickAction(this.state, false, null, false, "Shop opened: " + stripFormatting(openMenu.title()));
        }
        return new TickAction(this.state, false, null, false, "Waiting for /shop container");
    }

    private TickAction handleStepNavigation(ShopCatalogConfig catalog, ContainerMenuSnapshot openMenu) {
        if (openMenu == null) {
            return new TickAction(this.state, false, null, false, "Waiting for container screen");
        }
        if (this.stepIndex >= this.activePath.size()) {
            this.state = State.CONFIRMING_PURCHASE;
            this.ticksInStep = 0;
            return new TickAction(this.state, false, null, false, "Confirming purchase");
        }
        if (this.cooldownTicksRemaining > 0) {
            this.cooldownTicksRemaining--;
            return new TickAction(this.state, false, null, false, "Click cooldown");
        }

        ShopCatalogConfig.ClickStep step = this.activePath.get(this.stepIndex);
        if (!titleMatches(openMenu.title(), step.getExpectedTitle())) {
            // Wait until timeout for screen transition if we are still on the previous menu; abort only if clearly wrong
            return new TickAction(this.state, false, null, false,
                    "Waiting for title '" + step.getExpectedTitle() + "' (saw '" + stripFormatting(openMenu.title()) + "')");
        }

        ContainerSlotSnapshot slot = resolveMatchingSlot(openMenu, step);
        if (slot == null) {
            abort("Layout mismatch on '" + step.getExpectedTitle() + "' slot " + step.getSlotIndex());
            return new TickAction(this.state, false, null, true, this.lastOutcomeReason);
        }

        boolean isFinalBuyClick = this.stepIndex == this.activePath.size() - 1;
        if (isFinalBuyClick) {
            OptionalLong parsedPrice = parsePriceFromLore(slot.loreLines());
            long price = parsedPrice.orElse(0L);
            long maxSpend = catalog == null ? Long.MAX_VALUE : catalog.getMaxSpendPerRun();
            if (price > 0 && this.sessionSpendTotal + price > maxSpend) {
                abort("Insufficient budget: spend cap " + maxSpend + " reached (price=" + price + ")");
                return new TickAction(this.state, false, null, true, this.lastOutcomeReason);
            }
            if (this.dryRun) {
                this.lastOutcomeReason = "Dry-run verified path to " + this.targetItemId + " at slot " + slot.slotIndex();
                this.state = State.CLOSING;
                this.ticksInStep = 0;
                return new TickAction(this.state, false, null, true, this.lastOutcomeReason);
            }
            this.pendingPurchasePrice = price;
        }

        this.cooldownTicksRemaining = catalog == null ? 5 : catalog.getClickCooldownTicks();
        this.stepIndex++;
        this.ticksInStep = 0;
        if (this.stepIndex >= this.activePath.size()) {
            this.state = State.CONFIRMING_PURCHASE;
        } else {
            this.state = this.stepIndex == this.activePath.size() - 1 ? State.SELECTING_ITEM : State.NAVIGATING_CATEGORY;
        }
        return new TickAction(this.state, false, slot.slotIndex(), false, "Clicking slot " + slot.slotIndex());
    }

    private TickAction handleConfirmingPurchase(int currentInventoryCount) {
        if (currentInventoryCount > this.initialTargetCount) {
            this.sessionSpendTotal += this.pendingPurchasePrice;
            this.itemPurchasesThisRun.merge(this.targetItemId, 1, Integer::sum);
            this.lastOutcomeReason = "Purchased " + this.targetItemId + " (spend=" + this.pendingPurchasePrice + ")";
            this.state = State.CLOSING;
            this.ticksInStep = 0;
            return new TickAction(this.state, false, null, true, this.lastOutcomeReason);
        }
        return new TickAction(this.state, false, null, false, "Verifying inventory delta");
    }

    private TickAction handleClosing(ContainerMenuSnapshot openMenu) {
        if (openMenu == null) {
            this.state = State.DONE;
            return new TickAction(this.state, false, null, false, this.lastOutcomeReason);
        }
        return new TickAction(this.state, false, null, true, "Closing shop container");
    }

    public static ContainerSlotSnapshot resolveMatchingSlot(
            ContainerMenuSnapshot menu,
            ShopCatalogConfig.ClickStep step
    ) {
        if (menu == null || menu.slots() == null || step == null) {
            return null;
        }
        int idx = step.getSlotIndex();
        if (idx >= 0 && idx < menu.slots().size()) {
            ContainerSlotSnapshot direct = menu.slots().get(idx);
            if (slotMatchesStep(direct, step)) {
                return direct;
            }
        }
        for (ContainerSlotSnapshot candidate : menu.slots()) {
            if (slotMatchesStep(candidate, step)) {
                return candidate;
            }
        }
        return null;
    }

    public static boolean slotMatchesStep(ContainerSlotSnapshot slot, ShopCatalogConfig.ClickStep step) {
        if (slot == null || step == null) {
            return false;
        }
        String expectedId = step.getExpectedItemId().trim().toLowerCase(Locale.ROOT);
        String expectedName = stripFormatting(step.getExpectedDisplayName()).trim().toLowerCase(Locale.ROOT);

        if (!expectedId.isEmpty()) {
            String actualId = slot.itemId() == null ? "" : slot.itemId().trim().toLowerCase(Locale.ROOT);
            if (actualId.equals(expectedId)) {
                return true;
            }
        }
        if (!expectedName.isEmpty()) {
            String actualName = stripFormatting(slot.displayName()).trim().toLowerCase(Locale.ROOT);
            if (actualName.contains(expectedName)) {
                return true;
            }
        }
        return expectedId.isEmpty() && expectedName.isEmpty() && slot.stackCount() > 0;
    }

    public static boolean titleMatches(String actualTitle, String expectedTitle) {
        String normActual = stripFormatting(actualTitle).trim().toLowerCase(Locale.ROOT);
        String normExpected = stripFormatting(expectedTitle).trim().toLowerCase(Locale.ROOT);
        if (normExpected.isEmpty()) {
            return !normActual.isEmpty();
        }
        return normActual.contains(normExpected);
    }

    public static OptionalLong parsePriceFromLore(List<String> loreLines) {
        if (loreLines == null || loreLines.isEmpty()) {
            return OptionalLong.empty();
        }
        for (String line : loreLines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            String clean = stripFormatting(line);
            Matcher matcher = PRICE_PATTERN.matcher(clean);
            if (matcher.find()) {
                String digits = matcher.group(1).replace(",", "");
                try {
                    return OptionalLong.of(Long.parseLong(digits));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return OptionalLong.empty();
    }

    public static String stripFormatting(String raw) {
        if (raw == null) {
            return "";
        }
        return FORMATTING_CODE.matcher(raw).replaceAll("");
    }
}
