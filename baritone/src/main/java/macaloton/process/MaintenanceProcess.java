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

package macaloton.process;

import macaloton.Macaloton;
import macaloton.api.pathing.goals.GoalBlock;
import macaloton.api.process.IMacalotonProcess;
import macaloton.api.process.PathingCommand;
import macaloton.api.process.PathingCommandType;
import macaloton.api.utils.BetterBlockPos;
import macaloton.api.utils.Rotation;
import macaloton.api.utils.input.Input;
import macaloton.state.MacalotonStateProvider;
import macaloton.state.MacalotonStateSnapshot;
import macaloton.utils.MacalotonProcessHelper;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * High-priority temporary maintenance process handling auto-hunger eating and Mending auto-repair
 * during active tasks without interfering with manual play or safety/breath preemption.
 */
public final class MaintenanceProcess extends MacalotonProcessHelper {

    private static final double SAFE_HOSTILE_RADIUS = 6.0;
    private static final double XP_ORB_SCAN_RADIUS = 10.0;
    private static final int MAX_EAT_TICKS = 110;
    private static final int PING_GRACE_TICKS = 12;
    private static final int EAT_RETRY_INTERVAL_TICKS = 10;
    private static final int MAX_EAT_ATTEMPTS = 6;
    private static final int EAT_INIT_SETTLE_TICKS = 2;
    private static final int EAT_TARGET_FOOD_LEVEL = 18;
    private static final int RESUME_SETTLE_TICKS = 2;
    private static final int MAX_REPAIR_TICKS = 120;
    private static final int BOTTLE_THROW_COOLDOWN_TICKS = 4;
    private static final long NO_SAFE_FOOD_COOLDOWN_TICKS = 200L;
    private static final long EAT_TIMEOUT_COOLDOWN_TICKS = 140L;
    private static final long MENDING_DIAG_COOLDOWN_TICKS = 200L;
    private static final int JUNK_DROP_COOLDOWN_TICKS = 10;
    private static final long JUNK_DROP_IGNORE_TICKS = 200L;

    private static volatile boolean hotbarLockActive = false;

    public enum EatingOutcome {
        HOLDING,
        COMPLETED,
        RETRY_USE
    }

    public record EatingStepState(
            EatingOutcome outcome,
            boolean holdRightUseKey,
            boolean suppressLeftClick,
            int nextPingGraceTicks
    ) {
    }

    public static EatingStepState evaluateEatingStep(
            boolean eatStarted,
            boolean isUsingItem,
            int currentFoodLevel,
            int initialFoodLevel,
            int currentStackCount,
            int initialStackCount,
            int pingGraceTicks
    ) {
        if (eatStarted && (currentFoodLevel > initialFoodLevel || currentStackCount < initialStackCount)) {
            return new EatingStepState(EatingOutcome.COMPLETED, false, true, 0);
        }
        if (!eatStarted || isUsingItem) {
            return new EatingStepState(EatingOutcome.HOLDING, true, true, 0);
        }
        int nextGrace = pingGraceTicks + 1;
        if (nextGrace >= PING_GRACE_TICKS) {
            return new EatingStepState(EatingOutcome.RETRY_USE, true, true, 0);
        }
        return new EatingStepState(EatingOutcome.HOLDING, true, true, nextGrace);
    }

    private MaintenancePlanner.Mode activeMode = MaintenancePlanner.Mode.IDLE;
    private Integer savedHotbarSlot = null;
    private boolean offhandDisplaced = false;
    private int modeTicks = 0;
    private int throwCooldown = 0;
    private boolean eatStarted = false;
    private int eatInitialFoodLevel = 0;
    private int eatInitialStackCount = 0;
    private int eatTrackedSlot = -1;
    private int eatPingGraceTicks = 0;
    private int eatSessionStartFood = 0;
    private int eatUseAttempts = 0;
    private int eatLastAttemptTick = -100;
    private int eatSettleTicks = 0;
    private String eatTrackedItemId = "";
    private MineProcess.ResumeSnapshot savedMineResume = null;
    private int settleResumeTicks = 0;
    private long tickCounter = 0L;
    private long noFoodCooldownUntilTick = 0L;
    private int lastNoFoodInvHash = 0;
    private long eatTimeoutCooldownUntilTick = 0L;
    private int eatTimeoutFoodLevel = -1;
    private int eatTimeoutInvHash = 0;
    private long mendingDiagCooldownUntilTick = 0L;
    private String repairTrackedToolName = "";
    private int repairStartDurability = 0;
    private int repairMaxDurability = 0;
    private long junkDropCooldownUntilTick = 0L;
    private final java.util.Map<String, Long> recentlyDroppedJunkUntilTick = new java.util.HashMap<>();

