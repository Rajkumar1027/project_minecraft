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

package macaloton.pathing.movement;

import macaloton.Macaloton;
import macaloton.api.IMacaloton;
import macaloton.api.pathing.movement.IMovement;
import macaloton.api.pathing.movement.MovementStatus;
import macaloton.api.pathing.path.IPathExecutor;
import macaloton.api.utils.*;
import macaloton.api.utils.input.Input;
import macaloton.behavior.PathingBehavior;
import macaloton.process.BreathStateMachine;
import macaloton.process.MaintenanceProcess;
import macaloton.utils.BlockStateInterface;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.phys.AABB;

public abstract class Movement implements IMovement, MovementHelper {

    public static final Direction[] HORIZONTALS_BUT_ALSO_DOWN_____SO_EVERY_DIRECTION_EXCEPT_UP = { Direction.NORTH,
            Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.DOWN };

    protected final IMacaloton macaloton;
    protected final IPlayerContext ctx;

    private MovementState currentState = new MovementState().setStatus(MovementStatus.PREPPING);

    protected final BetterBlockPos src;

    protected final BetterBlockPos dest;

    /**
     * The positions that need to be broken before this movement can ensue
     */
    protected final BetterBlockPos[] positionsToBreak;

    /**
     * The position where we need to place a block before this movement can ensue
     */
    protected final BetterBlockPos positionToPlace;

    private Double cost;

    public List<BlockPos> toBreakCached = null;
    public List<BlockPos> toPlaceCached = null;
    public List<BlockPos> toWalkIntoCached = null;

    private Set<BetterBlockPos> validPositionsCached = null;

    private Boolean calculatedWhileLoaded;

    private final UnderwaterStallTracker underwaterStallTracker = new UnderwaterStallTracker();

    public static final class UnderwaterStallTracker {
        public static final int STALL_WINDOW_TICKS = 16;
        public static final double STALL_MIN_DISTANCE = 0.15;
        public static final int STALL_PULSE_TICKS = 6;

        private int windowTicks = 0;
        private int pulseTicksRemaining = 0;
        private boolean hasAnchor = false;
        private double anchorX;
        private double anchorY;
        private double anchorZ;

        public boolean step(boolean activeInWater, double x, double y, double z) {
            if (!activeInWater) {
                reset();
                return false;
            }
            if (this.pulseTicksRemaining > 0) {
                this.pulseTicksRemaining--;
                if (this.pulseTicksRemaining == 0) {
                    this.anchorX = x;
                    this.anchorY = y;
                    this.anchorZ = z;
                    this.windowTicks = 0;
                }
                return true;
            }
            if (!this.hasAnchor) {
                this.anchorX = x;
                this.anchorY = y;
                this.anchorZ = z;
                this.hasAnchor = true;
                this.windowTicks = 0;
                return false;
            }
            this.windowTicks++;
            if (this.windowTicks >= STALL_WINDOW_TICKS) {
                double dx = x - this.anchorX;
                double dy = y - this.anchorY;
                double dz = z - this.anchorZ;
                double movedSq = dx * dx + dy * dy + dz * dz;
                this.anchorX = x;
                this.anchorY = y;
                this.anchorZ = z;
                this.windowTicks = 0;
                if (movedSq < STALL_MIN_DISTANCE * STALL_MIN_DISTANCE) {
                    this.pulseTicksRemaining = STALL_PULSE_TICKS - 1;
                    return true;
                }
            }
            return false;
        }

        public void reset() {
            this.windowTicks = 0;
            this.pulseTicksRemaining = 0;
            this.hasAnchor = false;
        }
    }

    public record StallRecoveryAction(
            float yaw,
            float pitch,
            boolean forceJump,
            boolean forceSprint,
            boolean forceForward
    ) {
    }

    public static StallRecoveryAction computeUnderwaterStallAction(
            float waypointYaw,
            float rawPitchToDest,
            int srcY,
            int destY,
            boolean solidCeilingOverhead
    ) {
        if (destY < srcY || solidCeilingOverhead) {
            float divePitch = Math.max(40.0f, Math.min(65.0f, rawPitchToDest));
            return new StallRecoveryAction(waypointYaw, divePitch, false, true, true);
        }
        return new StallRecoveryAction(waypointYaw, -35.0f, true, true, true);
    }

    public static boolean hasSolidCeilingAbove(BlockStateInterface bsi, int x, int y, int z) {
        if (bsi == null) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState headAbove = bsi.get0(x, y + 2, z);
        if (headAbove != null && !MovementHelper.isWater(headAbove) && !MovementHelper.isSubmergedPlant(headAbove)
                && !MovementHelper.canWalkThrough(bsi, x, y + 2, z, headAbove)) {
            return true;
        }
        return false;
    }

