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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import macaloton.Macaloton;
import macaloton.MacalotonRuntime;
import macaloton.config.MacalotonConfig;
import macaloton.process.BreathRecoveryProcess;
import macaloton.process.BreathStateMachine;
import macaloton.state.MacalotonStateProvider;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Runtime /shop container navigator wired to {@link MacalotonRuntime}, {@link ShopCatalogConfig}, and M3 state snapshots.
 */
public final class ShopNavigator {

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path shopConfigFile;
    private final ShopPurchaseStateMachine stateMachine = new ShopPurchaseStateMachine();
    private ShopCatalogConfig catalogConfig = ShopCatalogConfig.createDefault();
    private String activeTargetItemId = "";
    private long lastTickHurtTime = 0L;

    public ShopNavigator(Path gameDir) {
        this.shopConfigFile = gameDir.resolve("config").resolve("macaloton").resolve("shop.json");
        loadOrCreateConfig();
    }

    public synchronized void loadOrCreateConfig() {
        try {
            if (!Files.exists(this.shopConfigFile)) {
                Files.createDirectories(this.shopConfigFile.getParent());
                this.catalogConfig = ShopCatalogConfig.createDefault();
                Files.writeString(this.shopConfigFile, GSON.toJson(this.catalogConfig) + "\n", StandardCharsets.UTF_8);
                return;
            }
            String raw = Files.readString(this.shopConfigFile, StandardCharsets.UTF_8);
            ShopCatalogConfig parsed = GSON.fromJson(raw, ShopCatalogConfig.class);
            this.catalogConfig = parsed != null ? parsed : ShopCatalogConfig.createDefault();
        } catch (Exception e) {
            LOGGER.warn("Failed to load config/macaloton/shop.json ({}); using defaults", e.getClass().getSimpleName());
            this.catalogConfig = ShopCatalogConfig.createDefault();
        }
    }

    public ShopCatalogConfig getCatalogConfig() {
        return catalogConfig;
    }

    public ShopPurchaseStateMachine.State getState() {
        return this.stateMachine.getState();
    }

    public boolean isActive() {
        return this.stateMachine.isBusy();
    }

    public long getSessionSpendTotal() {
        return this.stateMachine.getSessionSpendTotal();
    }

    public String getLastOutcomeReason() {
        return this.stateMachine.getLastOutcomeReason();
    }

    public String requestPurchase(Minecraft mc, Macaloton macaloton, MacalotonRuntime runtime, String itemId, boolean dryRun) {
        String normId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        MacalotonStateSnapshot stateSnapshot = runtime.captureStateSnapshot();
        int currentCount = stateSnapshot.inventory().itemCounts().getOrDefault(normId, 0);
        ShopPurchaseStateMachine.ShopSafetySnapshot safety = captureSafetySnapshot(mc, macaloton, runtime);
        String err = this.stateMachine.startPurchase(normId, this.catalogConfig, safety, currentCount, dryRun);
        if (err == null) {
            this.activeTargetItemId = normId;
            runtime.getStateEventHistory().record("shop", dryRun ? "dryrun_start" : "purchase_start", normId, 0.0);
        } else {
            runtime.getStateEventHistory().record("shop", "rejected", err, 0.0);
        }
        return err;
    }

    public void abortOnKillSwitch(Minecraft mc) {
        if (this.stateMachine.isBusy()) {
            this.stateMachine.abort("Kill switch triggered");
        }
        closeOpenShopContainer(mc);
    }

