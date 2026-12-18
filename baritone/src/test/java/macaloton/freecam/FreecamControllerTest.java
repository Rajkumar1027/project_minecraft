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

package macaloton.freecam;

import macaloton.config.MacalotonConfig;
import macaloton.gui.MacalotonBotState;
import macaloton.gui.MacalotonHudOverlay;
import net.minecraft.world.level.material.FogType;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FreecamControllerTest {

    @Test
    public void wasdAndVerticalMovementProjectAlongCameraYawAndPitch() {
        // Yaw=0, Pitch=0 -> +Z forward, +X left
        FreecamController.MoveVec fwd = FreecamController.computeMoveVector(true, false, false, false, false, false, 0.0f, 0.0f);
        assertEquals(0.0, fwd.dx(), 1e-6);
        assertEquals(0.0, fwd.dy(), 1e-6);
        assertEquals(1.0, fwd.dz(), 1e-6);

        FreecamController.MoveVec left = FreecamController.computeMoveVector(false, false, true, false, false, false, 0.0f, 0.0f);
        assertEquals(1.0, left.dx(), 1e-6);
        assertEquals(0.0, left.dy(), 1e-6);
        assertEquals(0.0, left.dz(), 1e-6);

        // Space/Shift vertical movement
        FreecamController.MoveVec up = FreecamController.computeMoveVector(false, false, false, false, true, false, 45.0f, 30.0f);
        assertEquals(0.0, up.dx(), 1e-6);
        assertEquals(1.0, up.dy(), 1e-6);
        assertEquals(0.0, up.dz(), 1e-6);

        FreecamController.MoveVec down = FreecamController.computeMoveVector(false, false, false, false, false, true, 45.0f, 30.0f);
        assertEquals(-1.0, down.dy(), 1e-6);
    }

    @Test
    public void scrollSpeedClampsAndSmoothInterpolationConverges() {
        FreecamController fc = FreecamController.createForTest();
        fc.enable(10.0, 64.0, -20.0, 0.0f, 0.0f, 0.75, 0);
        assertTrue(fc.isActive());

        // Scroll up many times -> clamped at MAX_SPEED (5.0)
        for (int i = 0; i < 40; i++) {
            fc.onMouseScroll(1.0);
        }
        assertEquals(FreecamController.MAX_SPEED, fc.getSpeed(), 1e-6);

        // Scroll down many times -> clamped at MIN_SPEED (0.05)
        for (int i = 0; i < 60; i++) {
            fc.onMouseScroll(-1.0);
        }
        assertEquals(FreecamController.MIN_SPEED, fc.getSpeed(), 1e-6);

        // Smooth interpolation moves fractionally toward target when moving forward
        fc.setSpeed(1.0);
        fc.captureInputs(true, false, false, false, false, false);
        fc.tick(0.25, false);
        assertEquals(10.0, fc.getX(), 1e-6);
        assertEquals(-19.75, fc.getZ(), 1e-6);

        // Opening a GUI clears inputs without disabling Freecam
        fc.tick(0.25, true);
        assertTrue(fc.isActive());
    }

    @Test
    public void autoDisablesOnDamageDeathOrDisconnect() {
        FreecamController fc = FreecamController.createForTest();
        fc.enable(0.0, 64.0, 0.0, 0.0f, 0.0f, 0.75, 0);

        // No damage, in world -> stays active
        assertFalse(fc.checkAutoDisable(true, true, false, true, 0));
        assertTrue(fc.isActive());

        // Damage taken (hurtTime 0 -> 10) with freecamDisableOnDamage=true -> disables
        assertTrue(fc.checkAutoDisable(true, true, false, true, 10));
        assertFalse(fc.isActive());

        // Disconnect (level=null) -> disables
        fc.enable(0.0, 64.0, 0.0, 0.0f, 0.0f, 0.75, 0);
        assertTrue(fc.checkAutoDisable(true, false, false, false, 0));
        assertFalse(fc.isActive());

        // Death -> disables
        fc.enable(0.0, 64.0, 0.0, 0.0f, 0.0f, 0.75, 0, "minecraft:overworld");
        assertTrue(fc.checkAutoDisable(true, true, true, false, 0, "minecraft:overworld"));
        assertFalse(fc.isActive());

        // Dimension change -> disables
        fc.enable(0.0, 64.0, 0.0, 0.0f, 0.0f, 0.75, 0, "minecraft:overworld");
        assertFalse(fc.checkAutoDisable(true, true, false, false, 0, "minecraft:overworld"));
        assertTrue(fc.isActive());
        assertTrue(fc.checkAutoDisable(true, true, false, false, 0, "minecraft:the_nether"));
        assertFalse(fc.isActive());
    }

    @Test
    public void hudBadgeShowsFreecamWithoutMaskingCriticalStates() {
        MacalotonHudOverlay.HudBadgeLines badge = MacalotonHudOverlay.formatBadgeLines(
                MacalotonBotState.MAINTENANCE,
                MacalotonConfig.RlMode.OFF,
                0L,
                100_000,
                true
        );
        assertTrue(badge.primaryLine().contains("MAINTENANCE"));
        assertTrue(badge.primaryLine().contains("FREECAM"));
        assertEquals(MacalotonBotState.MAINTENANCE, badge.state());
    }

    @Test
    public void freecamFogTypeNeverReturnsNoneAndUsesAtmosphericWhenHidingSubmersion() {
        assertEquals(FogType.ATMOSPHERIC, FreecamController.resolveCameraFogType(FogType.WATER, true, true));
        assertEquals(FogType.ATMOSPHERIC, FreecamController.resolveCameraFogType(FogType.LAVA, true, true));
        assertEquals(FogType.ATMOSPHERIC, FreecamController.resolveCameraFogType(FogType.POWDER_SNOW, true, true));
        assertEquals(FogType.ATMOSPHERIC, FreecamController.resolveCameraFogType(FogType.NONE, true, false));
        assertEquals(FogType.WATER, FreecamController.resolveCameraFogType(FogType.WATER, true, false));
        assertEquals(FogType.LAVA, FreecamController.resolveCameraFogType(FogType.LAVA, false, true));
    }

    @Test
    public void freecamMovesIndependentlyWhileBotPlayerMovementInputIsActive() {
        // Simulate InputOverrideHandler forcing MOVE_FORWARD + JUMP for #mine while Freecam is active
        java.util.EnumSet<macaloton.api.utils.input.Input> forced = java.util.EnumSet.of(
                macaloton.api.utils.input.Input.MOVE_FORWARD,
                macaloton.api.utils.input.Input.JUMP
        );
        macaloton.api.utils.IInputOverrideHandler stubHandler = new macaloton.api.utils.IInputOverrideHandler() {
            @Override
            public boolean isInputForcedDown(macaloton.api.utils.input.Input input) {
                return forced.contains(input);
            }

            @Override
            public void setInputForceState(macaloton.api.utils.input.Input input, boolean f) {
            }

            @Override
            public void clearAllKeys() {
            }
        };

        macaloton.utils.PlayerMovementInput botInput = new macaloton.utils.PlayerMovementInput(stubHandler);
        botInput.tick();
        assertTrue(botInput.keyPresses.forward());
        assertTrue(botInput.keyPresses.jump());

        // Freecam samples user keys directly (e.g. moving UP + LEFT) without touching botInput
        FreecamController fc = FreecamController.createForTest();
        fc.enable(0.0, 64.0, 0.0, 0.0f, 0.0f, 1.0, 0, "minecraft:overworld");
        fc.captureInputs(false, false, true, false, true, false);
        fc.tick(1.0, false);

        assertTrue("Freecam should move +X (left)", fc.getX() > 0.5);
        assertTrue("Freecam should move +Y (up)", fc.getY() > 64.5);
        // Bot input overrides remain completely untouched
        botInput.tick();
        assertTrue(botInput.keyPresses.forward());
        assertTrue(botInput.keyPresses.jump());
    }
}