    public MaintenanceProcess(Macaloton macaloton) {
        super(macaloton);
    }

    public MaintenancePlanner.Mode getActiveMode() {
        return activeMode;
    }

    public boolean isMaintainingVisualLock() {
        return this.activeMode != MaintenancePlanner.Mode.IDLE || this.settleResumeTicks > 0;
    }

    public void clearSavedResume() {
        this.savedMineResume = null;
        this.settleResumeTicks = 0;
    }

    public MineProcess.ResumeSnapshot getSavedMineResume() {
        return this.savedMineResume;
    }

    public static boolean isHotbarLockActive() {
        return hotbarLockActive;
    }

    public static void setHotbarLockActiveForTest(boolean locked) {
        hotbarLockActive = locked;
    }

    @Override
    public boolean isActive() {
        this.tickCounter++;
        if (ctx.player() == null || ctx.world() == null) {
            clearSavedResume();
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            hotbarLockActive = false;
            return false;
        }
        if (ctx.minecraft() != null && ctx.minecraft().gui != null && ctx.minecraft().gui.screen() != null) {
            releaseUseKey();
            if (this.activeMode == MaintenancePlanner.Mode.IDLE) {
                hotbarLockActive = false;
                return false;
            }
        }
        if (this.settleResumeTicks > 0) {
            this.settleResumeTicks--;
            hotbarLockActive = false;
            if (this.settleResumeTicks == 0 && this.savedMineResume != null) {
                MineProcess.ResumeSnapshot resume = this.savedMineResume;
                this.savedMineResume = null;
                if (macaloton.getMineProcess() instanceof MineProcess mineProcess) {
                    mineProcess.resumeFromSnapshot(resume);
                    logDirect("[Maintenance] Resuming mining: " + resume.describe());
                }
                return false;
            }
            return true;
        }
        LocalPlayer player = ctx.player();
        boolean hasTask = hasUnderlyingActiveTask();
        boolean safe = isSafeToMaintain(player);

        int invHash = computeInventoryFoodSignature(player.getInventory());
        boolean inNoFoodCooldown = this.tickCounter < this.noFoodCooldownUntilTick && invHash == this.lastNoFoodInvHash;
        if (this.tickCounter < this.eatTimeoutCooldownUntilTick
                && (player.getFoodData().getFoodLevel() != this.eatTimeoutFoodLevel || invHash != this.eatTimeoutInvHash)) {
            this.eatTimeoutCooldownUntilTick = 0L;
        }
        boolean inEatTimeoutCooldown = this.tickCounter < this.eatTimeoutCooldownUntilTick;

        MaintenancePlanner.FoodSlotCandidate food = (inNoFoodCooldown || inEatTimeoutCooldown)
                ? null
                : findBestSafeFood(player.getInventory());

        if (food == null && !inNoFoodCooldown && !inEatTimeoutCooldown
                && player.getFoodData().getFoodLevel() <= Macaloton.settings().eatHungerThreshold.value) {
            this.noFoodCooldownUntilTick = this.tickCounter + NO_SAFE_FOOD_COOLDOWN_TICKS;
            this.lastNoFoodInvHash = invHash;
        }

        MacalotonStateSnapshot.InventorySummary invSummary = MacalotonStateProvider.captureInventorySummary(player);
        boolean repairing = this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE
                || this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_ORB;
        MacalotonStateSnapshot.ToolDurabilitySummary damagedMending = MaintenancePlanner.findDamagedMendingTool(
                invSummary.toolsAndArmor(),
                Macaloton.settings().mendingMinDurabilityFraction.value,
                Macaloton.settings().mendingResumeFraction.value,
                repairing
        );
        int xpBottleSlot = findXpBottleSlot(player.getInventory());
        ExperienceOrb nearestOrb = findNearestXpOrb(player);
        int xpBottleCount = countXpBottles(player.getInventory());

        if (Macaloton.settings().mendingRepairEnabled.value
                && damagedMending != null
                && this.activeMode == MaintenancePlanner.Mode.IDLE
                && xpBottleSlot < 0
                && nearestOrb == null
                && this.tickCounter >= this.mendingDiagCooldownUntilTick) {
            this.mendingDiagCooldownUntilTick = this.tickCounter + MENDING_DIAG_COOLDOWN_TICKS;
            boolean shopEnabled = macaloton.getMacalotonRuntime() != null
                    && macaloton.getMacalotonRuntime().getConfigManager().getConfig().isShopEffective();
            logDirect(String.format(
                    "[Maintenance] Mending needed for %s (%d/%d, xpBottles=%d, shop=%s, safe=%s).",
                    damagedMending.itemId(),
                    damagedMending.remainingDurability(),
                    damagedMending.maxDamage(),
                    xpBottleCount,
                    shopEnabled ? "enabled" : "disabled",
                    safe
            ));
        }

        int effectiveEatThreshold = this.activeMode == MaintenancePlanner.Mode.EATING
                ? Math.max(Macaloton.settings().eatHungerThreshold.value, EAT_TARGET_FOOD_LEVEL - 1)
                : Macaloton.settings().eatHungerThreshold.value;

        MaintenancePlanner.Mode nextMode = MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(
                        hasTask,
                        safe,
                        Macaloton.settings().autoEatEnabled.value && !inEatTimeoutCooldown,
                        player.getFoodData().getFoodLevel(),
                        effectiveEatThreshold,
                        food != null,
                        Macaloton.settings().mendingRepairEnabled.value,
                        damagedMending != null,
                        xpBottleSlot >= 0,
                        nearestOrb != null,
                        player.isCreative() || player.isSpectator()
                )
        );

