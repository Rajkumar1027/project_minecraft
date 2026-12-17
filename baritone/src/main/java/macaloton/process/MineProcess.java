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
import macaloton.api.MacalotonAPI;
import macaloton.api.pathing.goals.*;
import macaloton.api.process.IMineProcess;
import macaloton.api.process.PathingCommand;
import macaloton.api.process.PathingCommandType;
import macaloton.api.utils.*;
import macaloton.api.utils.input.Input;
import macaloton.cache.CachedChunk;
import macaloton.pathing.movement.CalculationContext;
import macaloton.pathing.movement.MovementHelper;
import macaloton.utils.MacalotonProcessHelper;
import macaloton.utils.BlockStateInterface;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;
import java.util.stream.Collectors;

import static macaloton.api.pathing.movement.ActionCosts.COST_INF;

/**
 * Mine blocks of a certain type
 *
 * @author leijurv
 */
public final class MineProcess extends MacalotonProcessHelper implements IMineProcess {

    public record ResumeSnapshot(
            int quantity,
            BlockOptionalMetaLookup filter,
            List<BlockOptionalMeta> priorityTiers,
            List<BlockPos> knownOreLocations,
            List<BlockPos> blacklist,
            BlockPos branchPoint,
            GoalRunAway branchPointRunaway
    ) {
        public ResumeSnapshot(int quantity, BlockOptionalMetaLookup filter, List<BlockOptionalMeta> priorityTiers) {
            this(quantity, filter, priorityTiers, List.of(), List.of(), null, null);
        }

        public String describe() {
            if (priorityTiers != null && !priorityTiers.isEmpty()) {
                return priorityTiers.stream()
                        .map(MineProcess::shortBlockId)
                        .collect(Collectors.joining(" > "));
            }
            if (filter != null && filter.blocks() != null && !filter.blocks().isEmpty()) {
                return filter.blocks().stream()
                        .map(MineProcess::shortBlockId)
                        .collect(Collectors.joining(", "));
            }
            return "none";
        }
    }

    public static String shortBlockId(BlockOptionalMeta bom) {
        if (bom == null || bom.getBlock() == null) {
            return "unknown";
        }
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(bom.getBlock()).getPath();
    }

    private BlockOptionalMetaLookup filter;
    private List<BlockOptionalMeta> priorityTiers = List.of();
    private List<BlockPos> knownOreLocations;
    private List<BlockPos> blacklist; // inaccessible
    private Map<BlockPos, Long> anticipatedDrops;
    private BlockPos branchPoint;
    private GoalRunAway branchPointRunaway;
    private int desiredQuantity;
    private int tickCount;
    private int consecutiveCalcFailures;
    private int emptyRescanCount;

    public MineProcess(Macaloton macaloton) {
        super(macaloton);
    }

    public BlockOptionalMetaLookup getFilter() {
        return filter;
    }

    public List<BlockOptionalMeta> getPriorityTiers() {
        return priorityTiers;
    }

    public ResumeSnapshot captureResumeSnapshot() {
        if (this.filter == null) {
            return null;
        }
        return new ResumeSnapshot(
                this.desiredQuantity,
                this.filter,
                List.copyOf(this.priorityTiers),
                this.knownOreLocations == null ? List.of() : List.copyOf(this.knownOreLocations),
                this.blacklist == null ? List.of() : List.copyOf(this.blacklist),
                this.branchPoint,
                this.branchPointRunaway
        );
    }

    public ResumeSnapshot suspendForMaintenance() {
        ResumeSnapshot snapshot = captureResumeSnapshot();
        this.filter = null;
        return snapshot;
    }