    public static boolean isDivingOrUnderOverhang(
            int srcY,
            int destY,
            boolean underWater,
            boolean solidCeilingOverhead
    ) {
        return destY < srcY || (solidCeilingOverhead && destY <= srcY && underWater);
    }

    public static float computeOverhangDivePitch(float rawPitchToDest) {
        return Math.max(20.0f, Math.min(82.0f, rawPitchToDest));
    }

    public static boolean shouldSuppressStallTracker(boolean prepping, boolean clickLeftForced, boolean hittingBlock) {
        return prepping || clickLeftForced || hittingBlock;
    }

    public static float clampSwimPitchForWaypoint(float rawPitch, boolean isVerticalColumn) {
        float limit = isVerticalColumn ? 82.0f : 55.0f;
        return Math.max(-limit, Math.min(limit, rawPitch));
    }

    public static boolean needsVerticalShaftCentering(
            double playerX,
            double playerZ,
            int destX,
            int destZ,
            boolean inWater,
            boolean isVerticalOrStep) {
        if (!inWater || !isVerticalOrStep) {
            return false;
        }
        return Math.abs(playerX - (destX + 0.5)) > 0.15 || Math.abs(playerZ - (destZ + 0.5)) > 0.15;
    }

    protected Movement(IMacaloton macaloton, BetterBlockPos src, BetterBlockPos dest, BetterBlockPos[] toBreak,
            BetterBlockPos toPlace) {
        this.macaloton = macaloton;
        this.ctx = macaloton.getPlayerContext();
        this.src = src;
        this.dest = dest;
        this.positionsToBreak = toBreak;
        this.positionToPlace = toPlace;
    }

    protected Movement(IMacaloton macaloton, BetterBlockPos src, BetterBlockPos dest, BetterBlockPos[] toBreak) {
        this(macaloton, src, dest, toBreak, null);
    }

    public double getCost() throws NullPointerException {
        return cost;
    }

    public double getCost(CalculationContext context) {
        if (cost == null) {
            cost = calculateCost(context);
        }
        return cost;
    }

    public abstract double calculateCost(CalculationContext context);

    public double recalculateCost(CalculationContext context) {
        cost = null;
        return getCost(context);
    }

    public void override(double cost) {
        this.cost = cost;
    }

    protected abstract Set<BetterBlockPos> calculateValidPositions();

    public Set<BetterBlockPos> getValidPositions() {
        if (validPositionsCached == null) {
            validPositionsCached = calculateValidPositions();
            Objects.requireNonNull(validPositionsCached);
        }
        return validPositionsCached;
    }

    protected boolean playerInValidPosition() {
        return getValidPositions().contains(ctx.playerFeet())
                || getValidPositions().contains(((PathingBehavior) macaloton.getPathingBehavior()).pathStart());
    }

    public record SwimDecision(
            boolean shouldSwim,
            boolean forceSprint,
            boolean forceJump,
            boolean applyWaterlinePitch) {
    }

    public static SwimDecision evaluateSwimInputs(
            boolean allowSwimming,
            boolean allowSprint,
            boolean inWater,
            boolean underWater,
            boolean isSwimming,
            boolean onGround,
            boolean prepping,
            int foodLevel,
            int airSupply,
            int maxAirSupply,
            int reserveTicks,
            double playerY,
            double destY,
            MovementStatus status) {
        if (!inWater) {
            return new SwimDecision(false, false, false, false);
        }
        int effectiveReserve = BreathStateMachine.computeEffectiveReserve(maxAirSupply, reserveTicks);
        boolean shouldSwim = allowSwimming
                && allowSprint
                && foodLevel > 6
                && !prepping
                && (!onGround
                        ? (!underWater || airSupply >= effectiveReserve)
                        : (underWater ? airSupply >= effectiveReserve : (isSwimming || airSupply >= maxAirSupply)));

        if (shouldSwim) {
            boolean runningSwim = status == MovementStatus.RUNNING && isSwimming;
            boolean ascendingUnderwater = underWater && destY > playerY + 0.05;
            boolean descendingUnderwater = underWater && playerY > destY + 0.3;
            boolean holdJump = !descendingUnderwater
                    && (runningSwim || ascendingUnderwater || (!isSwimming && onGround && playerY < destY + 0.6)
                            || (isSwimming && onGround));
            return new SwimDecision(true, true, holdJump, runningSwim);
        }
        boolean bobJump = playerY < destY + 0.6 || underWater;
        return new SwimDecision(false, false, bobJump, false);
    }

