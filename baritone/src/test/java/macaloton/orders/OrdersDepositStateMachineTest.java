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
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OrdersDepositStateMachineTest {

    private static OrdersDepositStateMachine.OrdersSafetySnapshot armedSafe() {
        return new OrdersDepositStateMachine.OrdersSafetySnapshot(true, true, false, false, false, false, false, false);
    }

    private static MacalotonConfig armedOrdersConfig() {
        MacalotonConfig cfg = MacalotonConfig.createDefault();
        cfg.setAutomationEnabled(true);
        cfg.setOwnerUsernames(List.of("OwnerA", "OwnerB"));
        cfg.getOrders().setEnabled(true);
        cfg.getOrders().setTargetPlayers(List.of("OwnerA", "OwnerB"));
        cfg.getOrders().setItems(List.of("minecraft:oak_log", "minecraft:cobblestone"));
        cfg.getOrders().setFullnessThreshold(0.8);
        return cfg;
    }

    private static MacalotonStateSnapshot.InventorySummary inventory(int occupied, int total, Map<String, Integer> counts) {
        return new MacalotonStateSnapshot.InventorySummary(
                total, occupied, total - occupied, 0, 0, List.of(), counts
        );
    }

    @Test
    public void enforcesGatingAndRuntimeOwnerAllowlistOnTargetPlayers() {
        OrdersDepositStateMachine sm = new OrdersDepositStateMachine();
        MacalotonConfig cfg = armedOrdersConfig();
        MacalotonStateSnapshot.InventorySummary inv = inventory(32, 36, Map.of("minecraft:oak_log", 64));

        // Disabled automationEnabled -> blocked
        String err1 = sm.startDeposit(
                cfg, inv,
                new OrdersDepositStateMachine.OrdersSafetySnapshot(false, true, false, false, false, false, false, false)
        );
        assertNotNull(err1);
        assertEquals(OrdersDepositStateMachine.State.ABORTED, sm.getState());

        // Disabled orders.enabled -> blocked
        String err2 = sm.startDeposit(
                cfg, inv,
                new OrdersDepositStateMachine.OrdersSafetySnapshot(true, false, false, false, false, false, false, false)
        );
        assertNotNull(err2);
        assertEquals(OrdersDepositStateMachine.State.ABORTED, sm.getState());

        // Non-owner valid buyer username (e.g. "jon") is accepted; only invalid usernames are rejected
        cfg.getOrders().setTargetPlayers(List.of("OwnerA", "jon"));
        assertEquals(List.of("OwnerA", "jon"), OrdersDepositStateMachine.validateRuntimeTargetPlayers(cfg));

        // Empty targetPlayers is allowed and dispatches global /orders
        cfg.getOrders().setTargetPlayers(List.of());
        assertNull(sm.startDeposit(cfg, inv, armedSafe()));
        assertEquals("", sm.getActiveTargetPlayer());

        // Invalid username only -> blocked
        cfg.getOrders().setTargetPlayers(List.of("Invalid Space!"));
        assertTrue(OrdersDepositStateMachine.validateRuntimeTargetPlayers(cfg).isEmpty());
        String err3 = sm.startDeposit(cfg, inv, armedSafe());
        assertNotNull(err3);
        assertTrue(err3.contains("invalid"));
    }

    @Test
    public void triggersOnlyWhenFullnessAndOrderItemsArePresent() {
        MacalotonConfig cfg = armedOrdersConfig();

        // Below threshold (20/36 = 0.55 < 0.8) -> false
        assertFalse(OrdersDepositStateMachine.isFullnessTriggered(
                inventory(20, 36, Map.of("minecraft:oak_log", 64)), cfg));

        // Above threshold (30/36 = 0.83 >= 0.8) but no matching order item -> false
        assertFalse(OrdersDepositStateMachine.isFullnessTriggered(
                inventory(30, 36, Map.of("minecraft:dirt", 64)), cfg));

        // Above threshold AND matching item present -> true
        assertTrue(OrdersDepositStateMachine.isFullnessTriggered(
                inventory(30, 36, Map.of("minecraft:oak_log", 64)), cfg));
    }

    @Test
    public void executesPriyoSmpTwoScreenOrderPickupAndDeliveryFlow() {
        OrdersDepositStateMachine sm = new OrdersDepositStateMachine();
        MacalotonConfig cfg = armedOrdersConfig();
        cfg.getOrders().setTargetPlayers(List.of("jon"));
        MacalotonStateSnapshot.InventorySummary inv = inventory(32, 36, Map.of("minecraft:oak_log", 64));

        assertNull(sm.startDeposit(cfg, inv, armedSafe()));
        assertEquals("jon", sm.getActiveTargetPlayer());
        assertEquals(OrdersDepositStateMachine.State.OPENING_ORDERS, sm.getState());

        // Tick 1: sends /orders jon
        OrdersDepositStateMachine.TickAction t1 = sm.tick(armedSafe(), null, 60, 0, 36);
        assertEquals("orders jon", t1.sendOrdersCommand());

        OrdersDepositStateMachine.OrderMenuSnapshot ordersListGui = new OrdersDepositStateMachine.OrderMenuSnapshot(
                10,
                "Orders - jon",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(11, false, "minecraft:oak_log", "Oak Log", List.of("Buyer: jon", "0/256"), 1, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(27, true, "minecraft:oak_log", "Oak Log", List.of(), 64, 64)
                )
        );

        // Tick 2: orders list opens -> HANDLING_ORDERS_LIST
        OrdersDepositStateMachine.TickAction t2 = sm.tick(armedSafe(), ordersListGui, 60, 0, 36);
        assertEquals(OrdersDepositStateMachine.State.HANDLING_ORDERS_LIST, t2.state());

        // Tick 3: selects order slot 11 with PICKUP -> WAIT_FOR_DELIVER_GUI
        OrdersDepositStateMachine.TickAction t3 = sm.tick(armedSafe(), ordersListGui, 60, 0, 36);
        assertEquals(OrdersDepositStateMachine.State.WAIT_FOR_DELIVER_GUI, t3.state());
        assertEquals(Integer.valueOf(11), t3.clickSlotIndex());
        assertEquals(OrdersDepositStateMachine.ClickActionType.PICKUP, t3.clickType());

        OrdersDepositStateMachine.OrderMenuSnapshot deliverGui = new OrdersDepositStateMachine.OrderMenuSnapshot(
                11,
                "Deliver Items",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(0, false, "", "", List.of(), 0, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(27, true, "minecraft:oak_log", "Oak Log", List.of(), 64, 64)
                )
        );

        // Tick 4: deliver GUI opens -> FILLING_DELIVERY_GUI
        OrdersDepositStateMachine.TickAction t4 = sm.tick(armedSafe(), deliverGui, 60, 0, 36);
        assertEquals(OrdersDepositStateMachine.State.FILLING_DELIVERY_GUI, t4.state());

        // Tick 5: 1st tick settle wait (DELIVER_SETTLE_TICKS = 2)
        sm.tick(armedSafe(), deliverGui, 60, 0, 36);

        // Tick 6: issues QUICK_MOVE on player slot 27
        OrdersDepositStateMachine.TickAction t6 = sm.tick(armedSafe(), deliverGui, 60, 0, 36);
        assertEquals(Integer.valueOf(27), t6.clickSlotIndex());
        assertEquals(OrdersDepositStateMachine.ClickActionType.QUICK_MOVE, t6.clickType());
        assertEquals(1, sm.getStacksTransferredThisRun());
        assertEquals(1L, sm.getTotalStacksDepositedSession());

        // Tick 7: player inventory slot now empty -> WAIT_AFTER_DELIVERY + closeContainer
        OrdersDepositStateMachine.OrderMenuSnapshot deliverAfterMove = new OrdersDepositStateMachine.OrderMenuSnapshot(
                11,
                "Deliver Items",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(0, false, "minecraft:oak_log", "Oak Log", List.of(), 64, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(27, true, "", "", List.of(), 0, 64)
                )
        );
        OrdersDepositStateMachine.TickAction t7 = sm.tick(armedSafe(), deliverAfterMove, 60, 0, 36);
        assertEquals(OrdersDepositStateMachine.State.WAIT_AFTER_DELIVERY, t7.state());
        assertTrue(t7.closeContainer());

        // Advance past AFTER_DELIVERY_REOPEN_TICKS (35) with screen null -> RESUMING
        OrdersDepositStateMachine.TickAction finalAction = null;
        for (int i = 0; i < 36; i++) {
            finalAction = sm.tick(armedSafe(), null, 60, 0, 36);
        }
        assertNotNull(finalAction);
        assertEquals(OrdersDepositStateMachine.State.RESUMING, finalAction.state());
        assertFalse(sm.isBusy());
    }

    @Test
    public void abortsCleanlyOnMissingOrderTimeoutAndSafetyInterrupt() {
        MacalotonConfig cfg = armedOrdersConfig();
        MacalotonStateSnapshot.InventorySummary inv = inventory(32, 36, Map.of("minecraft:oak_log", 64));

        // 1. Missing/non-matching order aborts & closes container
        OrdersDepositStateMachine noOrderSm = new OrdersDepositStateMachine();
        assertNull(noOrderSm.startDeposit(cfg, inv, armedSafe()));
        noOrderSm.tick(armedSafe(), null, 60, 1, 36);
        OrdersDepositStateMachine.OrderMenuSnapshot unrelatedMenu = new OrdersDepositStateMachine.OrderMenuSnapshot(
                "OwnerA's Orders",
                List.of(new OrdersDepositStateMachine.OrderSlotSnapshot(11, false, "minecraft:diamond", "Diamond", List.of("Order: 0/64"), 1, 64))
        );
        noOrderSm.tick(armedSafe(), unrelatedMenu, 60, 1, 36);
        OrdersDepositStateMachine.TickAction abortMissing = noOrderSm.tick(armedSafe(), unrelatedMenu, 60, 1, 36);
        assertEquals(OrdersDepositStateMachine.State.ABORTED, abortMissing.state());
        assertTrue(abortMissing.closeContainer());

        // 2. Step timeout aborts cleanly
        OrdersDepositStateMachine timeoutSm = new OrdersDepositStateMachine();
        assertNull(timeoutSm.startDeposit(cfg, inv, armedSafe()));
        for (int i = 0; i < 12; i++) {
            timeoutSm.tick(armedSafe(), null, 10, 1, 36);
        }
        assertEquals(OrdersDepositStateMachine.State.ABORTED, timeoutSm.getState());
        assertTrue(timeoutSm.getLastOutcomeReason().contains("Timed out"));

        // 3. Kill switch / safety / hostile mob interrupt aborts & closes open container
        OrdersDepositStateMachine safetySm = new OrdersDepositStateMachine();
        assertNull(safetySm.startDeposit(cfg, inv, armedSafe()));
        safetySm.tick(armedSafe(), null, 60, 1, 36);
        OrdersDepositStateMachine.TickAction interrupted = safetySm.tick(
                new OrdersDepositStateMachine.OrdersSafetySnapshot(true, true, true, false, false, false, false, false),
                unrelatedMenu, 60, 1, 36
        );
        assertEquals(OrdersDepositStateMachine.State.ABORTED, interrupted.state());
        assertTrue(interrupted.closeContainer());
    }

    @Test
    public void dryRunMatchesListingAndClosesWithoutTransfer() {
        MacalotonConfig cfg = armedOrdersConfig();
        MacalotonStateSnapshot.InventorySummary inv = inventory(32, 36, Map.of("minecraft:oak_log", 64));
        OrdersDepositStateMachine sm = new OrdersDepositStateMachine();

        assertNull(sm.startDeposit(cfg, inv, armedSafe(), true));
        assertTrue(sm.isDryRun());
        OrdersDepositStateMachine.TickAction t1 = sm.tick(armedSafe(), null, 60, 2, 36);
        assertEquals("orders OwnerA", t1.sendOrdersCommand());

        OrdersDepositStateMachine.OrderMenuSnapshot ordersList = new OrdersDepositStateMachine.OrderMenuSnapshot(
                20,
                "Orders",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(10, false, "minecraft:oak_log", "Oak Log", List.of("Buyer: OwnerA"), 1, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(54, true, "minecraft:oak_log", "Oak Log", List.of(), 64, 64)
                )
        );
        sm.tick(armedSafe(), ordersList, 60, 2, 36);
        OrdersDepositStateMachine.TickAction dryMatch = sm.tick(armedSafe(), ordersList, 60, 2, 36);
        assertEquals(OrdersDepositStateMachine.State.CLOSING, dryMatch.state());
        assertEquals(OrdersDepositStateMachine.ClickActionType.NONE, dryMatch.clickType());
        assertTrue(dryMatch.closeContainer());
        assertEquals(0, sm.getStacksTransferredThisRun());

        OrdersDepositStateMachine.TickAction done = sm.tick(armedSafe(), null, 60, 2, 36);
        assertEquals(OrdersDepositStateMachine.State.RESUMING, done.state());
    }

    @Test
    public void full36SlotTriggerAndSlashOrdersPrefixNormalization() {
        MacalotonConfig cfg = armedOrdersConfig();
        cfg.getOrders().setTargetPlayers(List.of("/orders SHIFT"));
        cfg.getOrders().setFullnessThreshold(1.0);
        assertEquals(List.of("SHIFT"), OrdersDepositStateMachine.validateRuntimeTargetPlayers(cfg));

        MacalotonStateSnapshot.InventorySummary almostFull = inventory(35, 36, Map.of("minecraft:oak_log", 64));
        assertFalse(OrdersDepositStateMachine.isFullnessTriggered(almostFull, cfg));

        MacalotonStateSnapshot.InventorySummary full36 = inventory(36, 36, Map.of("minecraft:oak_log", 64));
        assertTrue(OrdersDepositStateMachine.isFullnessTriggered(full36, cfg));
        assertEquals(1.0, OrdersDepositStateMachine.computeFillRatio(full36), 1e-6);
    }
}
