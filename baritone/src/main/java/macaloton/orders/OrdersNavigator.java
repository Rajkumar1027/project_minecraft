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

import macaloton.Macaloton;
import macaloton.MacalotonRuntime;
import macaloton.config.MacalotonConfig;
import macaloton.process.BreathRecoveryProcess;
import macaloton.process.BreathStateMachine;
import macaloton.state.MacalotonStateSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Runtime /orders container navigator wired to {@link MacalotonRuntime}, {@link MacalotonConfig}, and M3 state snapshots.
 */
public final class OrdersNavigator {

    private static final double SAFE_HOSTILE_RADIUS = 12.0;
    private static final int RETRY_COOLDOWN_TICKS = 100;

    private final OrdersDepositStateMachine stateMachine = new OrdersDepositStateMachine();
    private long tickCounter = 0L;
    private long cooldownUntilTick = 0L;
    private int lastTickHurtTime = 0;

    public OrdersDepositStateMachine.State getState() {
        return this.stateMachine.getState();
    }

    public boolean isActive() {
        return this.stateMachine.isBusy();
    }

    public long getTotalStacksDepositedSession() {
        return this.stateMachine.getTotalStacksDepositedSession();
    }

    public String getLastOutcomeReason() {
        return this.stateMachine.getLastOutcomeReason();
    }

    public boolean shouldTriggerAutomatically(
            Minecraft mc,
            Macaloton macaloton,
            MacalotonRuntime runtime,
            boolean gatheringActive
    ) {
        if (this.stateMachine.isBusy()) {
            return true;
        }
        if (!gatheringActive || this.tickCounter < this.cooldownUntilTick) {
            return false;
        }
        MacalotonConfig cfg = runtime.getConfigManager().getConfig();
        if (cfg == null || !cfg.isOrdersEffective()) {
            return false;
        }
        MacalotonStateSnapshot snapshot = runtime.captureStateSnapshot();
        if (!OrdersDepositStateMachine.isFullnessTriggered(snapshot.inventory(), cfg)) {
            return false;
        }
        String err = requestDeposit(mc, macaloton, runtime);
        return err == null;
    }

    public String requestDeposit(Minecraft mc, Macaloton macaloton, MacalotonRuntime runtime) {
        MacalotonConfig cfg = runtime.getConfigManager().getConfig();
        MacalotonStateSnapshot snapshot = runtime.captureStateSnapshot();
        OrdersDepositStateMachine.OrdersSafetySnapshot safety = captureSafetySnapshot(mc, macaloton, runtime);
        String err = this.stateMachine.startDeposit(cfg, snapshot.inventory(), safety);
        if (err == null) {
            runtime.getStateEventHistory().record(
                    "orders",
                    "start",
                    this.stateMachine.getActiveTargetPlayer(),
                    0.0
            );
        } else {
            this.cooldownUntilTick = this.tickCounter + RETRY_COOLDOWN_TICKS;
            runtime.getStateEventHistory().record("orders", "rejected", err, 0.0);
        }
        return err;
    }

    public void abortOnKillSwitch(Minecraft mc) {
        if (this.stateMachine.isBusy()) {
            this.stateMachine.abort("Kill switch triggered");
        }
        closeOpenContainer(mc);
    }

    public void tick(Minecraft mc, Macaloton macaloton, MacalotonRuntime runtime) {
        this.tickCounter++;
        if (!this.stateMachine.isBusy()) {
            return;
        }
        if (mc == null || mc.player == null || mc.level == null) {
            this.stateMachine.abort("Player or level missing");
            return;
        }

        OrdersDepositStateMachine.OrdersSafetySnapshot safety = captureSafetySnapshot(mc, macaloton, runtime);
        OrdersDepositStateMachine.OrderMenuSnapshot menuSnapshot = captureOpenMenu(mc);

        OrdersDepositStateMachine.TickAction action = this.stateMachine.tick(
                safety,
                menuSnapshot,
                OrdersDepositStateMachine.DEFAULT_STEP_TIMEOUT_TICKS,
                OrdersDepositStateMachine.DEFAULT_CLICK_COOLDOWN_TICKS,
                OrdersDepositStateMachine.DEFAULT_MAX_STACKS_PER_RUN
        );

        if (action.sendOrdersCommand() != null && mc.player.connection != null) {
            String cmd = action.sendOrdersCommand().startsWith("/")
                    ? action.sendOrdersCommand().substring(1)
                    : action.sendOrdersCommand();
            mc.player.connection.sendCommand(cmd);
        }
        if (action.clickSlotIndex() != null
                && action.clickType() != OrdersDepositStateMachine.ClickActionType.NONE
                && mc.gui != null
                && mc.gui.screen() instanceof AbstractContainerScreen<?> screen) {
            AbstractContainerMenu menu = screen.getMenu();
            ContainerInput inputType = action.clickType() == OrdersDepositStateMachine.ClickActionType.PICKUP
                    ? ContainerInput.PICKUP
                    : ContainerInput.QUICK_MOVE;
            macaloton.getPlayerContext().playerController().windowClick(
                    menu.containerId,
                    action.clickSlotIndex(),
                    0,
                    inputType,
                    mc.player
            );
        }
        if (action.closeContainer()) {
            closeOpenContainer(mc);
        }

        if (action.state() == OrdersDepositStateMachine.State.RESUMING
                || action.state() == OrdersDepositStateMachine.State.ABORTED) {
            this.cooldownUntilTick = this.tickCounter + RETRY_COOLDOWN_TICKS;
            boolean ok = action.state() == OrdersDepositStateMachine.State.RESUMING;
            runtime.getStateEventHistory().record(
                    "orders",
                    ok ? "completed" : "aborted",
                    action.statusReason(),
                    ok ? this.stateMachine.getStacksTransferredThisRun() : -0.5
            );
            this.stateMachine.resetToIdle();
        }
    }