    /**
     * Handles the execution of the latest Movement
     * State, and offers a Status to the calling class.
     *
     * @return Status
     */
    @Override
    public MovementStatus update() {
        ctx.player().getAbilities().flying = false;
        currentState = updateState(currentState);
        if (MovementHelper.isLiquid(ctx, ctx.playerFeet()) || ctx.player().isInWater()) {
            boolean activelyBreaking = shouldSuppressStallTracker(
                    currentState.getStatus() == MovementStatus.PREPPING,
                    Boolean.TRUE.equals(currentState.getInputStates().get(Input.CLICK_LEFT))
                            || macaloton.getInputOverrideHandler().isInputForcedDown(Input.CLICK_LEFT),
                    !ctx.playerController().hasBrokenBlock()
            );
            SwimDecision swim = evaluateSwimInputs(
                    Macaloton.settings().allowSwimming.value,
                    Macaloton.settings().allowSprint.value,
                    ctx.player().isInWater(),
                    ctx.player().isUnderWater(),
                    ctx.player().isSwimming(),
                    ctx.player().onGround(),
                    currentState.getStatus() == MovementStatus.PREPPING || activelyBreaking,
                    ctx.player().getFoodData().getFoodLevel(),
                    ctx.player().getAirSupply(),
                    ctx.player().getMaxAirSupply(),
                    Macaloton.settings().breathReserveTicks.value,
                    ctx.player().position().y,
                    dest.y,
                    currentState.getStatus());
            BlockStateInterface bsi = new BlockStateInterface(ctx);
            boolean floorSolid = MovementHelper.canWalkOn(
                    bsi,
                    ctx.playerFeet().x,
                    ctx.playerFeet().y - 1,
                    ctx.playerFeet().z);
            net.minecraft.world.level.block.state.BlockState headState = bsi.get0(ctx.playerFeet().above());
            boolean headAir = headState.getFluidState().isEmpty()
                    && MovementHelper.canWalkThrough(bsi, ctx.playerFeet().x, ctx.playerFeet().y + 1, ctx.playerFeet().z, headState);
            boolean shallowOneBlockWater = FlowEscapePlanner.isShallowOneBlockWater(
                    ctx.player().isInWater(),
                    ctx.player().isUnderWater(),
                    ctx.player().onGround(),
                    headAir,
                    floorSolid);
            boolean solidCeilingOverhead = hasSolidCeilingAbove(
                    bsi,
                    ctx.playerFeet().x,
                    ctx.playerFeet().y,
                    ctx.playerFeet().z);
            boolean divingOrOverhang = !shallowOneBlockWater && isDivingOrUnderOverhang(
                    src.y,
                    dest.y,
                    ctx.player().isUnderWater(),
                    solidCeilingOverhead);
            if (shallowOneBlockWater) {
                currentState.setInput(Input.SPRINT, false);
                ctx.player().setSprinting(false);
                currentState.setInput(Input.JUMP, dest.y > src.y && !activelyBreaking);
            } else if (divingOrOverhang && !activelyBreaking && ctx.player().isInWater()) {
                currentState.setInput(Input.JUMP, false);
                currentState.setInput(Input.SPRINT, true);
                currentState.setInput(Input.MOVE_FORWARD, true);
                ctx.player().setSprinting(true);
                if (!currentState.getTarget().hasToForceRotations()) {
                    Rotation toDest = RotationUtils.calcRotationFromVec3d(
                            ctx.playerHead(),
                            new net.minecraft.world.phys.Vec3(dest.x + 0.5, dest.y + 0.4, dest.z + 0.5),
                            ctx.playerRotations());
                    float divePitch = computeOverhangDivePitch(toDest.getPitch());
                    currentState.setTarget(new MovementState.MovementTarget(new Rotation(toDest.getYaw(), divePitch), false));
                }
            } else if (swim.shouldSwim() && !activelyBreaking) {
                currentState.setInput(Input.SPRINT, true);
                ctx.player().setSprinting(true);
                if (swim.applyWaterlinePitch() && !currentState.getTarget().hasToForceRotations()) {
                    holdWaterline(swim.forceJump());
                    preTurnIntoTheBend();
                } else if (swim.forceJump()) {
                    currentState.setInput(Input.JUMP, true);
                }
            } else {
                if (Macaloton.settings().allowSwimming.value && ctx.player().isSwimming()) {
                    currentState.setInput(Input.SPRINT, false);
                    ctx.player().setSprinting(false);
                }
                if (shouldDropJumpForSeafloorAnchor(
                        ctx.player().isInWater(),
                        ctx.player().onGround(),
                        currentState.getStatus() == MovementStatus.PREPPING || activelyBreaking,
                        Macaloton.settings().diveMining.value)) {
                    currentState.setInput(Input.JUMP, false);
                } else if (swim.forceJump() && !activelyBreaking) {
                    currentState.setInput(Input.JUMP, true);
                }
            }
            boolean stallActive = this.underwaterStallTracker.step(
                    !activelyBreaking && currentState.getStatus() == MovementStatus.RUNNING && ctx.player().isInWater() && !shallowOneBlockWater,
                    ctx.player().position().x,
                    ctx.player().position().y,
                    ctx.player().position().z);
            if (stallActive && !activelyBreaking && !currentState.getTarget().hasToForceRotations()) {
                boolean handledFlowEscape = false;
                if (ctx.world() != null) {
                    net.minecraft.world.phys.Vec3 flow = ctx.world().getFluidState(ctx.playerFeet()).getFlow(ctx.world(), ctx.playerFeet());
                    if (Math.hypot(flow.x, flow.z) >= 0.05) {
                        handledFlowEscape = tryFlowCornerPlugOrEscape(bsi, flow.x, flow.z);
                    }
                }
                if (!handledFlowEscape) {
                    Rotation centerRot = RotationUtils.calcRotationFromVec3d(
                            ctx.playerHead(),
                            VecUtils.getBlockPosCenter(dest),
                            ctx.playerRotations());
                    StallRecoveryAction stallAction = computeUnderwaterStallAction(
                            centerRot.getYaw(),
                            centerRot.getPitch(),
                            src.y,
                            dest.y,
                            solidCeilingOverhead);
                    currentState.setTarget(
                            new MovementState.MovementTarget(new Rotation(stallAction.yaw(), stallAction.pitch()), false));
                    currentState.setInput(Input.JUMP, stallAction.forceJump());
                    currentState.setInput(Input.SPRINT, stallAction.forceSprint());
                    currentState.setInput(Input.MOVE_FORWARD, stallAction.forceForward());
                    if (stallAction.forceSprint()) {
                        ctx.player().setSprinting(true);
                    }
                }
            }
        } else {
            this.underwaterStallTracker.reset();
        }
        if (ctx.player().isInWall()) {
            ctx.getSelectedBlock()
                    .ifPresent(pos -> MovementHelper.switchToBestToolFor(ctx, BlockStateInterface.get(ctx, pos)));
            currentState.setInput(Input.CLICK_LEFT, true);
        }

        currentState.getTarget().getRotation().ifPresent(rotation -> macaloton.getLookBehavior().updateTarget(
                rotation,
                currentState.getTarget().hasToForceRotations()));
        macaloton.getInputOverrideHandler().clearAllKeys();
        currentState.getInputStates().forEach((input, forced) -> {
            macaloton.getInputOverrideHandler().setInputForceState(input, forced);
        });
        currentState.getInputStates().clear();

        // If the current status indicates a completed movement
        if (currentState.getStatus().isComplete()) {
            macaloton.getInputOverrideHandler().clearAllKeys();
        }

        return currentState.getStatus();
    }

