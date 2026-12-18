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

import macaloton.api.Settings;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class FlowEscapePlannerTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void shallowOneBlockWaterSuppressesSwimAndDeepWaterAllowsIt() {
        assertTrue(FlowEscapePlanner.isShallowOneBlockWater(true, false, true, true, true));
        assertFalse(FlowEscapePlanner.isShallowOneBlockWater(true, true, true, true, true));
        assertFalse(FlowEscapePlanner.isShallowOneBlockWater(true, false, true, false, true));
        assertFalse(FlowEscapePlanner.isShallowOneBlockWater(true, false, false, true, true));
        assertFalse(FlowEscapePlanner.isShallowOneBlockWater(false, false, true, true, true));
    }

    @Test
    public void upstreamPlugSelectsOpposingFlowAndProtectsTargetOre() {
        BlockPos feet = new BlockPos(10, -50, 10);
        BlockPos upstreamWest = new BlockPos(9, -50, 10); // opposes +X flow
        BlockPos downstreamEast = new BlockPos(11, -50, 10); // along +X flow

        List<FlowEscapePlanner.FluidNeighbor> neighbors = List.of(
                new FlowEscapePlanner.FluidNeighbor(upstreamWest, true, true, 7, true, false),
                new FlowEscapePlanner.FluidNeighbor(downstreamEast, true, true, 5, true, false)
        );

        // Flow pushing +X -> upstream is -X (upstreamWest)
        BlockPos chosen = FlowEscapePlanner.selectUpstreamPlugTarget(feet, 0.8, 0.0, neighbors, Set.of());
        assertEquals(upstreamWest, chosen);

        // If upstreamWest is the active target ore block -> refuse to place over it
        BlockPos blocked = FlowEscapePlanner.selectUpstreamPlugTarget(feet, 0.8, 0.0, neighbors, Set.of(upstreamWest));
        assertEquals(null, blocked);
    }

    @Test
    public void cornerTrappedFlowingWaterChoosesPlugOrPerpendicularOrLedgeEscape() {
        BlockPos plug = new BlockPos(9, -50, 10);
        FlowEscapePlanner.CornerEscapeDecision plugFirst = FlowEscapePlanner.selectCornerEscapeAction(
                0.8, 0.0, plug, true, true, 0, 1, true, true, true);
        assertEquals(FlowEscapePlanner.EscapeKind.PLUG_UPSTREAM, plugFirst.kind());
        assertEquals(plug, plugFirst.plugTarget());

        FlowEscapePlanner.CornerEscapeDecision perpFallback = FlowEscapePlanner.selectCornerEscapeAction(
                0.8, 0.0, plug, false, true, 0, 1, true, true, true);
        assertEquals(FlowEscapePlanner.EscapeKind.PERPENDICULAR_STRAFE, perpFallback.kind());
        assertEquals(1, perpFallback.strafeDz());

        FlowEscapePlanner.CornerEscapeDecision ledgeFallback = FlowEscapePlanner.selectCornerEscapeAction(
                0.8, 0.0, null, false, false, 0, 0, true, true, true);
        assertEquals(FlowEscapePlanner.EscapeKind.JUMP_LEDGE, ledgeFallback.kind());

        FlowEscapePlanner.CornerEscapeDecision breakFallback = FlowEscapePlanner.selectCornerEscapeAction(
                0.8, 0.0, null, false, false, 0, 0, false, true, true);
        assertEquals(FlowEscapePlanner.EscapeKind.BREAK_SIDE_DRY, breakFallback.kind());
    }

    @Test
    public void flowResistancePenaltyPenalizesMovingAgainstStrongCurrent() {
        double headwind = FlowEscapePlanner.computeFlowResistancePenalty(-1, 0, 0.8, 0.0, 4.0);
        double perpendicular = FlowEscapePlanner.computeFlowResistancePenalty(0, 1, 0.8, 0.0, 4.0);
        double tailwind = FlowEscapePlanner.computeFlowResistancePenalty(1, 0, 0.8, 0.0, 4.0);
        assertTrue("Headwind should incur positive penalty", headwind > 2.0);
        assertEquals(0.0, perpendicular, 1e-6);
        assertEquals(0.0, tailwind, 1e-6);
        assertNotNull(FlowEscapePlanner.EscapeKind.PLUG_UPSTREAM);
    }
}