        if (nextMode != this.activeMode) {
            if (nextMode == MaintenancePlanner.Mode.IDLE) {
                if (this.activeMode != MaintenancePlanner.Mode.IDLE) {
                    String doneAction = this.activeMode == MaintenancePlanner.Mode.EATING ? "EATING_DONE" : "done";
                    recordHistory("maintenance", doneAction, "food=" + this.eatSessionStartFood + "->" + player.getFoodData().getFoodLevel(), 0.5);
                    if (this.activeMode == MaintenancePlanner.Mode.EATING) {
                        logDirect("[Maintenance] Eating done (food=" + this.eatSessionStartFood + "->" + player.getFoodData().getFoodLevel() + "/20"
                                + (this.savedMineResume != null ? ", auto-resuming" : "") + ").");
                    } else if (this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE
                            || this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_ORB) {
                        logDirect(String.format(
                                "[Maintenance] Repaired %s (%d->%d/%d, offhand restored).",
                                this.repairTrackedToolName,
                                this.repairStartDurability,
                                findCurrentDurability(invSummary.toolsAndArmor(), this.repairTrackedToolName, this.repairMaxDurability),
                                this.repairMaxDurability
                        ));
                    }
                }
                restoreDisplacedState();
                if (this.savedMineResume != null) {
                    this.settleResumeTicks = RESUME_SETTLE_TICKS;
                }
            } else {
                this.modeTicks = 0;
                this.throwCooldown = 0;
                this.eatStarted = false;
                this.eatPingGraceTicks = 0;
                this.eatTrackedSlot = -1;
                this.eatUseAttempts = 0;
                this.eatLastAttemptTick = -100;
                this.eatSettleTicks = EAT_INIT_SETTLE_TICKS;
                this.eatTrackedItemId = "";
                this.eatSessionStartFood = player.getFoodData().getFoodLevel();
                if (this.savedMineResume == null && macaloton.getMineProcess() instanceof MineProcess mineProcess && mineProcess.isActive()) {
                    this.savedMineResume = mineProcess.suspendForMaintenance();
                }
                macaloton.getPathingBehavior().suspendForMaintenance();
                String startAction = nextMode == MaintenancePlanner.Mode.EATING ? "EATING_START" : "start";
                recordHistory("maintenance", startAction, nextMode.name() + ",food=" + this.eatSessionStartFood, 0.0);
                if (nextMode == MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE && damagedMending != null) {
                    this.repairTrackedToolName = damagedMending.itemId();
                    this.repairStartDurability = damagedMending.remainingDurability();
                    this.repairMaxDurability = damagedMending.maxDamage();
                    logDirect(String.format(
                            "[Maintenance] Repairing %s (%d/%d, xpBottles=%d, offhand totem saved).",
                            this.repairTrackedToolName, this.repairStartDurability, this.repairMaxDurability, xpBottleCount
                    ));
                } else {
                    logDirect("[Maintenance] Suspending task for " + nextMode.name() + " (food=" + this.eatSessionStartFood + "/20"
                            + (this.savedMineResume != null ? ", saved=" + this.savedMineResume.describe() : "") + ").");
                }
            }
            this.activeMode = nextMode;
        }