    private boolean tryFlowCornerPlugOrEscape(BlockStateInterface bsi, double flowX, double flowZ) {
        BetterBlockPos feet = ctx.playerFeet();
        java.util.Set<BlockPos> protectedTargets = new java.util.HashSet<>();
        protectedTargets.add(dest);
        if (positionsToBreak != null) {
            for (BetterBlockPos p : positionsToBreak) {
                if (p != null) {
                    protectedTargets.add(p);
                }
            }
        }
        java.util.List<FlowEscapePlanner.FluidNeighbor> neighbors = new java.util.ArrayList<>();
        int[][] offsets = {
                {0, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1},
                {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}
        };
        for (int[] off : offsets) {
            BlockPos p = new BlockPos(feet.x + off[0], feet.y + off[1], feet.z + off[2]);
            net.minecraft.world.level.block.state.BlockState st = bsi.get0(p);
            net.minecraft.world.level.material.FluidState fs = st.getFluidState();
            boolean isWater = MovementHelper.isWater(st);
            boolean isFlowing = MovementHelper.isFlowing(p.getX(), p.getY(), p.getZ(), st, bsi);
            boolean hasSupport = MovementHelper.canWalkOn(bsi, p.getX(), p.getY() - 1, p.getZ())
                    || MovementHelper.canWalkOn(bsi, p.getX() + 1, p.getY(), p.getZ())
                    || MovementHelper.canWalkOn(bsi, p.getX() - 1, p.getY(), p.getZ())
                    || MovementHelper.canWalkOn(bsi, p.getX(), p.getY(), p.getZ() + 1)
                    || MovementHelper.canWalkOn(bsi, p.getX(), p.getY(), p.getZ() - 1);
            boolean protectedBlk = st.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                    || st.getBlock() instanceof net.minecraft.world.level.block.BaseRailBlock
                    || st.getBlock() instanceof net.minecraft.world.level.block.TorchBlock
                    || MovementHelper.isLava(st);
            neighbors.add(new FlowEscapePlanner.FluidNeighbor(p, isWater, isFlowing, fs.getAmount(), hasSupport, protectedBlk));
        }

        BlockPos plugTarget = FlowEscapePlanner.selectUpstreamPlugTarget(feet, flowX, flowZ, neighbors, protectedTargets);
        boolean canPlug = Macaloton.settings().allowPlugFlowingWater.value
                && Macaloton.settings().allowPlace.value
                && Macaloton.settings().allowPlaceInFluidsFlow.value
                && !MaintenanceProcess.isHotbarLockActive()
                && (macaloton instanceof macaloton.Macaloton impl && impl.getInventoryBehavior().hasGenericThrowaway());

        int perpDx = (int) Math.round(-flowZ / Math.max(0.05, Math.hypot(flowX, flowZ)));
        int perpDz = (int) Math.round(flowX / Math.max(0.05, Math.hypot(flowX, flowZ)));
        boolean hasPerpOpen = (perpDx != 0 || perpDz != 0)
                && MovementHelper.canWalkThrough(bsi, feet.x + perpDx, feet.y, feet.z + perpDz);
        boolean canStepUp = MovementHelper.canWalkThrough(bsi, feet.x, feet.y + 2, feet.z)
                && (MovementHelper.canWalkOn(bsi, feet.x + 1, feet.y, feet.z)
                || MovementHelper.canWalkOn(bsi, feet.x - 1, feet.y, feet.z)
                || MovementHelper.canWalkOn(bsi, feet.x, feet.y, feet.z + 1)
                || MovementHelper.canWalkOn(bsi, feet.x, feet.y, feet.z - 1));

        FlowEscapePlanner.CornerEscapeDecision decision = FlowEscapePlanner.selectCornerEscapeAction(
                flowX, flowZ, plugTarget, canPlug, hasPerpOpen, perpDx, perpDz, canStepUp, false, Macaloton.settings().allowBreak.value);

        if (decision.kind() == FlowEscapePlanner.EscapeKind.PLUG_UPSTREAM && decision.plugTarget() != null) {
            MovementHelper.PlaceResult res = MovementHelper.attemptToPlaceABlock(currentState, macaloton, decision.plugTarget(), false, false);
            if (res == MovementHelper.PlaceResult.READY_TO_PLACE) {
                currentState.setInput(Input.CLICK_RIGHT, true);
                return true;
            }
            if (res == MovementHelper.PlaceResult.ATTEMPTING) {
                return true;
            }
        }
        if (decision.kind() == FlowEscapePlanner.EscapeKind.PERPENDICULAR_STRAFE) {
            BlockPos sideTarget = new BlockPos(feet.x + decision.strafeDx(), feet.y, feet.z + decision.strafeDz());
            Rotation sideRot = RotationUtils.calcRotationFromVec3d(
                    ctx.playerHead(), VecUtils.getBlockPosCenter(sideTarget), ctx.playerRotations());
            currentState.setTarget(new MovementState.MovementTarget(new Rotation(sideRot.getYaw(), 10.0f), false));
            currentState.setInput(Input.MOVE_FORWARD, true);
            currentState.setInput(Input.SPRINT, true);
            return true;
        }
        if (decision.kind() == FlowEscapePlanner.EscapeKind.JUMP_LEDGE) {
            currentState.setInput(Input.JUMP, true);
            currentState.setInput(Input.MOVE_FORWARD, true);
            return true;
        }
        return false;
    }

