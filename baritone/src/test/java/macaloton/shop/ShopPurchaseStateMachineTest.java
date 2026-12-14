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

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ShopPurchaseStateMachineTest {

    private static ShopPurchaseStateMachine.ShopSafetySnapshot armedSafe() {
        return new ShopPurchaseStateMachine.ShopSafetySnapshot(true, true, false, false, false, false, false, false);
    }

    private static ShopPurchaseStateMachine.ContainerMenuSnapshot rootShopMenu() {
        return new ShopPurchaseStateMachine.ContainerMenuSnapshot(
                "\u00A78Shop",
                List.of(
                        new ShopPurchaseStateMachine.ContainerSlotSnapshot(13, "minecraft:totem_of_undying", "Gear Shop", List.of(), 1),
                        new ShopPurchaseStateMachine.ContainerSlotSnapshot(14, "minecraft:cooked_beef", "Food Shop", List.of(), 1)
                )
        );
    }

    private static ShopPurchaseStateMachine.ContainerMenuSnapshot gearShopMenu(String priceLore) {
        return new ShopPurchaseStateMachine.ContainerMenuSnapshot(
                "Gear Shop",
                List.of(
                        new ShopPurchaseStateMachine.ContainerSlotSnapshot(
                                13, "minecraft:totem_of_undying", "Totem of Undying", List.of(priceLore), 1),
                        new ShopPurchaseStateMachine.ContainerSlotSnapshot(
                                15, "minecraft:golden_apple", "Golden Apple", List.of(priceLore), 1),
                        new ShopPurchaseStateMachine.ContainerSlotSnapshot(
                                16, "minecraft:experience_bottle", "Bottle o' Enchanting", List.of(priceLore), 1)
                )
        );
    }

    @Test
    public void blocksShopWhenAutomationOrShopDisabledOrItemDisallowed() {
        ShopCatalogConfig catalog = ShopCatalogConfig.createDefault();
        ShopPurchaseStateMachine sm = new ShopPurchaseStateMachine();

        // Disabled automationEnabled -> blocked
        String err1 = sm.startPurchase(
                "minecraft:golden_apple",
                catalog,
                new ShopPurchaseStateMachine.ShopSafetySnapshot(false, true, false, false, false, false, false, false),
                0,
                false
        );
        assertNotNull(err1);
        assertEquals(ShopPurchaseStateMachine.State.ABORTED, sm.getState());

        // Disabled shop.enabled -> blocked
        String err2 = sm.startPurchase(
                "minecraft:golden_apple",
                catalog,
                new ShopPurchaseStateMachine.ShopSafetySnapshot(true, false, false, false, false, false, false, false),
                0,
                false
        );
        assertNotNull(err2);
        assertEquals(ShopPurchaseStateMachine.State.ABORTED, sm.getState());

        // Disallowed item (e.g. Shard Pickaxe) -> blocked
        String err3 = sm.startPurchase("minecraft:netherite_pickaxe", catalog, armedSafe(), 0, false);
        assertNotNull(err3);
        assertTrue(err3.contains("allowlist"));
    }

    @Test
    public void executesFullMenuNavigationPurchaseAndTracksLiveSpend() {
        ShopCatalogConfig catalog = ShopCatalogConfig.createDefault();
        catalog.setClickCooldownTicks(1);
        ShopPurchaseStateMachine sm = new ShopPurchaseStateMachine();

        assertNull(sm.startPurchase("minecraft:totem_of_undying", catalog, armedSafe(), 1, false));
        assertEquals(ShopPurchaseStateMachine.State.OPENING_SHOP, sm.getState());

        // Tick 1: sends /shop
        ShopPurchaseStateMachine.TickAction t1 = sm.tick(catalog, armedSafe(), null, 1);
        assertTrue(t1.sendShopCommand());

        // Tick 2: root shop opens
        ShopPurchaseStateMachine.TickAction t2 = sm.tick(catalog, armedSafe(), rootShopMenu(), 1);
        assertEquals(ShopPurchaseStateMachine.State.NAVIGATING_CATEGORY, t2.state());

        // Tick 3: clicks Gear Shop slot 13
        ShopPurchaseStateMachine.TickAction t3 = sm.tick(catalog, armedSafe(), rootShopMenu(), 1);
        assertEquals(Integer.valueOf(13), t3.clickSlotIndex());
        assertEquals(ShopPurchaseStateMachine.State.SELECTING_ITEM, t3.state());

        // Tick 4: cooldown tick
        sm.tick(catalog, armedSafe(), gearShopMenu("Price: $2,500"), 1);

        // Tick 5: clicks Totem slot 13 in Gear Shop
        ShopPurchaseStateMachine.TickAction t5 = sm.tick(catalog, armedSafe(), gearShopMenu("Price: $2,500"), 1);
        assertEquals(Integer.valueOf(13), t5.clickSlotIndex());
        assertEquals(ShopPurchaseStateMachine.State.CONFIRMING_PURCHASE, t5.state());

        // Tick 6: inventory count increases from 1 -> 2 -> CLOSING
        ShopPurchaseStateMachine.TickAction t6 = sm.tick(catalog, armedSafe(), gearShopMenu("Price: $2,500"), 2);
        assertEquals(ShopPurchaseStateMachine.State.CLOSING, t6.state());
        assertTrue(t6.closeContainer());
        assertEquals(2500L, sm.getSessionSpendTotal());
        assertEquals(1, sm.getPurchasesForItem("minecraft:totem_of_undying"));

        // Tick 7: screen closes -> DONE
        ShopPurchaseStateMachine.TickAction t7 = sm.tick(catalog, armedSafe(), null, 2);
        assertEquals(ShopPurchaseStateMachine.State.DONE, t7.state());
        assertFalse(sm.isBusy());
    }

    @Test
    public void enforcesSpendCapDryRunStepTimeoutAndSafetyAbort() {
        ShopCatalogConfig catalog = ShopCatalogConfig.createDefault();
        catalog.setClickCooldownTicks(1);
        catalog.setMaxSpendPerRun(1000L);
        catalog.setStepTimeoutTicks(10);

        // Spend cap enforcement
        ShopPurchaseStateMachine sm = new ShopPurchaseStateMachine();
        assertNull(sm.startPurchase("minecraft:golden_apple", catalog, armedSafe(), 0, false));
        sm.tick(catalog, armedSafe(), null, 0); // sends /shop
        sm.tick(catalog, armedSafe(), rootShopMenu(), 0); // opens root
        sm.tick(catalog, armedSafe(), rootShopMenu(), 0); // clicks Gear Shop
        sm.tick(catalog, armedSafe(), gearShopMenu("Cost: 1500"), 0); // cooldown
        ShopPurchaseStateMachine.TickAction capAbort = sm.tick(catalog, armedSafe(), gearShopMenu("Cost: 1500"), 0);
        assertEquals(ShopPurchaseStateMachine.State.ABORTED, capAbort.state());
        assertTrue(capAbort.closeContainer());
        assertEquals(0L, sm.getSessionSpendTotal());

        // Dry-run stops before final buy click and closes container
        catalog.setMaxSpendPerRun(50_000L);
        ShopPurchaseStateMachine drySm = new ShopPurchaseStateMachine();
        assertNull(drySm.startPurchase("minecraft:golden_apple", catalog, armedSafe(), 0, true));
        drySm.tick(catalog, armedSafe(), null, 0);
        drySm.tick(catalog, armedSafe(), rootShopMenu(), 0);
        drySm.tick(catalog, armedSafe(), rootShopMenu(), 0);
        drySm.tick(catalog, armedSafe(), gearShopMenu("Cost: 500"), 0);
        ShopPurchaseStateMachine.TickAction dryStop = drySm.tick(catalog, armedSafe(), gearShopMenu("Cost: 500"), 0);
        assertNull(dryStop.clickSlotIndex());
        assertTrue(dryStop.closeContainer());
        assertEquals(ShopPurchaseStateMachine.State.CLOSING, dryStop.state());
        assertEquals(0L, drySm.getSessionSpendTotal());

        // Safety / kill switch / hostile / breath interrupt immediately aborts & closes open menu
        ShopPurchaseStateMachine interruptSm = new ShopPurchaseStateMachine();
        assertNull(interruptSm.startPurchase("minecraft:golden_apple", catalog, armedSafe(), 0, false));
        interruptSm.tick(catalog, armedSafe(), null, 0);
        ShopPurchaseStateMachine.ShopSafetySnapshot hostileSafety =
                new ShopPurchaseStateMachine.ShopSafetySnapshot(true, true, false, false, false, false, false, true);
        ShopPurchaseStateMachine.TickAction aborted = interruptSm.tick(catalog, hostileSafety, rootShopMenu(), 0);
        assertEquals(ShopPurchaseStateMachine.State.ABORTED, aborted.state());
        assertTrue(aborted.closeContainer());

        // Step timeout aborts cleanly
        ShopPurchaseStateMachine timeoutSm = new ShopPurchaseStateMachine();
        assertNull(timeoutSm.startPurchase("minecraft:golden_apple", catalog, armedSafe(), 0, false));
        timeoutSm.tick(catalog, armedSafe(), null, 0);
        for (int i = 0; i < 11; i++) {
            timeoutSm.tick(catalog, armedSafe(), null, 0);
        }
        assertEquals(ShopPurchaseStateMachine.State.ABORTED, timeoutSm.getState());
        assertTrue(timeoutSm.getLastOutcomeReason().contains("Timed out"));
    }
}