        if (this.activeMode == MaintenancePlanner.Mode.EATING && this.modeTicks >= MAX_EAT_TICKS && !player.isUsingItem()) {
            int curSlot = this.eatTrackedSlot >= 0 ? this.eatTrackedSlot : player.getInventory().getSelectedSlot();
            int curCount = (curSlot >= 0 && curSlot < 36) ? player.getInventory().getItem(curSlot).getCount() : 0;
            boolean guiOpen = ctx.minecraft() != null && ctx.minecraft().gui != null && ctx.minecraft().gui.screen() != null;
            String diag = String.format(
                    "item=%s,slot=%d,count=%d->%d,food=%d/20,using=%s,gui=%s,attempts=%d",
                    this.eatTrackedItemId, curSlot, this.eatInitialStackCount, curCount,
                    player.getFoodData().getFoodLevel(), player.isUsingItem(), guiOpen, this.eatUseAttempts
            );
            recordHistory("maintenance", "EATING_TIMEOUT", diag, -0.2);
            logDirect("[Maintenance] Eating timed out (" + diag + ").");
            this.eatTimeoutCooldownUntilTick = this.tickCounter + EAT_TIMEOUT_COOLDOWN_TICKS;
            this.eatTimeoutFoodLevel = player.getFoodData().getFoodLevel();
            this.eatTimeoutInvHash = invHash;
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            if (this.savedMineResume != null) {
                this.settleResumeTicks = RESUME_SETTLE_TICKS;
            }
        } else if ((this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE
                || this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_ORB)
                && this.modeTicks >= MAX_REPAIR_TICKS) {
            recordHistory("maintenance", "timeout", "repair", -0.2);
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            if (this.savedMineResume != null) {
                this.settleResumeTicks = RESUME_SETTLE_TICKS;
            }
        }

        if (this.activeMode == MaintenancePlanner.Mode.IDLE
                && hasTask
                && safe
                && !player.isInWater()
                && !player.isUsingItem()
                && Macaloton.settings().autoDropJunkEnabled.value
                && this.tickCounter >= this.junkDropCooldownUntilTick) {
            maybeDropJunkBlock(player);
        }