    /**
     * Where the feet sit below the water surface while swimming along it. The swim
     * pose puts the eye 0.4
     * above the feet and vanilla checks the eye 1/9 below where it really is, so
     * the eye is out of the water
     * (air refills) at any depth below 0.289; the body stays in water (swim state
     * and sprint speed hold)
     * at any depth above 0. This is the middle of that band: head out, shoulders
     * in, as much margin as
     * possible each way
     */
    private static final double WATERLINE_DEPTH = 0.15;

    /**
     * How far above a destination's block the feet aim when that would be higher
     * than the waterline, i.e.
     * climbing out onto land. Below the waterline (a destination on the water
     * itself, or a shore at the
     * same level that step assist handles) the waterline wins
     */
    private static final double DEST_CLEARANCE = 0.3;

    /**
     * Air ticks (of the 300 max) at which a swimmer crawling along the bottom of
     * shallow water stands up to
     * breathe: 5 seconds of margin before drowning damage starts
     */
    private static final int SURFACE_AT_AIR = 100;

    // vanilla swim physics per tick, from LivingEntity.jumpInLiquid, Player.travel
    // and LivingEntity.travel:
    // holding jump adds SWIM_JUMP_BOOST, then vertical speed is pulled toward the
    // look vector's y by
    // SWIM_PULL (SWIM_PULL_STEEP when looking down steeper than SWIM_STEEP_LOOK),
    // then it's scaled by
    // WATER_DRAG_Y. sprinting in water has no gravity at all, which is why swimmers
    // float
    private static final double SWIM_JUMP_BOOST = 0.04;
    private static final double SWIM_PULL = 0.06;
    private static final double SWIM_PULL_STEEP = 0.085;
    private static final double SWIM_STEEP_LOOK = -0.2;
    private static final double WATER_DRAG_Y = 0.8;

