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
import macaloton.api.process.PathingCommand;
import macaloton.api.process.PathingCommandType;
import macaloton.api.utils.BlockOptionalMetaLookup;
import macaloton.api.utils.BetterBlockPos;
import macaloton.pathing.movement.MovementHelper;
import macaloton.utils.BlockStateInterface;
import macaloton.utils.MacalotonProcessHelper;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Bounded post-break drop verification process that prioritizes nearby matching {@link ItemEntity}
 * drops during gathering tasks without deadlocking on unreachable or hazardous drops.
 */
public final class DropVerificationProcess extends MacalotonProcessHelper {

    private static final int MAX_VERTICAL_DELTA = 4;

    private final DropVerificationTracker tracker = new DropVerificationTracker();
    private DropVerificationTracker.StepOutcome lastOutcome =
            new DropVerificationTracker.StepOutcome(DropVerificationTracker.StepStatus.NONE, null, null);
    private long tickCounter = 0L;

    public DropVerificationProcess(Macaloton macaloton) {
        super(macaloton);
    }

    @Override
    public boolean isActive() {
        if (!Macaloton.settings().universalDropVerification.value
                || ctx.player() == null
                || ctx.world() == null) {
            this.tracker.reset();
            return false;
        }
        LocalPlayer player = ctx.player();
        // Safety & breath always preempt drop collection
        if (player.isInLava()) {
            this.tracker.reset();
            return false;
        }
        if (Macaloton.settings().breathManagement.value && player.isUnderWater()) {
            int reserve = BreathStateMachine.computeEffectiveReserve(
                    player.getMaxAirSupply(),
                    Macaloton.settings().breathReserveTicks.value
            );
            if (player.getAirSupply() <= reserve) {
                this.tracker.reset();
                return false;
            }
        }
        boolean gatheringActive = macaloton.getMineProcess().isActive() || macaloton.getFarmProcess().isActive();
        if (!gatheringActive) {
            this.tracker.reset();
            return false;
        }

        this.tickCounter++;
        List<DropVerificationTracker.DropCandidate> candidates = scanDropCandidates(player);
        this.lastOutcome = this.tracker.step(
                candidates,
                player.position().x,
                player.position().y,
                player.position().z,
                Macaloton.settings().dropScanRadius.value,
                Macaloton.settings().dropPickupTimeoutTicks.value,
                this.tickCounter
        );

        recordOutcomeIfNotable(this.lastOutcome);
        return this.lastOutcome.status() == DropVerificationTracker.StepStatus.COLLECTING
                && this.lastOutcome.target() != null;
    }

    private void recordOutcomeIfNotable(DropVerificationTracker.StepOutcome outcome) {
        if (outcome == null || macaloton.getMacalotonRuntime() == null) {
            return;
        }
        switch (outcome.status()) {
            case COLLECTED -> {
                String item = outcome.target() != null ? outcome.target().itemId() : "item";
                macaloton.getMacalotonRuntime().getStateEventHistory().record("drops", "collected", item, 1.0);
            }
            case SKIPPED_TIMEOUT, SKIPPED_HAZARD, SKIPPED_UNREACHABLE -> {
                String item = outcome.target() != null ? outcome.target().itemId() : "item";
                String reason = outcome.skipReason() != null ? outcome.skipReason() : outcome.status().name();
                macaloton.getMacalotonRuntime().getStateEventHistory().record("drops", "skipped", item + ":" + reason, 0.0);
            }
            default -> {
            }
        }
    }

    private List<DropVerificationTracker.DropCandidate> scanDropCandidates(LocalPlayer player) {
        List<DropVerificationTracker.DropCandidate> result = new ArrayList<>();
        BlockOptionalMetaLookup mineFilter = macaloton.getMineProcess().isActive()
                ? macaloton.getMineProcess().getFilter()
                : null;
        int minY = ctx.world().getMinY();

        for (Entity entity : ctx.entities()) {
            if (!(entity instanceof ItemEntity itemEntity)) {
                continue;
            }
            ItemStack stack = itemEntity.getItem();
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (mineFilter != null && !mineFilter.has(stack)) {
                continue;
            }
            if (!hasInventoryCapacityFor(player.getInventory(), stack)) {
                continue;
            }
            BetterBlockPos dropPos = new BetterBlockPos(entity.position().x, entity.position().y + 0.1, entity.position().z);
            boolean inHazard = entity.position().y < minY
                    || entity.isInLava()
                    || MovementHelper.isLava(BlockStateInterface.get(ctx, dropPos));
            boolean reachable = Math.abs(dropPos.y - ctx.playerFeet().y) <= MAX_VERTICAL_DELTA;

            Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String itemId = key == null ? "minecraft:unknown" : key.toString().toLowerCase(Locale.ROOT);
            result.add(new DropVerificationTracker.DropCandidate(
                    entity.getId(),
                    entity.position().x,
                    entity.position().y,
                    entity.position().z,
                    itemId,
                    stack.getCount(),
                    inHazard,
                    reachable
            ));
        }
        return result;
    }

    public static boolean hasInventoryCapacityFor(Inventory inventory, ItemStack stack) {
        if (inventory == null || stack == null || stack.isEmpty()) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack slot = inventory.getItem(i);
            if (slot == null || slot.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(slot, stack) && slot.getCount() < slot.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        DropVerificationTracker.DropCandidate target = this.lastOutcome.target();
        if (target == null) {
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        if (calcFailed) {
            this.tracker.markSkipped(target.entityId(), this.tickCounter);
            this.tracker.reset();
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        BetterBlockPos goalPos = new BetterBlockPos(target.x(), target.y() + 0.1, target.z());
        return new PathingCommand(new GoalBlock(goalPos), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    @Override
    public void onLostControl() {
        this.tracker.reset();
    }

    @Override
    public String displayName0() {
        return "drop verification";
    }

    @Override
    public double priority() {
        return 4.5;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
