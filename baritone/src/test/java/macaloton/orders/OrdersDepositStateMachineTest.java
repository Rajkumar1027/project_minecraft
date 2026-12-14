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

        // Non-owner injected into targetPlayers -> strictly rejected at runtime
        cfg.getOrders().setTargetPlayers(List.of("OwnerA", "Stranger"));
        assertTrue(OrdersDepositStateMachine.validateRuntimeTargetPlayers(cfg).isEmpty());
        String err3 = sm.startDeposit(cfg, inv, armedSafe());
        assertNotNull(err3);
        assertTrue(err3.contains("non-owner"));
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
    public void executesOrderSlotMatchingQuickMoveDepositAndTaskResume() {
        OrdersDepositStateMachine sm = new OrdersDepositStateMachine();
        MacalotonConfig cfg = armedOrdersConfig();
        MacalotonStateSnapshot.InventorySummary inv = inventory(32, 36, Map.of("minecraft:oak_log", 64));

        assertNull(sm.startDeposit(cfg, inv, armedSafe()));
        assertEquals("OwnerA", sm.getActiveTargetPlayer());
        assertEquals(OrdersDepositStateMachine.State.OPENING_ORDERS, sm.getState());

        // Tick 1: sends /orders OwnerA
        OrdersDepositStateMachine.TickAction t1 = sm.tick(armedSafe(), null, 60, 1, 36);
        assertEquals("OwnerA", t1.sendOrdersTarget());

        OrdersDepositStateMachine.OrderMenuSnapshot menuWithLogs = new OrdersDepositStateMachine.OrderMenuSnapshot(
                "OwnerA's Orders",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(11, false, "minecraft:oak_log", "Oak Log", List.of("Order: 0/256"), 1, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(27, true, "minecraft:oak_log", "Oak Log", List.of(), 64, 64)
                )
        );

        // Tick 2: container opens -> MATCHING_ORDER_SLOTS
        OrdersDepositStateMachine.TickAction t2 = sm.tick(armedSafe(), menuWithLogs, 60, 1, 36);
        assertEquals(OrdersDepositStateMachine.State.MATCHING_ORDER_SLOTS, t2.state());

        // Tick 3: matches oak_log -> TRANSFERRING_ITEMS
        OrdersDepositStateMachine.TickAction t3 = sm.tick(armedSafe(), menuWithLogs, 60, 1, 36);
        assertEquals(OrdersDepositStateMachine.State.TRANSFERRING_ITEMS, t3.state());

        // Tick 4: issues QUICK_MOVE on player slot 27
        OrdersDepositStateMachine.TickAction t4 = sm.tick(armedSafe(), menuWithLogs, 60, 1, 36);
        assertEquals(Integer.valueOf(27), t4.quickMoveSlotIndex());
        assertEquals(1, sm.getStacksTransferredThisRun());
        assertEquals(1L, sm.getTotalStacksDepositedSession());

        // Tick 5: cooldown tick
        sm.tick(armedSafe(), menuWithLogs, 60, 1, 36);

        // Tick 6: player inventory slot now empty -> CLOSING
        OrdersDepositStateMachine.OrderMenuSnapshot menuAfterMove = new OrdersDepositStateMachine.OrderMenuSnapshot(
                "OwnerA's Orders",
                List.of(
                        new OrdersDepositStateMachine.OrderSlotSnapshot(11, false, "minecraft:oak_log", "Oak Log", List.of("Order: 64/256"), 1, 64),
                        new OrdersDepositStateMachine.OrderSlotSnapshot(27, true, "", "", List.of(), 0, 64)
                )
        );
        OrdersDepositStateMachine.TickAction t6 = sm.tick(armedSafe(), menuAfterMove, 60, 1, 36);
        assertEquals(OrdersDepositStateMachine.State.CLOSING, t6.state());
        assertTrue(t6.closeContainer());

        // Tick 7: screen closed -> RESUMING (hands back control to paused task)
        OrdersDepositStateMachine.TickAction t7 = sm.tick(armedSafe(), null, 60, 1, 36);
        assertEquals(OrdersDepositStateMachine.State.RESUMING, t7.state());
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
}