    private OrdersDepositStateMachine.OrdersSafetySnapshot captureSafetySnapshot(
            Minecraft mc,
            Macaloton macaloton,
            MacalotonRuntime runtime
    ) {
        MacalotonConfig cfg = runtime.getConfigManager().getConfig();
        boolean automationEnabled = cfg != null && cfg.isAutomationEnabled();
        boolean ordersEnabled = cfg != null && cfg.getOrders().isEnabled();
        LocalPlayer player = mc != null ? mc.player : null;
        if (player == null || mc.level == null) {
            return new OrdersDepositStateMachine.OrdersSafetySnapshot(
                    automationEnabled, ordersEnabled, false, false, false, false, false, false
            );
        }

        boolean inFluid = player.isInWater() || player.isInLava();
        boolean takingDamage = player.hurtTime > 0 && player.hurtTime != this.lastTickHurtTime;
        this.lastTickHurtTime = player.hurtTime;

        boolean hostileNearby = !mc.level.getEntitiesOfClass(
                Monster.class,
                new AABB(
                        player.getX() - SAFE_HOSTILE_RADIUS, player.getY() - SAFE_HOSTILE_RADIUS, player.getZ() - SAFE_HOSTILE_RADIUS,
                        player.getX() + SAFE_HOSTILE_RADIUS, player.getY() + SAFE_HOSTILE_RADIUS, player.getZ() + SAFE_HOSTILE_RADIUS
                )
        ).isEmpty();

        boolean breathTriggered = macaloton.getPathingControlManager().mostRecentInControl()
                .map(p -> p instanceof BreathRecoveryProcess)
                .orElse(false)
                || (player.isUnderWater() && player.getAirSupply() <= BreathStateMachine.computeEffectiveReserve(
                        player.getMaxAirSupply(), 100));

        return new OrdersDepositStateMachine.OrdersSafetySnapshot(
                automationEnabled,
                ordersEnabled,
                false,
                false,
                breathTriggered,
                inFluid,
                takingDamage,
                hostileNearby
        );
    }

    private static OrdersDepositStateMachine.OrderMenuSnapshot captureOpenMenu(Minecraft mc) {
        if (mc == null || mc.player == null || mc.gui == null
                || !(mc.gui.screen() instanceof AbstractContainerScreen<?> containerScreen)) {
            return null;
        }
        AbstractContainerMenu menu = containerScreen.getMenu();
        String title = containerScreen.getTitle().getString();
        List<OrdersDepositStateMachine.OrderSlotSnapshot> slots = new ArrayList<>(menu.slots.size());
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            boolean playerInv = slot.container == mc.player.getInventory();
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) {
                slots.add(new OrdersDepositStateMachine.OrderSlotSnapshot(i, playerInv, "", "", Collections.emptyList(), 0, 64));
                continue;
            }
            Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String id = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
            String name = stack.getHoverName().getString();
            List<String> loreLines = new ArrayList<>();
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component line : lore.lines()) {
                    loreLines.add(line.getString());
                }
            }
            slots.add(new OrdersDepositStateMachine.OrderSlotSnapshot(
                    i,
                    playerInv,
                    id,
                    name,
                    loreLines,
                    stack.getCount(),
                    stack.getMaxStackSize()
            ));
        }
        return new OrdersDepositStateMachine.OrderMenuSnapshot(menu.containerId, title, slots);
    }

    private static void closeOpenContainer(Minecraft mc) {
        if (mc == null) {
            return;
        }
        if (mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?> screen) {
            screen.onClose();
        }
        LocalPlayer player = mc.player;
        if (player != null && player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
        if (mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?>) {
            mc.gui.setScreen(null);
        }
        if (mc.mouseHandler != null) {
            mc.mouseHandler.grabMouse();
        }
    }
}
