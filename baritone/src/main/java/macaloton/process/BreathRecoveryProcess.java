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
import macaloton.api.process.IMacalotonProcess;
import macaloton.api.process.PathingCommand;
import macaloton.api.process.PathingCommandType;
import macaloton.api.pathing.goals.GoalBlock;
import macaloton.api.utils.BetterBlockPos;
import macaloton.api.utils.input.Input;
import macaloton.pathing.movement.MovementHelper;
import macaloton.utils.BlockStateInterface;
import macaloton.utils.MacalotonProcessHelper;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

/**
 * High-priority temporary process that surfaces to replenish air when underwater breath drops below reserve,
 * then hands control back to the paused task cleanly.
 */
public final class BreathRecoveryProcess extends MacalotonProcessHelper {

    private static final int MAX_VERTICAL_SCAN = 16;
    private static final int MAX_BFS_NODES = 256;
    private static final int MAX_STALLED_ASCEND_TICKS = 80;

    private final BreathStateMachine stateMachine = new BreathStateMachine();
    private BreathStateMachine.BreathDecision lastDecision =
            new BreathStateMachine.BreathDecision(BreathStateMachine.Phase.INACTIVE, false, false, false, false);

    private int stalledAscendTicks = 0;
    private double lastAscendY = Double.NaN;
    private int lastAscendAir = -1;

    public BreathRecoveryProcess(Macaloton macaloton) {
        super(macaloton);
    }

    public BreathStateMachine.Phase getPhase() {
        return this.stateMachine.getPhase();
    }

    @Override
    public boolean isActive() {
        if (!Macaloton.settings().breathManagement.value || ctx.player() == null || ctx.world() == null) {
            resetInternal();
            return false;
        }
        LocalPlayer player = ctx.player();
        boolean hasTask = hasUnderlyingActiveTask();
        BreathStateMachine.BreathSnapshot snapshot = new BreathStateMachine.BreathSnapshot(
                hasTask,
                player.isInWater(),
                player.isUnderWater(),
                player.hasEffect(MobEffects.WATER_BREATHING),
                player.getAirSupply(),
                player.getMaxAirSupply(),
                player.isCreative() || player.isSpectator()
        );
        this.lastDecision = this.stateMachine.update(
                snapshot,
                Macaloton.settings().breathReserveTicks.value,
                Macaloton.settings().breathResumeFraction.value
        );
        if (!this.lastDecision.shouldTakeControl()) {
            this.stalledAscendTicks = 0;
            this.lastAscendY = Double.NaN;
            this.lastAscendAir = -1;
            return false;
        }
        return true;
    }

    private boolean hasUnderlyingActiveTask() {
        if (macaloton.getPathingBehavior().isPathing()) {
            return true;
        }
        Optional<IMacalotonProcess> active = macaloton.getPathingControlManager().mostRecentInControl();
        return active.isPresent() && active.get() != this && active.get().isActive();
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        LocalPlayer player = ctx.player();
        if (player == null || ctx.world() == null) {
            return new PathingCommand(null, PathingCommandType.DEFER);
        }

        if (this.lastDecision.suppressSprint()) {
            macaloton.getInputOverrideHandler().setInputForceState(Input.SPRINT, false);
            player.setSprinting(false);
        }
        if (this.lastDecision.holdJump()) {
            macaloton.getInputOverrideHandler().setInputForceState(Input.JUMP, true);
        }

        if (this.lastDecision.phase() == BreathStateMachine.Phase.REPLENISHING) {
            this.stalledAscendTicks = 0;
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }

        // ASCENDING phase: monitor vertical/air progress so we never trap indefinitely under a ceiling
        double y = player.position().y;
        int air = player.getAirSupply();
        if (!Double.isNaN(this.lastAscendY) && y <= this.lastAscendY + 0.02 && air <= this.lastAscendAir) {
            this.stalledAscendTicks++;
        } else {
            this.stalledAscendTicks = 0;
        }
        this.lastAscendY = y;
        this.lastAscendAir = air;

        BetterBlockPos airTarget = findNearestAirPocket(ctx.playerFeet());
        if (airTarget != null && !calcFailed) {
            return new PathingCommand(new GoalBlock(airTarget), PathingCommandType.REVALIDATE_GOAL_AND_PATH);
        }

        if (this.stalledAscendTicks >= MAX_STALLED_ASCEND_TICKS) {
            logDirect("Unable to reach surface or air pocket while low on breath; cancelling task");
            resetInternal();
            macaloton.getPathingControlManager().cancelEverything();
            return new PathingCommand(null, PathingCommandType.CANCEL_AND_SET_GOAL);
        }

        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    private BetterBlockPos findNearestAirPocket(BetterBlockPos origin) {
        if (origin == null || ctx.world() == null) {
            return null;
        }
        // Check column directly above first
        for (int dy = 1; dy <= MAX_VERTICAL_SCAN; dy++) {
            BetterBlockPos candidate = origin.above(dy);
            if (isAirBreathableSpot(candidate)) {
                return candidate;
            }
            if (!MovementHelper.canWalkThrough(ctx, candidate)) {
                break;
            }
        }
        // Bounded BFS through passable water/air to find nearest air pocket
        Queue<BetterBlockPos> queue = new ArrayDeque<>();
        Set<BetterBlockPos> visited = new HashSet<>();
        queue.add(origin);
        visited.add(origin);

        int explored = 0;
        while (!queue.isEmpty() && explored < MAX_BFS_NODES) {
            BetterBlockPos curr = queue.poll();
            explored++;
            if (!curr.equals(origin) && isAirBreathableSpot(curr)) {
                return curr;
            }
            for (Direction dir : Direction.values()) {
                BetterBlockPos next = curr.relative(dir);
                if (visited.contains(next)) {
                    continue;
                }
                if (MovementHelper.canWalkThrough(ctx, next)) {
                    visited.add(next);
                    queue.add(next);
                }
            }
        }
        return null;
    }

    private boolean isAirBreathableSpot(BetterBlockPos feetPos) {
        BlockState head = BlockStateInterface.get(ctx, feetPos.above());
        return head.getFluidState().isEmpty()
                && MovementHelper.canWalkThrough(ctx, feetPos)
                && MovementHelper.canWalkThrough(ctx, feetPos.above());
    }

    private void resetInternal() {
        this.stateMachine.reset();
        this.stalledAscendTicks = 0;
        this.lastAscendY = Double.NaN;
        this.lastAscendAir = -1;
    }

    @Override
    public void onLostControl() {
        resetInternal();
    }

    @Override
    public String displayName0() {
        return "breath recovery";
    }

    @Override
    public double priority() {
        return 6.0;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
