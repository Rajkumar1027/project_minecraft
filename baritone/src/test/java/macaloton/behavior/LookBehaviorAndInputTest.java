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

package macaloton.behavior;

import macaloton.api.utils.IInputOverrideHandler;
import macaloton.api.utils.Rotation;
import macaloton.api.utils.input.Input;
import macaloton.utils.PlayerMovementInput;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LookBehaviorAndInputTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class StubInputOverrideHandler implements IInputOverrideHandler {
        private final Map<Input, Boolean> forced = new EnumMap<>(Input.class);

        @Override
        public boolean isInputForcedDown(Input input) {
            return input != null && this.forced.getOrDefault(input, false);
        }

        @Override
        public void setInputForceState(Input input, boolean forced) {
            this.forced.put(input, forced);
        }

        @Override
        public void clearAllKeys() {
            this.forced.clear();
        }
    }

    @Test
    public void headlessTickProgressionWithoutPhysicalInputWithSmoothLook() {
        final boolean smoothLook = true;
        final int smoothLookTicks = 10;
        final boolean freeLook = false;

        StubInputOverrideHandler inputHandler = new StubInputOverrideHandler();
        inputHandler.setInputForceState(Input.MOVE_FORWARD, true);
        inputHandler.setInputForceState(Input.SPRINT, true);

        // Even before LocalPlayer.aiStep() invokes input.tick(), PlayerMovementInput must expose active inputs on tick 0
        PlayerMovementInput movementInput = new PlayerMovementInput(inputHandler);
        assertTrue("Synthetic forward impulse must be active without physical W press", movementInput.hasForwardImpulse());
        assertTrue(movementInput.keyPresses.forward());
        assertTrue(movementInput.keyPresses.sprint());
        assertEquals(1.0f, movementInput.getMoveVector().y, 1e-5f);

        // Diagonal synthetic input normalizes vector cleanly just like KeyboardInput
        inputHandler.setInputForceState(Input.MOVE_LEFT, true);
        movementInput.tick();
        assertTrue(movementInput.keyPresses.left());
        assertEquals(1.0f, movementInput.getMoveVector().length(), 1e-5f);

        LookBehavior.SmoothLookController controller = new LookBehavior.SmoothLookController();
        float visualYaw = 175.0f;
        float visualPitch = 0.0f;
        Rotation target = new Rotation(-175.0f, 32.04f); // +10 deg across the +-180 seam, sub-pixel pitch fraction

        // Simulate 10 ticks of zero physical mouse/keyboard input under smoothLook=true, freeLook=false
        for (int tick = 0; tick < smoothLookTicks; tick++) {
            Rotation prevVisual = new Rotation(visualYaw, visualPitch);
            Rotation effectiveBeforePre = controller.getEffectiveRotation(freeLook).orElse(prevVisual);
            Rotation actual = new Rotation(
                    LookBehavior.stepMouseAngle(effectiveBeforePre.getYaw(), target.getYaw(), true, 0.5d),
                    LookBehavior.stepMouseAngle(effectiveBeforePre.getPitch(), target.getPitch(), false, 0.5d)
            ).clamp();
            controller.recordServerRotation(actual);

            // Immediately after tick 0 PRE+POST, effective aim tracks actual rather than lagging in smoothYawBuffer
            Rotation updatedVisual = controller.onTargetPost(
                    prevVisual,
                    target,
                    false,
                    smoothLook,
                    false,
                    smoothLookTicks,
                    0.5
            );
            visualYaw = updatedVisual.getYaw();
            visualPitch = updatedVisual.getPitch();

            // Visual camera must stay on the minor arc across 180/-180 (never jumping toward 0)
            assertTrue("Visual yaw swung the long way around 0: " + visualYaw, Math.abs(visualYaw) >= 174.9f);
            Rotation effective = controller.getEffectiveRotation(freeLook).orElse(updatedVisual);
            assertTrue("Effective yaw should be within half a mouse step on tick " + tick,
                    Math.abs(Rotation.normalizeYaw(effective.getYaw() - target.getYaw())) <= 0.08f);
            if (tick >= 1) {
                assertTrue("Effective aim failed to converge smoothly without mouse input on tick " + tick,
                        effective.isReallyCloseTo(target));
            }
        }

        // After 10 ticks, visual yaw has eased smoothly toward target; 5 more ticks finishes damped convergence
        assertTrue("Visual yaw should ease close to target",
                Math.abs(Rotation.normalizeYaw(visualYaw - target.getYaw())) < 1.5f);
        for (int tick = 0; tick < 6; tick++) {
            Rotation prevVisual = new Rotation(visualYaw, visualPitch);
            Rotation updatedVisual = controller.onTargetPost(
                    prevVisual, target, false, smoothLook, false, smoothLookTicks, 0.5);
            visualYaw = updatedVisual.getYaw();
            visualPitch = updatedVisual.getPitch();
        }
        assertTrue("Visual yaw should converge after damped settling",
                Math.abs(Rotation.normalizeYaw(visualYaw - target.getYaw())) < 0.1f);

        // When Macaloton goes idle (no target on tick), smooth look override releases cleanly
        controller.onIdlePost();
        assertTrue(controller.getEffectiveRotation(freeLook).isEmpty());

        inputHandler.clearAllKeys();
        movementInput.tick();
        assertFalse(movementInput.hasForwardImpulse());
        assertFalse(movementInput.keyPresses.forward());
        assertEquals(0.0f, movementInput.getMoveVector().length(), 1e-6f);
    }

    @Test
    public void stepMouseAngleBreaksSubPixelDeadbandWithZeroRandomLook() {
        double sensitivity = 0.5d; // minAngleChange = 0.15 deg
        Rotation target = new Rotation(45.04f, 12.03f);
        Rotation current = new Rotation(45.00f, 12.00f);

        // Delta (0.04, 0.03) is < half a mouse pixel (0.075) but > isReallyCloseTo threshold (0.01)
        assertFalse(current.isReallyCloseTo(target));
        Rotation stepped = new Rotation(
                LookBehavior.stepMouseAngle(current.getYaw(), target.getYaw(), true, sensitivity),
                LookBehavior.stepMouseAngle(current.getPitch(), target.getPitch(), false, sensitivity)
        );
        assertTrue("Mouse quantization deadband must still converge to target", stepped.isReallyCloseTo(target));

        // Half-pixel ties (+0.075 and -0.075) must not stall at deltaPx == 0
        float negTie = LookBehavior.stepMouseAngle(45.0f, 44.925f, true, sensitivity);
        assertTrue("Negative half-pixel tie stalled", Math.abs(negTie - 44.925f) < 1e-4f);
        float posTie = LookBehavior.stepMouseAngle(45.0f, 45.075f, true, sensitivity);
        float posTieStep2 = LookBehavior.stepMouseAngle(posTie, 45.075f, true, sensitivity);
        assertTrue("Positive half-pixel tie stalled", Math.abs(posTieStep2 - 45.075f) < 1e-4f);
    }

    @Test
    public void dampAngleWrapsAcross180SeamWithoutSnapping() {
        // Crossing +-180 seam: 175 -> -175 is +10 deg; at factor=0.35 it steps to 178.5 (not backward toward 0)
        float stepped = LookBehavior.dampAngle(175.0f, -175.0f, 0.35f, true);
        assertEquals(178.5f, stepped, 1e-4f);

        // Pitch clamps cleanly within [-90, 90]
        float pitchStep = LookBehavior.dampAngle(0.0f, 40.0f, 0.25f, false);
        assertEquals(10.0f, pitchStep, 1e-4f);
    }
}