    /**
     * Wanted vertical speed per block of height error, and per unit of current
     * vertical speed (damping).
     * Tuned against the vanilla numbers above: no overshoot from any depth, settles
     * within a second, and a
     * couple of degrees of random look offset moves the waterline by about a
     * hundredth of a block
     */
    private static final double WATERLINE_GAIN = 0.3;
    private static final double WATERLINE_DAMPING = 0.9;

    // coast distance in blocks, per block per tick of speed, at water drag 0.8: 1 /
    // (1 - 0.8).
    // the early turn starts when the corner is closer than this
    private static final double WATER_COAST_TICKS = 5;

    /**
     * Holding sprint is what keeps the vanilla swim state alive, so swimming is
     * only on the table when
     * we're actually in water, sprinting is allowed, and we have the hunger to
     * sprint
     */
    private boolean shouldSwim() {
        return evaluateSwimInputs(
                Macaloton.settings().allowSwimming.value,
                Macaloton.settings().allowSprint.value,
                ctx.player().isInWater(),
                ctx.player().isUnderWater(),
                ctx.player().isSwimming(),
                ctx.player().onGround(),
                currentState.getStatus() == MovementStatus.PREPPING,
                ctx.player().getFoodData().getFoodLevel(),
                ctx.player().getAirSupply(),
                ctx.player().getMaxAirSupply(),
                Macaloton.settings().breathReserveTicks.value,
                ctx.player().position().y,
                dest.y,
                currentState.getStatus()).shouldSwim();
    }

    /**
     * Sit exactly on the waterline while swimming: head in the air so we never
     * drown, body in the water
     * so we keep the swim state and its sprint speed.
     * <p>
     * The trick is that with jump held, vanilla's vertical speed settles at a value
     * set purely by the
     * look pitch (about 25 degrees down hovers, level rises, steeper down sinks),
     * so pitch is a smooth
     * throttle instead of the on/off jump key. Cutting the jump key at a depth band
     * is what used to
     * launch us out of the water and bob us back in: the momentum after a jump
     * assisted rise carries four
     * times the last tick's speed
     */
    public static boolean shouldDropJumpForSeafloorAnchor(
            boolean inWater,
            boolean onGround,
            boolean prepping,
            boolean diveMining) {
        return diveMining && inWater && prepping && !onGround;
    }

    public static double computeWaterlineTargetY(
            double surfaceY,
            double feetY,
            int srcY,
            int destY,
            boolean underWater,
            boolean diveMining) {
        if (diveMining && destY < srcY) {
            return destY + 0.1;
        }
        if (underWater && diveMining && destY < surfaceY - 1.5) {
            return destY + 0.15;
        }
        double targetY = Math.max(surfaceY - WATERLINE_DEPTH, destY + DEST_CLEARANCE);
        if (underWater && destY >= Math.floor(feetY)) {
            targetY = Math.max(targetY, feetY + 1.1);
        }
        return targetY;
    }