        hotbarLockActive = this.activeMode != MaintenancePlanner.Mode.IDLE;
        return hotbarLockActive;
    }

    private void maybeDropJunkBlock(LocalPlayer player) {
        if (ctx.minecraft() != null && ctx.minecraft().gui != null && ctx.minecraft().gui.screen() != null) {
            return;
        }
        if (macaloton.getMacalotonRuntime() != null
                && (macaloton.getMacalotonRuntime().getOrdersNavigator().isActive()
                || macaloton.getMacalotonRuntime().getShopNavigator().isActive())) {
            return;
        }
        Inventory inv = player.getInventory();
        java.util.Set<String> junkIds = new java.util.HashSet<>();
        for (net.minecraft.world.item.Item item : Macaloton.settings().autoDropJunkItems.value) {
            if (item != null) {
                Identifier key = BuiltInRegistries.ITEM.getKey(item);
                if (key != null) {
                    junkIds.add(key.toString().toLowerCase(Locale.ROOT));
                }
            }
        }
        if (junkIds.isEmpty()) {
            return;
        }
        java.util.Set<String> protectedIds = new java.util.HashSet<>();
        if (macaloton.getMacalotonRuntime() != null) {
            for (String ordItem : macaloton.getMacalotonRuntime().getConfigManager().getConfig().getOrders().getItems()) {
                if (ordItem != null && !ordItem.isBlank()) {
                    protectedIds.add(ordItem.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        if (macaloton.getMineProcess() instanceof MineProcess mine && mine.isActive() && mine.getFilter() != null) {
            for (macaloton.api.utils.BlockOptionalMeta bom : mine.getFilter().blocks()) {
                if (bom != null && bom.getBlock() != null) {
                    Identifier key = BuiltInRegistries.ITEM.getKey(bom.getBlock().asItem());
                    if (key != null) {
                        protectedIds.add(key.toString().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        java.util.Set<net.minecraft.world.item.Item> throwaways = new java.util.HashSet<>(Macaloton.settings().acceptableThrowawayItems.value);
        List<JunkDropPlanner.InventorySlotInfo> slotInfos = new ArrayList<>(JunkDropPlanner.MAIN_INVENTORY_SLOTS);
        for (int i = 0; i < JunkDropPlanner.MAIN_INVENTORY_SLOTS; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                slotInfos.add(new JunkDropPlanner.InventorySlotInfo(i, "", 0, false, false, false));
                continue;
            }
            Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String id = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
            boolean isTool = stack.isDamageableItem();
            boolean isSafeFood = stack.get(DataComponents.FOOD) != null && MaintenancePlanner.isSafeFoodId(id);
            boolean isThrowaway = throwaways.contains(stack.getItem());
            slotInfos.add(new JunkDropPlanner.InventorySlotInfo(i, id, stack.getCount(), isThrowaway, isTool, isSafeFood));
        }

        int slotToDrop = JunkDropPlanner.selectJunkSlotToDrop(
                slotInfos,
                junkIds,
                protectedIds,
                Macaloton.settings().autoDropJunkMinFullness.value,
                Macaloton.settings().autoDropJunkReserveThrowawayStacks.value,
                this.recentlyDroppedJunkUntilTick,
                this.tickCounter
        );
        if (slotToDrop < 0) {
            return;
        }
        int menuSlot = slotToDrop < 9 ? 36 + slotToDrop : slotToDrop;
        String droppedId = slotInfos.get(slotToDrop).itemId();
        ctx.playerController().windowClick(player.inventoryMenu.containerId, menuSlot, 1, ContainerInput.THROW, player);
        this.junkDropCooldownUntilTick = this.tickCounter + JUNK_DROP_COOLDOWN_TICKS;
        this.recentlyDroppedJunkUntilTick.put(droppedId, this.tickCounter + JUNK_DROP_IGNORE_TICKS);
        recordHistory("maintenance", "JUNK_DROP", droppedId + ",slot=" + slotToDrop, 0.0);
    }

    private static int computeInventoryFoodSignature(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack != null && !stack.isEmpty() && stack.get(DataComponents.FOOD) != null) {
                hash = 31 * hash + i;
                hash = 31 * hash + stack.getItem().hashCode();
                hash = 31 * hash + stack.getCount();
            }
        }
        return hash;
    }

    private boolean hasUnderlyingActiveTask() {
        if (this.activeMode != MaintenancePlanner.Mode.IDLE || this.savedMineResume != null || this.settleResumeTicks > 0) {
            return true;
        }
        if (macaloton.getPathingBehavior().isPathing()) {
            return true;
        }
        Optional<IMacalotonProcess> active = macaloton.getPathingControlManager().mostRecentInControl();
        return active.isPresent() && active.get() != this && active.get().isActive();
    }

    private boolean isSafeToMaintain(LocalPlayer player) {
        if (player.isInLava() || player.isDeadOrDying()) {
            return false;
        }
        if (Macaloton.settings().breathManagement.value && player.isUnderWater()) {
            int reserve = BreathStateMachine.computeEffectiveReserve(
                    player.getMaxAirSupply(),
                    Macaloton.settings().breathReserveTicks.value
            );
            if (player.getAirSupply() <= reserve) {
                return false;
            }
        }
        return ctx.world().getEntitiesOfClass(
                Monster.class,
                new AABB(
                        player.getX() - SAFE_HOSTILE_RADIUS, player.getY() - SAFE_HOSTILE_RADIUS, player.getZ() - SAFE_HOSTILE_RADIUS,
                        player.getX() + SAFE_HOSTILE_RADIUS, player.getY() + SAFE_HOSTILE_RADIUS, player.getZ() + SAFE_HOSTILE_RADIUS
                )
        ).isEmpty();
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        LocalPlayer player = ctx.player();
        if (player == null || ctx.world() == null) {
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        this.modeTicks++;

        return switch (this.activeMode) {
            case EATING -> tickEating(player, isSafeToCancel);
            case REPAIRING_XP_BOTTLE -> tickRepairWithBottle(player, isSafeToCancel);
            case REPAIRING_XP_ORB -> tickRepairWithOrb(player, calcFailed);
            case IDLE -> new PathingCommand(null, PathingCommandType.DEFER);
        };
    }

    private PathingCommand tickEating(LocalPlayer player, boolean isSafeToCancel) {
        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, false);
        if (macaloton.getInputOverrideHandler() instanceof macaloton.utils.InputOverrideHandler handler) {
            handler.getBlockBreakHelper().stopBreakingBlock();
        }
        if (!isSafeToCancel) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        Inventory inv = player.getInventory();
        MaintenancePlanner.FoodSlotCandidate best = findBestSafeFood(inv);
        if (best == null) {
            recordHistory("maintenance", "EATING_DONE", "no_food_remaining", 0.2);
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        int hotbarSlot = best.slotIndex();
        if (hotbarSlot >= 9) {
            if (!macaloton.getInventoryBehavior().attemptToPutOnHotbar(hotbarSlot, s -> s == 0 || s == 8)) {
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        if (this.savedHotbarSlot == null) {
            this.savedHotbarSlot = inv.getSelectedSlot();
        }
        if (inv.getSelectedSlot() != hotbarSlot) {
            inv.setSelectedSlot(hotbarSlot);
            ctx.playerController().syncHeldItem();
        }
        if (!this.eatStarted || this.eatTrackedSlot != hotbarSlot) {
            this.eatInitialFoodLevel = player.getFoodData().getFoodLevel();
            this.eatInitialStackCount = inv.getItem(hotbarSlot).getCount();
            this.eatTrackedSlot = hotbarSlot;
            this.eatTrackedItemId = best.itemId();
        }
        if (this.eatSettleTicks > 0) {
            this.eatSettleTicks--;
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }

        EatingStepState step = evaluateEatingStep(
                this.eatStarted,
                player.isUsingItem(),
                player.getFoodData().getFoodLevel(),
                this.eatInitialFoodLevel,
                inv.getItem(hotbarSlot).getCount(),
                this.eatInitialStackCount,
                this.eatPingGraceTicks
        );
        this.eatPingGraceTicks = step.nextPingGraceTicks();

        if (step.outcome() == EatingOutcome.COMPLETED) {
            if (player.getFoodData().getFoodLevel() < EAT_TARGET_FOOD_LEVEL && findBestSafeFood(inv) != null) {
                this.eatStarted = false;
                this.eatInitialFoodLevel = player.getFoodData().getFoodLevel();
                this.eatInitialStackCount = inv.getItem(hotbarSlot).getCount();
                this.eatPingGraceTicks = 0;
                return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
            }
            recordHistory("maintenance", "EATING_DONE", "food=" + this.eatSessionStartFood + "->" + player.getFoodData().getFoodLevel(), 0.5);
            logDirect("[Maintenance] Eating done (food=" + this.eatSessionStartFood + "->" + player.getFoodData().getFoodLevel() + "/20"
                    + (this.savedMineResume != null ? ", auto-resuming" : "") + ").");
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            if (this.savedMineResume != null) {
                this.settleResumeTicks = RESUME_SETTLE_TICKS;
            }
            return new PathingCommand(null, PathingCommandType.DEFER);
        }

        if (ctx.minecraft() != null && ctx.minecraft().options != null) {
            ctx.minecraft().options.keyUse.setDown(step.holdRightUseKey());
        }
        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, step.holdRightUseKey());

        boolean shouldRetryByInterval = this.eatStarted
                && !player.isUsingItem()
                && this.eatUseAttempts < MAX_EAT_ATTEMPTS
                && (this.modeTicks - this.eatLastAttemptTick) >= EAT_RETRY_INTERVAL_TICKS;
        if (!player.isUsingItem() && (!this.eatStarted || step.outcome() == EatingOutcome.RETRY_USE || shouldRetryByInterval)) {
            if (ctx.minecraft() != null && ctx.minecraft().options != null) {
                ctx.minecraft().options.keyUse.setDown(true);
            }
            ctx.playerController().syncHeldItem();
            ctx.playerController().processRightClick(player, ctx.world(), InteractionHand.MAIN_HAND);
            this.eatStarted = true;
            this.eatUseAttempts++;
            this.eatLastAttemptTick = this.modeTicks;
            this.eatPingGraceTicks = 0;
        }
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    private PathingCommand tickRepairWithBottle(LocalPlayer player, boolean isSafeToCancel) {
        if (!isSafeToCancel) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        Inventory inv = player.getInventory();
        int bottleSlot = findXpBottleSlot(inv);
        if (bottleSlot < 0) {
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        if (bottleSlot >= 9) {
            macaloton.getInventoryBehavior().attemptToPutOnHotbar(bottleSlot, s -> s == 0 || s == 8);
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }

        // If damaged Mending item is in mainhand, swap it to offhand (slot 40) so we can throw bottles from mainhand
        MacalotonStateSnapshot.InventorySummary invSummary = MacalotonStateProvider.captureInventorySummary(player);
        MacalotonStateSnapshot.ToolDurabilitySummary target = MaintenancePlanner.findDamagedMendingTool(
                invSummary.toolsAndArmor(),
                Macaloton.settings().mendingMinDurabilityFraction.value,
                Macaloton.settings().mendingResumeFraction.value,
                true
        );
        if (target != null && "mainhand".equals(target.slotName()) && !this.offhandDisplaced) {
            int mainSlot = inv.getSelectedSlot();
            ctx.playerController().windowClick(player.inventoryMenu.containerId, 36 + mainSlot, 40, ContainerInput.SWAP, player);
            this.offhandDisplaced = true;
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }

        if (this.savedHotbarSlot == null) {
            this.savedHotbarSlot = inv.getSelectedSlot();
        }
        if (inv.getSelectedSlot() != bottleSlot) {
            inv.setSelectedSlot(bottleSlot);
            ctx.playerController().syncHeldItem();
        }
        macaloton.getLookBehavior().updateTarget(new Rotation(ctx.playerRotations().getYaw(), 85.0f), true);

        if (this.throwCooldown > 0) {
            this.throwCooldown--;
        } else {
            ctx.playerController().syncHeldItem();
            ctx.playerController().processRightClick(player, ctx.world(), InteractionHand.MAIN_HAND);
            macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
            this.throwCooldown = BOTTLE_THROW_COOLDOWN_TICKS;
        }
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    private PathingCommand tickRepairWithOrb(LocalPlayer player, boolean calcFailed) {
        ExperienceOrb orb = findNearestXpOrb(player);
        if (orb == null || calcFailed) {
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        BetterBlockPos orbPos = new BetterBlockPos(orb.position().x, orb.position().y + 0.1, orb.position().z);
        return new PathingCommand(new GoalBlock(orbPos), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    private static MaintenancePlanner.FoodSlotCandidate findBestSafeFood(Inventory inv) {
        if (inv == null) {
            return null;
        }
        List<MaintenancePlanner.FoodSlotCandidate> candidates = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            FoodProperties food = stack.get(DataComponents.FOOD);
            if (food == null) {
                continue;
            }
            Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String id = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
            candidates.add(new MaintenancePlanner.FoodSlotCandidate(i, id, food.nutrition(), food.saturation(), true));
        }
        return MaintenancePlanner.selectBestFoodSlot(candidates, false);
    }

    private static int countXpBottles(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack != null && !stack.isEmpty() && stack.getItem() == Items.EXPERIENCE_BOTTLE) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static int findCurrentDurability(List<MacalotonStateSnapshot.ToolDurabilitySummary> tools, String itemId, int fallback) {
        if (tools != null && itemId != null) {
            for (MacalotonStateSnapshot.ToolDurabilitySummary t : tools) {
                if (t != null && itemId.equals(t.itemId())) {
                    return t.remainingDurability();
                }
            }
        }
        return fallback;
    }

    private static int findXpBottleSlot(Inventory inv) {
        if (inv == null) {
            return -1;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack != null && !stack.isEmpty() && stack.getItem() == Items.EXPERIENCE_BOTTLE) {
                return i;
            }
        }
        return -1;
    }

    private ExperienceOrb findNearestXpOrb(LocalPlayer player) {
        ExperienceOrb best = null;
        double bestDistSq = XP_ORB_SCAN_RADIUS * XP_ORB_SCAN_RADIUS;
        for (Entity entity : ctx.entities()) {
            if (!(entity instanceof ExperienceOrb orb)) {
                continue;
            }
            double distSq = orb.distanceToSqr(player);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = orb;
            }
        }
        return best;
    }

    public void restoreDisplacedState() {
        LocalPlayer player = ctx.player();
        if (player != null) {
            if (this.offhandDisplaced && this.savedHotbarSlot != null) {
                ctx.playerController().windowClick(
                        player.inventoryMenu.containerId,
                        36 + this.savedHotbarSlot,
                        40,
                        ContainerInput.SWAP,
                        player
                );
            }
            if (this.savedHotbarSlot != null) {
                player.getInventory().setSelectedSlot(this.savedHotbarSlot);
                ctx.playerController().syncHeldItem();
            }
        }
        this.offhandDisplaced = false;
        this.savedHotbarSlot = null;
        this.throwCooldown = 0;
        this.modeTicks = 0;
        this.eatStarted = false;
        this.eatInitialFoodLevel = 0;
        this.eatInitialStackCount = 0;
        this.eatTrackedSlot = -1;
        this.eatPingGraceTicks = 0;
        this.eatUseAttempts = 0;
        this.eatSettleTicks = 0;
        this.eatTrackedItemId = "";
        hotbarLockActive = false;
        releaseUseKey();
    }

    private void releaseUseKey() {
        if (ctx.minecraft() != null && ctx.minecraft().options != null) {
            ctx.minecraft().options.keyUse.setDown(false);
        }
        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, false);
    }

    private void recordHistory(String category, String action, String detail, double reward) {
        if (macaloton.getMacalotonRuntime() != null) {
            macaloton.getMacalotonRuntime().getStateEventHistory().record(category, action, detail, reward);
        }
    }

    @Override
    public void onLostControl() {
        if (this.activeMode == MaintenancePlanner.Mode.EATING) {
            recordHistory("maintenance", "EATING_LOST_CONTROL", "ticks=" + this.modeTicks, -0.1);
            logDirect("[Maintenance] Eating aborted (lost control after " + this.modeTicks + " ticks).");
        }
        clearSavedResume();
        restoreDisplacedState();
        this.activeMode = MaintenancePlanner.Mode.IDLE;
        hotbarLockActive = false;
    }

    @Override
    public String displayName0() {
        return "maintenance";
    }

    @Override
    public double priority() {
        return 4.9;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