    public void resumeFromSnapshot(ResumeSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        boolean hasWarmState = snapshot.knownOreLocations() != null && !snapshot.knownOreLocations().isEmpty();
        if (hasWarmState) {
            this.priorityTiers = snapshot.priorityTiers() == null ? List.of() : List.copyOf(snapshot.priorityTiers());
            this.filter = expandFilterForKelp(snapshot.filter());
            this.desiredQuantity = snapshot.quantity();
            this.knownOreLocations = new ArrayList<>(snapshot.knownOreLocations());
            this.blacklist = snapshot.blacklist() == null ? new ArrayList<>() : new ArrayList<>(snapshot.blacklist());
            this.branchPoint = snapshot.branchPoint();
            this.branchPointRunaway = snapshot.branchPointRunaway();
            this.anticipatedDrops = new HashMap<>();
            this.consecutiveCalcFailures = 0;
            this.emptyRescanCount = 0;
            return;
        }
        if (snapshot.priorityTiers() != null && snapshot.priorityTiers().size() >= 2) {
            minePriority(snapshot.quantity(), snapshot.priorityTiers());
        } else {
            mine(snapshot.quantity(), snapshot.filter());
        }
    }

    @Override
    public boolean isActive() {
        return filter != null;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (ctx.player() == null || ctx.world() == null) {
            return null;
        }
        if (desiredQuantity > 0) {
            int curr = ctx.player().getInventory().getNonEquipmentItems().stream()
                    .filter(stack -> filter.has(stack))
                    .mapToInt(ItemStack::getCount).sum();
            if (curr >= desiredQuantity) {
                logDirect("Have " + curr + " valid items");
                cancel();
                return null;
            }
        }
        if (calcFailed) {
            this.consecutiveCalcFailures++;
            if (!knownOreLocations.isEmpty() && Macaloton.settings().blacklistClosestOnFailure.value) {
                logDirect("Unable to find any path to " + filter + ", blacklisting presumably unreachable closest instance...");
                if (Macaloton.settings().notificationOnMineFail.value) {
                    logNotification("Unable to find any path to " + filter + ", blacklisting presumably unreachable closest instance...", true);
                }
                knownOreLocations.stream().min(Comparator.comparingDouble(ctx.playerFeet()::distSqr)).ifPresent(blacklist::add);
                knownOreLocations.removeIf(blacklist::contains);
            }
            if (knownOreLocations.isEmpty()) {
                if (this.consecutiveCalcFailures == 2 && !blacklist.isEmpty()) {
                    blacklist.clear();
                }
                if (this.consecutiveCalcFailures <= 3) {
                    rescan(new ArrayList<>(), new CalculationContext(macaloton, true));
                }
                if (knownOreLocations.isEmpty() && !Macaloton.settings().exploreForBlocks.value && this.consecutiveCalcFailures >= 3) {
                    logDirect("Unable to find any path to " + filter + ", canceling mine");
                    if (Macaloton.settings().notificationOnMineFail.value) {
                        logNotification("Unable to find any path to " + filter + ", canceling mine", true);
                    }
                    cancel();
                    return null;
                }
            }
        } else if (!knownOreLocations.isEmpty()) {
            this.consecutiveCalcFailures = 0;
        }

        updateLoucaSystem();
        int mineGoalUpdateInterval = Macaloton.settings().mineGoalUpdateInterval.value;
        List<BlockPos> curr = new ArrayList<>(knownOreLocations);
        // rescan does nothing in legit mode, so don't copy the chunk provider and spin up a thread for it to do nothing
        if (mineGoalUpdateInterval != 0 && tickCount++ % mineGoalUpdateInterval == 0 && !Macaloton.settings().legitMine.value) { // big brain
            CalculationContext context = new CalculationContext(macaloton, true);
            Macaloton.getExecutor().execute(() -> rescan(curr, context));
        }
        if (Macaloton.settings().legitMine.value) {
            if (!addNearby()) {
                cancel();
                return null;
            }
        }
        Optional<BlockPos> shaft = curr.stream()
                .filter(pos -> pos.getX() == ctx.playerFeet().getX() && pos.getZ() == ctx.playerFeet().getZ())
                .filter(pos -> pos.getY() >= ctx.playerFeet().getY())
                .filter(pos -> !(BlockStateInterface.get(ctx, pos).getBlock() instanceof AirBlock)) // after breaking a block, it takes mineGoalUpdateInterval ticks for it to actually update this list =(
                .min(Comparator.comparingDouble(ctx.playerFeet().above()::distSqr));
        macaloton.getInputOverrideHandler().clearAllKeys();
        if (shaft.isPresent() && ctx.player().onGround()) {
            BlockPos pos = shaft.get();
            BlockState state = macaloton.bsi.get0(pos);
            if (!MovementHelper.avoidBreaking(macaloton.bsi, pos.getX(), pos.getY(), pos.getZ(), state)) {
                Optional<Rotation> rot = RotationUtils.reachable(ctx, pos);
                if (rot.isPresent() && isSafeToCancel) {
                    macaloton.getLookBehavior().updateTarget(rot.get(), true);
                    MovementHelper.switchToBestToolFor(ctx, ctx.world().getBlockState(pos));
                    if (ctx.isLookingAt(pos) || ctx.playerRotations().isReallyCloseTo(rot.get())) {
                        macaloton.getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, true);
                    }
                    return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
                }
            }
        }
        PathingCommand command = updateGoal();
        if (command == null) {
            // none in range
            // maybe say something in chat? (ahem impact)
            cancel();
            return null;
        }
        return command;
    }


    private void updateLoucaSystem() {
        Map<BlockPos, Long> copy = new HashMap<>(anticipatedDrops);
        ctx.getSelectedBlock().ifPresent(pos -> {
            if (knownOreLocations.contains(pos)) {
                copy.put(pos, System.currentTimeMillis() + Macaloton.settings().mineDropLoiterDurationMSThanksLouca.value);
            }
        });
        // elaborate dance to avoid concurrentmodificationexcepption since rescan thread reads this
        // don't want to slow everything down with a gross lock do we now
        for (BlockPos pos : anticipatedDrops.keySet()) {
            if (copy.get(pos) < System.currentTimeMillis()) {
                copy.remove(pos);
            }
        }
        anticipatedDrops = copy;
    }

    @Override
    public void onLostControl() {
        mine(0, (BlockOptionalMetaLookup) null);
    }

    @Override
    public String displayName0() {
        return "Mine " + filter;
    }

    private PathingCommand updateGoal() {
        BlockOptionalMetaLookup filter = filterFilter();
        if (filter == null) {
            return null;
        }

        boolean legit = Macaloton.settings().legitMine.value;
        List<BlockPos> locs = knownOreLocations;
        if (!locs.isEmpty()) {
            CalculationContext context = new CalculationContext(macaloton);
            List<BlockPos> dropped = droppedItemsScan();
            List<BlockPos> locs2 = prune(context, new ArrayList<>(locs), filter, Macaloton.settings().mineMaxOreLocationsCount.value, blacklist, dropped);
            knownOreLocations = locs2;
            List<BlockPos> goalLocs = locs2;
            if (this.priorityTiers.size() >= 2 && Macaloton.settings().minePriorityMode.value) {
                goalLocs = filterByPriorityTiers(context, locs2, dropped);
            }
            if (!goalLocs.isEmpty()) {
                final List<BlockPos> targetLocs = goalLocs;
                Goal goal = new GoalComposite(targetLocs.stream().map(loc -> coalesce(loc, targetLocs, context)).toArray(Goal[]::new));
                return new PathingCommand(goal, legit ? PathingCommandType.FORCE_REVALIDATE_GOAL_AND_PATH : PathingCommandType.REVALIDATE_GOAL_AND_PATH);
            }
        }
        // we don't know any ore locations at the moment
        if (!legit && !Macaloton.settings().exploreForBlocks.value) {
            return null;
        }
        // only when we should explore for blocks or are in legit mode we do this
        int y = Macaloton.settings().legitMineYLevel.value;
        if (branchPoint == null) {
            /*if (!macaloton.getPathingBehavior().isPathing() && playerFeet().y == y) {
                // cool, path is over and we are at desired y
                branchPoint = playerFeet();
                branchPointRunaway = null;
            } else {
                return new GoalYLevel(y);
            }*/
            branchPoint = ctx.playerFeet();
        }
        // TODO shaft mode, mine 1x1 shafts to either side
        // TODO also, see if the GoalRunAway with maintain Y at 11 works even from the surface
        if (branchPointRunaway == null) {
            branchPointRunaway = new GoalRunAway(1, y, branchPoint) {
                @Override
                public boolean isInGoal(int x, int y, int z) {
                    return false;
                }

                @Override
                public double heuristic() {
                    return Double.NEGATIVE_INFINITY;
                }
            };
        }
        return new PathingCommand(branchPointRunaway, PathingCommandType.REVALIDATE_GOAL_AND_PATH);
    }

    private void rescan(List<BlockPos> already, CalculationContext context) {
        if (context == null || ctx.world() == null || ctx.player() == null) {
            return;
        }
        BlockOptionalMetaLookup filter = filterFilter();
        if (filter == null) {
            return;
        }
        if (Macaloton.settings().legitMine.value) {
            return;
        }
        List<BlockPos> dropped = droppedItemsScan();
        List<BlockPos> locs = searchWorld(context, filter, Macaloton.settings().mineMaxOreLocationsCount.value, already, blacklist, dropped);
        locs.addAll(dropped);
        if (locs.isEmpty() && !Macaloton.settings().exploreForBlocks.value) {
            this.emptyRescanCount++;
            if (this.emptyRescanCount >= 3 && already.isEmpty()) {
                knownOreLocations = new ArrayList<>();
                return;
            }
        } else {
            this.emptyRescanCount = 0;
        }
        knownOreLocations = locs;
    }

    private boolean internalMiningGoal(BlockPos pos, CalculationContext context, List<BlockPos> locs) {
        // Here, BlockStateInterface is used because the position may be in a cached chunk (the targeted block is one that is kept track of)
        if (locs.contains(pos)) {
            return true;
        }
        BlockState state = context.bsi.get0(pos);
        if (Macaloton.settings().internalMiningAirException.value && state.getBlock() instanceof AirBlock) {
            return true;
        }
        return filter.has(state) && plausibleToBreak(context, pos);
    }

    private Goal coalesce(BlockPos loc, List<BlockPos> locs, CalculationContext context) {
        Block targetBlock = context.get(loc.getX(), loc.getY(), loc.getZ()).getBlock();
        if (targetBlock == Blocks.KELP || targetBlock == Blocks.KELP_PLANT
                || targetBlock == Blocks.SEAGRASS || targetBlock == Blocks.TALL_SEAGRASS) {
            return new GoalBlock(loc);
        }
        boolean submergedTarget = context.diveMining
                && (MovementHelper.isWater(context.get(loc.above()))
                || MovementHelper.isWater(context.get(loc.north()))
                || MovementHelper.isWater(context.get(loc.south()))
                || MovementHelper.isWater(context.get(loc.east()))
                || MovementHelper.isWater(context.get(loc.west())));
        if (submergedTarget) {
            return new GoalTwoBlocks(loc);
        }
        boolean assumeVerticalShaftMine = !(macaloton.bsi.get0(loc.above()).getBlock() instanceof FallingBlock);
        if (!Macaloton.settings().forceInternalMining.value) {
            if (assumeVerticalShaftMine) {
                // we can get directly below the block
                return new GoalThreeBlocks(loc);
            } else {
                // we need to get feet or head into the block
                return new GoalTwoBlocks(loc);
            }
        }
        boolean upwardGoal = internalMiningGoal(loc.above(), context, locs);
        boolean downwardGoal = internalMiningGoal(loc.below(), context, locs);
        boolean doubleDownwardGoal = internalMiningGoal(loc.below(2), context, locs);
        if (upwardGoal == downwardGoal) { // symmetric
            if (doubleDownwardGoal && assumeVerticalShaftMine) {
                // we have a checkerboard like pattern
                // this one, and the one two below it
                // therefore it's fine to path to immediately below this one, since your feet will be in the doubleDownwardGoal
                // but only if assumeVerticalShaftMine
                return new GoalThreeBlocks(loc);
            } else {
                // this block has nothing interesting two below, but is symmetric vertically so we can get either feet or head into it
                return new GoalTwoBlocks(loc);
            }
        }
        if (upwardGoal) {
            // downwardGoal known to be false
            // ignore the gap then potential doubleDownward, because we want to path feet into this one and head into upwardGoal
            return new GoalBlock(loc);
        }
        // upwardGoal known to be false, downwardGoal known to be true
        if (doubleDownwardGoal && assumeVerticalShaftMine) {
            // this block and two below it are goals
            // path into the center of the one below, because that includes directly below this one
            return new GoalTwoBlocks(loc.below());
        }
        // upwardGoal false, downwardGoal true, doubleDownwardGoal false
        // just this block and the one immediately below, no others
        return new GoalBlock(loc.below());
    }

    private static class GoalThreeBlocks extends GoalTwoBlocks {

        public GoalThreeBlocks(BlockPos pos) {
            super(pos);
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            return x == this.x && (y == this.y || y == this.y - 1 || y == this.y - 2) && z == this.z;
        }

        @Override
        public double heuristic(int x, int y, int z) {
            int xDiff = x - this.x;
            int yDiff = y - this.y;
            int zDiff = z - this.z;
            return GoalBlock.calculate(xDiff, yDiff < -1 ? yDiff + 2 : yDiff == -1 ? 0 : yDiff, zDiff);
        }

        @Override
        public boolean equals(Object o) {
            return super.equals(o);
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 393857768;
        }

        @Override
        public String toString() {
            return String.format(
                    "GoalThreeBlocks{x=%s,y=%s,z=%s}",
                    SettingsUtil.maybeCensor(x),
                    SettingsUtil.maybeCensor(y),
                    SettingsUtil.maybeCensor(z)
            );
        }
    }

    public List<BlockPos> droppedItemsScan() {
        if (!Macaloton.settings().mineScanDroppedItems.value || !(ctx.world() instanceof ClientLevel clientLevel)) {
            return Collections.emptyList();
        }
        List<BlockPos> ret = new ArrayList<>();
        try {
            for (Entity entity : clientLevel.entitiesForRendering()) {
                if (entity instanceof ItemEntity ei && filter != null && filter.has(ei.getItem())) {
                    ret.add(entity.blockPosition());
                }
            }
        } catch (Throwable ignored) {
            // Concurrent entity list mutation from background rescan
        }
        ret.addAll(anticipatedDrops.keySet());
        return ret;
    }

    public static List<BlockPos> searchWorld(CalculationContext ctx, BlockOptionalMetaLookup filter, int max, List<BlockPos> alreadyKnown, List<BlockPos> blacklist, List<BlockPos> dropped) {
        List<BlockPos> locs = new ArrayList<>();
        List<Block> untracked = new ArrayList<>();
        for (BlockOptionalMeta bom : filter.blocks()) {
            Block block = bom.getBlock();
            if (CachedChunk.BLOCKS_TO_KEEP_TRACK_OF.contains(block)) {
                BetterBlockPos pf = ctx.macaloton.getPlayerContext().playerFeet();

                // maxRegionDistanceSq 2 means adjacent directly or adjacent diagonally; nothing further than that
                locs.addAll(ctx.worldData.getCachedWorld().getLocationsOf(
                        BlockUtils.blockToString(block),
                        Macaloton.settings().maxCachedWorldScanCount.value,
                        pf.x,
                        pf.z,
                        2
                ));
            } else {
                untracked.add(block);
            }
        }

        locs = prune(ctx, locs, filter, max, blacklist, dropped);

        if (!untracked.isEmpty() || (Macaloton.settings().extendCacheOnThreshold.value && locs.size() < max)) {
            locs.addAll(MacalotonAPI.getProvider().getWorldScanner().scanChunkRadius(
                    ctx.getMacaloton().getPlayerContext(),
                    filter,
                    max,
                    10,
                    32
            )); // maxSearchRadius is NOT sq
        }

        locs.addAll(alreadyKnown);

        return prune(ctx, locs, filter, max, blacklist, dropped);
    }

    private boolean addNearby() {
        List<BlockPos> dropped = droppedItemsScan();
        knownOreLocations.addAll(dropped);
        BlockPos playerFeet = ctx.playerFeet();
        BlockStateInterface bsi = new BlockStateInterface(ctx);


        BlockOptionalMetaLookup filter = filterFilter();
        if (filter == null) {
            return false;
        }

        int searchDist = 10;
        double fakedBlockReachDistance = 20; // at least 10 * sqrt(3) with some extra space to account for positioning within the block
        // ores we already know about were getting raytraced again every tick (up to 7 rays each) just to be added a
        // second time and deduplicated by prune. longs because BetterBlockPos and BlockPos don't agree on hashCode
        LongOpenHashSet alreadyKnown = new LongOpenHashSet();
        for (BlockPos known : knownOreLocations) {
            alreadyKnown.add(known.asLong());
        }
        for (int x = playerFeet.getX() - searchDist; x <= playerFeet.getX() + searchDist; x++) {
            for (int y = playerFeet.getY() - searchDist; y <= playerFeet.getY() + searchDist; y++) {
                for (int z = playerFeet.getZ() - searchDist; z <= playerFeet.getZ() + searchDist; z++) {
                    // crucial to only add blocks we can see because otherwise this
                    // is an x-ray and it'll get caught
                    if (filter.has(bsi.get0(x, y, z)) && !alreadyKnown.contains(BlockPos.asLong(x, y, z))) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if ((Macaloton.settings().legitMineIncludeDiagonals.value && knownOreLocations.stream().anyMatch(ore -> ore.distSqr(pos) <= 2 /* sq means this is pytha dist <= sqrt(2) */)) || RotationUtils.reachable(ctx, pos, fakedBlockReachDistance).isPresent()) {
                            knownOreLocations.add(pos);
                        }
                    }
                }
            }
        }
        knownOreLocations = prune(new CalculationContext(macaloton), knownOreLocations, filter, Macaloton.settings().mineMaxOreLocationsCount.value, blacklist, dropped);
        return true;
    }

    private static List<BlockPos> prune(CalculationContext ctx, List<BlockPos> locs2, BlockOptionalMetaLookup filter, int max, List<BlockPos> blacklist, List<BlockPos> dropped) {
        dropped.removeIf(drop -> {
            for (BlockPos pos : locs2) {
                if (pos.distSqr(drop) <= 9 && filter.has(ctx.get(pos.getX(), pos.getY(), pos.getZ())) && MineProcess.plausibleToBreak(ctx, pos)) { // TODO maybe drop also has to be supported? no lava below?
                    return true;
                }
            }
            return false;
        });
        boolean resolveKelp = hasKelpTarget(filter) && ctx.bsi != null;
        List<BlockPos> locs = locs2
                .stream()
                .map(pos -> resolveKelp && ctx.bsi.worldContainsLoadedChunk(pos.getX(), pos.getZ())
                        ? resolveKelpBase(ctx.bsi, pos)
                        : pos)
                .distinct()

                // remove any that are within loaded chunks that aren't actually what we want
                .filter(pos -> !ctx.bsi.worldContainsLoadedChunk(pos.getX(), pos.getZ()) || filter.has(ctx.get(pos.getX(), pos.getY(), pos.getZ())) || dropped.contains(pos))

                // remove any that are implausible to mine (encased in bedrock, or touching lava)
                .filter(pos -> MineProcess.plausibleToBreak(ctx, pos))

                .filter(pos -> {
                    if (Macaloton.settings().allowOnlyExposedOres.value) {
                        return isNextToAir(ctx, pos);
                    } else {
                        return true;
                    }
                })

                .filter(pos -> pos.getY() >= Macaloton.settings().minYLevelWhileMining.value + ctx.world.dimensionType().minY())

                .filter(pos -> pos.getY() <= Macaloton.settings().maxYLevelWhileMining.value)

                .filter(pos -> !blacklist.contains(pos))

                .sorted(Comparator.comparingDouble(ctx.getMacaloton().getPlayerContext().player().blockPosition()::distSqr))
                .collect(Collectors.toList());

        if (locs.size() > max) {
            return locs.subList(0, max);
        }
        return locs;
    }

    public static boolean isNextToAir(CalculationContext ctx, BlockPos pos) {
        int radius = Macaloton.settings().allowOnlyExposedOresDistance.value;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) <= radius
                            && MovementHelper.isTransparent(ctx.getBlock(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }


    public static boolean plausibleToBreak(CalculationContext ctx, BlockPos pos) {
        BlockState state = ctx.bsi.get0(pos);
        if (MovementHelper.getMiningDurationTicks(ctx, pos.getX(), pos.getY(), pos.getZ(), state, true) >= COST_INF) {
            return false;
        }
        if (MovementHelper.avoidBreaking(ctx, pos.getX(), pos.getY(), pos.getZ(), state)) {
            return false;
        }

        // bedrock above and below makes it implausible, otherwise we're good
        return !(ctx.bsi.get0(pos.above()).getBlock() == Blocks.BEDROCK && ctx.bsi.get0(pos.below()).getBlock() == Blocks.BEDROCK);
    }

    @Override
    public void mineByName(int quantity, String... blocks) {
        mine(quantity, new BlockOptionalMetaLookup(blocks));
    }

    private static boolean hasKelpTarget(BlockOptionalMetaLookup filter) {
        if (filter == null || filter.blocks() == null) {
            return false;
        }
        for (BlockOptionalMeta bom : filter.blocks()) {
            if (bom != null && (bom.getBlock() == Blocks.KELP || bom.getBlock() == Blocks.KELP_PLANT)) {
                return true;
            }
        }
        return false;
    }

    public static BlockPos resolveKelpBase(BlockStateInterface bsi, BlockPos pos) {
        if (bsi == null || pos == null) {
            return pos;
        }
        if (!bsi.worldContainsLoadedChunk(pos.getX(), pos.getZ())) {
            return pos;
        }
        Block block = bsi.get0(pos).getBlock();
        if (block != Blocks.KELP && block != Blocks.KELP_PLANT) {
            return pos;
        }
        BlockPos cursor = pos;
        while (cursor.getY() > bsi.minY) {
            Block below = bsi.get0(cursor.getX(), cursor.getY() - 1, cursor.getZ()).getBlock();
            if (below == Blocks.KELP_PLANT || below == Blocks.KELP) {
                cursor = cursor.below();
            } else {
                break;
            }
        }
        return cursor;
    }

    public static BlockOptionalMetaLookup expandFilterForKelp(BlockOptionalMetaLookup filter) {
        if (filter == null || filter.blocks() == null || filter.blocks().isEmpty()) {
            return filter;
        }
        boolean hasKelp = false;
        boolean hasKelpPlant = false;
        for (BlockOptionalMeta bom : filter.blocks()) {
            if (bom == null) {
                continue;
            }
            if (bom.getBlock() == Blocks.KELP) {
                hasKelp = true;
            } else if (bom.getBlock() == Blocks.KELP_PLANT) {
                hasKelpPlant = true;
            }
        }
        if (!hasKelp || hasKelpPlant) {
            return filter;
        }
        List<BlockOptionalMeta> expanded = new ArrayList<>(filter.blocks());
        expanded.add(new BlockOptionalMeta(Blocks.KELP_PLANT));
        return new BlockOptionalMetaLookup(expanded.toArray(new BlockOptionalMeta[0]));
    }

    private List<BlockPos> filterByPriorityTiers(CalculationContext context, List<BlockPos> locs, List<BlockPos> dropped) {
        List<BlockPos> p1Locs = new ArrayList<>();
        List<BlockPos> p2Locs = new ArrayList<>();
        List<BlockPos> p3Locs = new ArrayList<>();
        BlockOptionalMeta p1 = this.priorityTiers.get(0);
        BlockOptionalMeta p2 = this.priorityTiers.size() > 1 ? this.priorityTiers.get(1) : null;
        BlockOptionalMeta p3 = this.priorityTiers.size() > 2 ? this.priorityTiers.get(2) : null;

        for (BlockPos pos : locs) {
            if (dropped.contains(pos)) {
                p1Locs.add(pos);
                continue;
            }
            BlockState state = context.get(pos.getX(), pos.getY(), pos.getZ());
            if (p1 != null && p1.matches(state)) {
                p1Locs.add(pos);
            } else if (p2 != null && p2.matches(state)) {
                p2Locs.add(pos);
            } else if (p3 != null && p3.matches(state)) {
                p3Locs.add(pos);
            }
        }
        return selectPriorityTargets(
                p1Locs,
                p2Locs,
                p3Locs,
                ctx.playerFeet(),
                Macaloton.settings().mineOpportunisticRadius.value
        );
    }

    public static List<BlockPos> selectPriorityTargets(
            List<BlockPos> p1Locs,
            List<BlockPos> p2Locs,
            List<BlockPos> p3Locs,
            BlockPos playerPos,
            int opportunisticRadius
    ) {
        if (p1Locs != null && !p1Locs.isEmpty()) {
            return p1Locs;
        }
        int radius = Math.max(0, opportunisticRadius);
        double radiusSq = (double) radius * (double) radius;
        if (p2Locs != null && !p2Locs.isEmpty() && playerPos != null) {
            List<BlockPos> nearbyP2 = p2Locs.stream()
                    .filter(pos -> pos.distSqr(playerPos) <= radiusSq)
                    .sorted(Comparator.comparingDouble(playerPos::distSqr))
                    .collect(Collectors.toList());
            if (!nearbyP2.isEmpty()) {
                return nearbyP2;
            }
        }
        if (p3Locs != null && !p3Locs.isEmpty() && playerPos != null) {
            List<BlockPos> nearbyP3 = p3Locs.stream()
                    .filter(pos -> pos.distSqr(playerPos) <= radiusSq)
                    .sorted(Comparator.comparingDouble(playerPos::distSqr))
                    .collect(Collectors.toList());
            if (!nearbyP3.isEmpty()) {
                return nearbyP3;
            }
        }
        return List.of();
    }

    public void minePriority(int quantity, List<BlockOptionalMeta> tiers) {
        if (tiers == null || tiers.isEmpty()) {
            mine(quantity, (BlockOptionalMetaLookup) null);
            return;
        }
        List<BlockOptionalMeta> distinct = new ArrayList<>();
        for (BlockOptionalMeta bom : tiers) {
            if (bom != null && !distinct.contains(bom)) {
                distinct.add(bom);
                if (distinct.size() == 3) {
                    break;
                }
            }
        }
        if (distinct.size() < 2) {
            mine(quantity, new BlockOptionalMetaLookup(distinct, Macaloton.settings().mineDropsConsiderSilkTouch.value));
            return;
        }
        this.priorityTiers = List.copyOf(distinct);
        mineInternal(quantity, new BlockOptionalMetaLookup(distinct, Macaloton.settings().mineDropsConsiderSilkTouch.value), false);
    }

    @Override
    public void mine(int quantity, BlockOptionalMetaLookup filter) {
        mineInternal(quantity, filter, true);
    }

    private void mineInternal(int quantity, BlockOptionalMetaLookup filter, boolean clearPriorityTiers) {
        if (clearPriorityTiers) {
            this.priorityTiers = List.of();
        }
        this.filter = expandFilterForKelp(filter);
        if (this.filterFilter() == null) {
            this.filter = null;
            this.priorityTiers = List.of();
        }
        this.desiredQuantity = quantity;
        this.knownOreLocations = new ArrayList<>();
        this.blacklist = new ArrayList<>();
        this.branchPoint = null;
        this.branchPointRunaway = null;
        this.anticipatedDrops = new HashMap<>();
        this.consecutiveCalcFailures = 0;
        this.emptyRescanCount = 0;
        if (this.filter != null) {
            rescan(new ArrayList<>(), new CalculationContext(macaloton));
        }
    }

    private BlockOptionalMetaLookup filterFilter() {
        if (this.filter == null) {
            return null;
        }
        if (!Macaloton.settings().allowBreak.value) {
            BlockOptionalMetaLookup f = new BlockOptionalMetaLookup(this.filter.blocks()
                    .stream()
                    .filter(e -> Macaloton.settings().allowBreakAnyway.value.contains(e.getBlock()))
                    .toArray(BlockOptionalMeta[]::new));
            if (f.blocks().isEmpty()) {
                logDirect("Unable to mine when allowBreak is false and target block is not in allowBreakAnyway!");
                return null;
            }
            return f;
        }
        return filter;
    }
}