    private void holdWaterline(boolean allowJump) {
        double feetY = ctx.player().position().y;
        double surfaceY = feetY + ctx.player().getFluidHeight(FluidTags.WATER);
        // the waterline, unless the movement is taking us higher (climbing out onto
        // land) or diving down
        double targetY = computeWaterlineTargetY(
                surfaceY,
                feetY,
                src.y,
                dest.y,
                ctx.player().isUnderWater(),
                Macaloton.settings().diveMining.value);
        double wanted = WATERLINE_GAIN * (targetY - feetY) - WATERLINE_DAMPING * ctx.player().getDeltaMovement().y;
        boolean isVerticalColumn = dest.x == src.x && dest.z == src.z;
        float pitch = clampSwimPitchForWaypoint(pitchForSwimVelocity(wanted), isVerticalColumn);
        if (pitch == ctx.playerRotations().getPitch()) {
            // same convention as RotationUtils.reachable: equal to the current pitch means
            // "don't care"
            pitch += 0.0001F;
        }
        final float swimPitch = pitch;
        boolean centerYaw = needsVerticalShaftCentering(
                ctx.player().position().x,
                ctx.player().position().z,
                dest.x,
                dest.z,
                ctx.player().isInWater(),
                isVerticalColumn || dest.y != src.y);
        if (centerYaw) {
            float yaw = RotationUtils.calcRotationFromVec3d(
                    ctx.playerHead(),
                    VecUtils.getBlockPosCenter(dest),
                    ctx.playerRotations()).getYaw();
            currentState.setTarget(new MovementState.MovementTarget(new Rotation(yaw, swimPitch), false));
        } else {
            currentState.getTarget().getRotation().ifPresent(rotation -> currentState
                    .setTarget(new MovementState.MovementTarget(rotation.withPitch(swimPitch), false)));
        }
        currentState.setInput(Input.JUMP, allowJump);
    }

    /**
     * Water momentum coasts half a block past a bend, taking the 0.6 wide hitbox
     * with it. braking
     * would be the honest fix but vanilla cancels sprint swim the moment W stops
     * counting as forward
     * (LocalPlayer.aiStep), which flickers the whole swim state. so turn early
     * instead: aim at the
     * block after the corner once the coast would reach it, and the momentum is the
     * entry angle
     */
    private void preTurnIntoTheBend() {
        if (!MovementHelper.isWater(BlockStateInterface.get(ctx, dest))) {
            // climbing out onto land wants the speed
            return;
        }
        if (dest.x == src.x && dest.z == src.z) {
            // vertical (pillar, downward), no corner in the horizontal plane
            return;
        }
        IPathExecutor current = macaloton.getPathingBehavior().getCurrent();
        if (current == null) {
            return;
        }
        List<BetterBlockPos> positions = current.getPath().positions();
        int pos = current.getPosition();
        if (pos + 2 >= positions.size()) {
            return; // path is over, nothing to aim the early turn at
        }
        BetterBlockPos next = positions.get(pos + 2);
        double ax = dest.x - src.x;
        double az = dest.z - src.z;
        double bx = next.x - dest.x;
        double bz = next.z - dest.z;
        if (bx == 0 && bz == 0) {
            return; // next leg is vertical (a descend), no corner to cut either
        }
        if (ax * bx + az * bz >= 0.99 * Math.hypot(ax, az) * Math.hypot(bx, bz)) {
            return; // straight chains share their heading exactly, anything else is a corner
        }
        double speed = Math.hypot(ctx.player().getDeltaMovement().x, ctx.player().getDeltaMovement().z);
        double dist = Math.hypot(dest.x + 0.5 - ctx.player().position().x, dest.z + 0.5 - ctx.player().position().z);
        if (dist < speed * WATER_COAST_TICKS) {
            float yaw = RotationUtils
                    .calcRotationFromVec3d(ctx.playerHead(), VecUtils.getBlockPosCenter(next), ctx.playerRotations())
                    .getYaw();
            currentState.getTarget().getRotation().ifPresent(rotation -> currentState
                    .setTarget(new MovementState.MovementTarget(new Rotation(yaw, rotation.getPitch()), false)));
        }
    }

    /**
     * The pitch that, with jump held, makes vanilla settle at the given vertical
     * speed. Clamped to
     * straight up / straight down, which is about +0.31 / -0.14 blocks per tick
     */
    private static float pitchForSwimVelocity(double velocity) {
        double look = lookForSwimVelocity(velocity, SWIM_PULL);
        if (look < SWIM_STEEP_LOOK) {
            // the stronger pull kicks in past this look, so the map is piecewise (and has a
            // small gap
            // right at the threshold, which just pins to the threshold)
            look = Math.min(SWIM_STEEP_LOOK, lookForSwimVelocity(velocity, SWIM_PULL_STEEP));
        }
        look = Math.max(-1, Math.min(1, look));
        // look vector y is -sin(pitch)
        return (float) -Math.toDegrees(Math.asin(look));
    }

    private static double lookForSwimVelocity(double velocity, double pull) {
        // steady state of v = drag * ((1 - pull) * (v + boost) + pull * look), solved
        // for look
        double carry = WATER_DRAG_Y * (1 - pull);
        return (velocity * (1 - carry) - carry * SWIM_JUMP_BOOST) / (WATER_DRAG_Y * pull);
    }