    public void tick(Minecraft mc, Macaloton macaloton, MacalotonRuntime runtime) {
        if (!this.stateMachine.isBusy()) {
            return;
        }
        if (mc == null || mc.player == null || mc.level == null) {
            this.stateMachine.abort("Player or level missing");
            return;
        }
        ShopPurchaseStateMachine.ShopSafetySnapshot safety = captureSafetySnapshot(mc, macaloton, runtime);
        ShopPurchaseStateMachine.ContainerMenuSnapshot menuSnapshot = captureOpenMenu(mc);
        int targetCount = countTargetItem(mc.player, this.activeTargetItemId);

        ShopPurchaseStateMachine.TickAction action = this.stateMachine.tick(
                this.catalogConfig,
                safety,
                menuSnapshot,
                targetCount
        );

        if (action.sendShopCommand() && mc.player.connection != null) {
            mc.player.connection.sendCommand("shop");
        }
        if (action.clickSlotIndex() != null && mc.gui != null && mc.gui.screen() instanceof AbstractContainerScreen<?> screen) {
            AbstractContainerMenu menu = screen.getMenu();
            macaloton.getPlayerContext().playerController().windowClick(
                    menu.containerId,
                    action.clickSlotIndex(),
                    0,
                    ContainerInput.PICKUP,
                    mc.player
            );
        }
        if (action.closeContainer()) {
            closeOpenShopContainer(mc);
        }
        if (action.state() == ShopPurchaseStateMachine.State.DONE || action.state() == ShopPurchaseStateMachine.State.ABORTED) {
            runtime.getStateEventHistory().record(
                    "shop",
                    action.state() == ShopPurchaseStateMachine.State.DONE ? "completed" : "aborted",
                    action.statusReason(),
                    action.state() == ShopPurchaseStateMachine.State.DONE ? 1.0 : -0.5
            );
        }
    }

    private static int countTargetItem(LocalPlayer player, String itemId) {
        if (player == null || itemId == null || itemId.isBlank()) {
            return 0;
        }
        MacalotonStateSnapshot.InventorySummary inv = MacalotonStateProvider.captureInventorySummary(player);
        return inv.itemCounts().getOrDefault(itemId, 0);
    }

    private ShopPurchaseStateMachine.ShopSafetySnapshot captureSafetySnapshot(
            Minecraft mc,
            Macaloton macaloton,
            MacalotonRuntime runtime
    ) {
        MacalotonConfig cfg = runtime.getConfigManager().getConfig();
        boolean automationEnabled = cfg != null && cfg.isAutomationEnabled();
        boolean shopEnabled = cfg != null && cfg.getShop().isEnabled();
        LocalPlayer player = mc != null ? mc.player : null;
        if (player == null || mc.level == null) {
            return new ShopPurchaseStateMachine.ShopSafetySnapshot(
                    automationEnabled, shopEnabled, false, false, false, false, false, false
            );
        }

        boolean inFluid = player.isInWater() || player.isInLava();
        boolean takingDamage = player.hurtTime > 0 && player.hurtTime != this.lastTickHurtTime;
        this.lastTickHurtTime = player.hurtTime;

        double radius = this.catalogConfig.getSafeHostileRadius();
        boolean hostileNearby = radius > 0.0 && !mc.level.getEntitiesOfClass(
                Monster.class,
                new AABB(
                        player.getX() - radius, player.getY() - radius, player.getZ() - radius,
                        player.getX() + radius, player.getY() + radius, player.getZ() + radius
                )
        ).isEmpty();

        boolean breathTriggered = macaloton.getPathingControlManager().mostRecentInControl()
                .map(p -> p instanceof BreathRecoveryProcess)
                .orElse(false)
                || (player.isUnderWater() && player.getAirSupply() <= BreathStateMachine.computeEffectiveReserve(
                        player.getMaxAirSupply(), 100));

        return new ShopPurchaseStateMachine.ShopSafetySnapshot(
                automationEnabled,
                shopEnabled,
                false,
                false,
                breathTriggered,
                inFluid,
                takingDamage,
                hostileNearby
        );
    }

    private static ShopPurchaseStateMachine.ContainerMenuSnapshot captureOpenMenu(Minecraft mc) {
        if (mc == null || mc.gui == null || !(mc.gui.screen() instanceof AbstractContainerScreen<?> containerScreen)) {
            return null;
        }
        AbstractContainerMenu menu = containerScreen.getMenu();
        String title = containerScreen.getTitle().getString();
        List<ShopPurchaseStateMachine.ContainerSlotSnapshot> slots = new ArrayList<>(menu.slots.size());
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) {
                slots.add(new ShopPurchaseStateMachine.ContainerSlotSnapshot(i, "", "", Collections.emptyList(), 0));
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
            slots.add(new ShopPurchaseStateMachine.ContainerSlotSnapshot(i, id, name, loreLines, stack.getCount()));
        }
        return new ShopPurchaseStateMachine.ContainerMenuSnapshot(title, slots);
    }

    private static void closeOpenShopContainer(Minecraft mc) {
        if (mc == null) {
            return;
        }
        LocalPlayer player = mc.player;
        if (player != null && player.containerMenu != player.inventoryMenu) {
            player.closeContainer();
        }
    }
}
