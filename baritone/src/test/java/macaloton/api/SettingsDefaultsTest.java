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

package macaloton.api;

import macaloton.api.utils.SettingsUtil;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingsDefaultsTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void cameraAndRandomLookDefaultsMatchMacalotonSpec() {
        Settings settings = new Settings();

        assertTrue(settings.smoothLook.defaultValue);
        assertTrue(settings.smoothLook.value);
        assertTrue(settings.acceptableThrowawayItems.value.contains(net.minecraft.world.level.block.Blocks.COBBLED_DEEPSLATE.asItem()));
        assertTrue(settings.allowPlugFlowingWater.value);
        assertTrue(settings.freecamHideSubmersionFog.value);
        assertTrue(settings.freecamDisableOnDamage.value);
        assertTrue(settings.freecamShowPlayerBody.value);

        assertEquals(Integer.valueOf(10), settings.smoothLookTicks.defaultValue);
        assertEquals(Integer.valueOf(10), settings.smoothLookTicks.value);

        assertFalse(settings.freeLook.defaultValue);
        assertFalse(settings.freeLook.value);

        assertEquals(0.0d, settings.randomLooking.defaultValue, 0.0d);
        assertEquals(0.0d, settings.randomLooking.value, 0.0d);

        assertEquals(0.0d, settings.randomLooking113.defaultValue, 0.0d);
        assertEquals(0.0d, settings.randomLooking113.value, 0.0d);

        assertTrue(settings.allowSwimming.defaultValue);
        assertTrue(settings.diveMining.defaultValue);
        assertTrue(settings.breathManagement.defaultValue);
        assertEquals(Integer.valueOf(100), settings.breathReserveTicks.defaultValue);
        assertEquals(0.9d, settings.breathResumeFraction.defaultValue, 1e-6);

        assertTrue(settings.universalDropVerification.defaultValue);
        assertEquals(Integer.valueOf(60), settings.dropPickupTimeoutTicks.defaultValue);
        assertEquals(8.0d, settings.dropScanRadius.defaultValue, 1e-6);

        assertTrue(settings.autoEatEnabled.defaultValue);
        assertEquals(Integer.valueOf(14), settings.eatHungerThreshold.defaultValue);
        assertTrue(settings.mendingRepairEnabled.defaultValue);
        assertEquals(0.25d, settings.mendingMinDurabilityFraction.defaultValue, 1e-6);
        assertEquals(0.85d, settings.mendingResumeFraction.defaultValue, 1e-6);

        assertFalse(settings.allowStraightDownMining.defaultValue);
        assertFalse(settings.allowStraightDownMining.value);

        assertTrue(settings.minePriorityMode.defaultValue);
        assertEquals(Integer.valueOf(8), settings.mineOpportunisticRadius.defaultValue);
        assertEquals(0.35d, settings.smoothLookFactor.defaultValue, 1e-6);

        // Straight-down shaft digging is heavily penalized unless explicitly enabled
        double penalized = macaloton.pathing.movement.movements.MovementDownward.computeDownwardBreakCost(6.0, false);
        double allowed = macaloton.pathing.movement.movements.MovementDownward.computeDownwardBreakCost(6.0, true);
        assertTrue(penalized > allowed * 4.0);
        assertEquals(0.0, macaloton.pathing.movement.movements.MovementDownward.computeDownwardBreakCost(0.0, false), 1e-6);
    }

    @Test
    public void modifiedSettingsSerializeAndReloadViaSettingsUtil() {
        Settings settings = new Settings();
        SettingsUtil.parseAndApply(settings, "smoothlookticks", "14");
        assertEquals(Integer.valueOf(14), settings.smoothLookTicks.value);
        assertTrue(SettingsUtil.modifiedSettings(settings).contains(settings.smoothLookTicks));
        assertEquals("smoothLookTicks 14", SettingsUtil.settingToString(settings.smoothLookTicks));

        Settings reloaded = new Settings();
        SettingsUtil.parseAndApply(reloaded, "smoothlookticks", "14");
        assertEquals(Integer.valueOf(14), reloaded.smoothLookTicks.value);
    }
}