    protected boolean prepared(MovementState state) {
        if (state.getStatus() == MovementStatus.WAITING) {
            return true;
        }
        boolean somethingInTheWay = false;
        for (BetterBlockPos blockPos : positionsToBreak) {
            if (!ctx.world().getEntitiesOfClass(FallingBlockEntity.class, new AABB(0, 0, 0, 1, 1.1, 1).move(blockPos))
                    .isEmpty() && Macaloton.settings().pauseMiningForFallingBlocks.value) {
                return false;
            }
            if (!MovementHelper.canWalkThrough(ctx, blockPos)) { // can't break air, so don't try
                somethingInTheWay = true;
                MovementHelper.switchToBestToolFor(ctx, BlockStateInterface.get(ctx, blockPos));
                Optional<Rotation> reachable = RotationUtils.reachable(ctx, blockPos,
                        ctx.playerController().getBlockReachDistance());
                if (reachable.isPresent()) {
                    Rotation rotTowardsBlock = reachable.get();
                    state.setTarget(new MovementState.MovementTarget(rotTowardsBlock, true));
                    if (ctx.isLookingAt(blockPos) || ctx.playerRotations().isReallyCloseTo(rotTowardsBlock)) {
                        state.setInput(Input.CLICK_LEFT, true);
                    }
                    return false;
                }
                // get rekt minecraft
                // i'm doing it anyway
                // i dont care if theres snow in the way!!!!!!!
                // you dont own me!!!!
                state.setTarget(new MovementState.MovementTarget(RotationUtils.calcRotationFromVec3d(ctx.playerHead(),
                        VecUtils.getBlockPosCenter(blockPos), ctx.playerRotations()), true));
                // don't check selectedblock on this one, this is a fallback when we can't see
                // any face directly, it's intended to be breaking the "incorrect" block
                state.setInput(Input.CLICK_LEFT, true);
                return false;
            }
        }
        if (somethingInTheWay) {
            // There's a block or blocks that we can't walk through, but we have no target
            // rotation to reach any
            // So don't return true, actually set state to unreachable
            state.setStatus(MovementStatus.UNREACHABLE);
            return true;
        }
        return true;
    }

    @Override
    public boolean safeToCancel() {
        return safeToCancel(currentState);
    }

    protected boolean safeToCancel(MovementState currentState) {
        return true;
    }

    @Override
    public BetterBlockPos getSrc() {
        return src;
    }

    @Override
    public BetterBlockPos getDest() {
        return dest;
    }

    @Override
    public void reset() {
        currentState = new MovementState().setStatus(MovementStatus.PREPPING);
    }

    /**
     * Calculate latest movement state. Gets called once a tick.
     *
     * @param state The current state
     * @return The new state
     */
    public MovementState updateState(MovementState state) {
        if (!prepared(state)) {
            return state.setStatus(MovementStatus.PREPPING);
        } else if (state.getStatus() == MovementStatus.PREPPING) {
            state.setStatus(MovementStatus.WAITING);
        }

        if (state.getStatus() == MovementStatus.WAITING) {
            state.setStatus(MovementStatus.RUNNING);
        }

        return state;
    }

    @Override
    public BlockPos getDirection() {
        return getDest().subtract(getSrc());
    }

    public void checkLoadedChunk(CalculationContext context) {
        calculatedWhileLoaded = context.bsi.worldContainsLoadedChunk(dest.x, dest.z);
    }

    @Override
    public boolean calculatedWhileLoaded() {
        return calculatedWhileLoaded;
    }

    @Override
    public void resetBlockCache() {
        toBreakCached = null;
        toPlaceCached = null;
        toWalkIntoCached = null;
    }

    public List<BlockPos> toBreak(BlockStateInterface bsi) {
        if (toBreakCached != null) {
            return toBreakCached;
        }
        List<BlockPos> result = new ArrayList<>();
        for (BetterBlockPos positionToBreak : positionsToBreak) {
            if (!MovementHelper.canWalkThrough(bsi, positionToBreak.x, positionToBreak.y, positionToBreak.z)) {
                result.add(positionToBreak);
            }
        }
        toBreakCached = result;
        return result;
    }

    public List<BlockPos> toPlace(BlockStateInterface bsi) {
        if (toPlaceCached != null) {
            return toPlaceCached;
        }
        List<BlockPos> result = new ArrayList<>();
        if (positionToPlace != null
                && !MovementHelper.canWalkOn(bsi, positionToPlace.x, positionToPlace.y, positionToPlace.z)) {
            result.add(positionToPlace);
        }
        toPlaceCached = result;
        return result;
    }

    public List<BlockPos> toWalkInto(BlockStateInterface bsi) { // overridden by movementdiagonal
        if (toWalkIntoCached == null) {
            toWalkIntoCached = new ArrayList<>();
        }
        return toWalkIntoCached;
    }

    public BlockPos[] toBreakAll() {
        return positionsToBreak;
    }
}
