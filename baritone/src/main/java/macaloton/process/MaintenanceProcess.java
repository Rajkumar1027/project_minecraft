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
    private static final int MAX_EAT_TICKS = 80;
    private static final int MAX_REPAIR_TICKS = 120;
    private static final int BOTTLE_THROW_COOLDOWN_TICKS = 4;
    private static final long NO_SAFE_FOOD_COOLDOWN_TICKS = 200L;

    private static volatile boolean hotbarLockActive = false;

    private MaintenancePlanner.Mode activeMode = MaintenancePlanner.Mode.IDLE;
    private Integer savedHotbarSlot = null;
    private boolean offhandDisplaced = false;
    private int modeTicks = 0;
    private int throwCooldown = 0;
    private long tickCounter = 0L;
    private long noFoodCooldownUntilTick = 0L;
    private int lastNoFoodInvHash = 0;
    private long eatTimeoutCooldownUntilTick = 0L;

    public MaintenanceProcess(Macaloton macaloton) {
        super(macaloton);
    }

    public MaintenancePlanner.Mode getActiveMode() {
        return activeMode;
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
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
            hotbarLockActive = false;
            return false;
        }
        LocalPlayer player = ctx.player();
        boolean hasTask = hasUnderlyingActiveTask();
        boolean safe = isSafeToMaintain(player);

        int invHash = computeInventoryFoodSignature(player.getInventory());
        boolean inNoFoodCooldown = this.tickCounter < this.noFoodCooldownUntilTick && invHash == this.lastNoFoodInvHash;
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

        MaintenancePlanner.Mode nextMode = MaintenancePlanner.evaluateMode(
                new MaintenancePlanner.MaintenanceSnapshot(
                        hasTask,
                        safe,
                        Macaloton.settings().autoEatEnabled.value && !inEatTimeoutCooldown,
                        player.getFoodData().getFoodLevel(),
                        Macaloton.settings().eatHungerThreshold.value,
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
                    recordHistory("maintenance", "done", this.activeMode.name(), 0.5);
                }
                restoreDisplacedState();
            } else {
                this.modeTicks = 0;
                this.throwCooldown = 0;
                recordHistory("maintenance", "start", nextMode.name(), 0.0);
            }
            this.activeMode = nextMode;
        }

        if (this.activeMode == MaintenancePlanner.Mode.EATING && this.modeTicks >= MAX_EAT_TICKS) {
            recordHistory("maintenance", "timeout", "eating", -0.2);
            this.eatTimeoutCooldownUntilTick = this.tickCounter + 60L;
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
        } else if ((this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_BOTTLE
                || this.activeMode == MaintenancePlanner.Mode.REPAIRING_XP_ORB)
                && this.modeTicks >= MAX_REPAIR_TICKS) {
            recordHistory("maintenance", "timeout", "repair", -0.2);
            restoreDisplacedState();
            this.activeMode = MaintenancePlanner.Mode.IDLE;
        }

        hotbarLockActive = this.activeMode != MaintenancePlanner.Mode.IDLE;
        return hotbarLockActive;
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
        if (!isSafeToCancel) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        Inventory inv = player.getInventory();
        MaintenancePlanner.FoodSlotCandidate best = findBestSafeFood(inv);
        if (best == null) {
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
        inv.setSelectedSlot(hotbarSlot);
        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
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
        inv.setSelectedSlot(bottleSlot);
        macaloton.getLookBehavior().updateTarget(new Rotation(ctx.playerRotations().getYaw(), 85.0f), true);

        if (this.throwCooldown > 0) {
            this.throwCooldown--;
        } else {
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
            }
        }
        this.offhandDisplaced = false;
        this.savedHotbarSlot = null;
        this.throwCooldown = 0;
        this.modeTicks = 0;
        hotbarLockActive = false;
        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, false);
    }

    private void recordHistory(String category, String action, String detail, double reward) {
        if (macaloton.getMacalotonRuntime() != null) {
            macaloton.getMacalotonRuntime().getStateEventHistory().record(category, action, detail, reward);
        }
    }

    @Override
    public void onLostControl() {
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
