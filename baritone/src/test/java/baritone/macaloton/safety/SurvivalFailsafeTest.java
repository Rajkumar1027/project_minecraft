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

package baritone.macaloton.safety;

import baritone.macaloton.config.MacalotonConfig;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SurvivalFailsafeTest {

    @Test
    public void triggersOnCriticalHealthHungerLavaAndVoid() {
        MacalotonConfig config = MacalotonConfig.createDefault();
        config.setMinHealthThreshold(6.0);
        config.setMinFoodThreshold(4);
        config.setEmergencyDisconnectOnVoidOrLava(true);

        // Healthy player
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(20.0f, 20, false, 64.0, -64, false), config).isEmpty());

        // Critical health
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(5.5f, 20, false, 64.0, -64, false), config).isPresent());

        // Critical hunger
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(20.0f, 4, false, 64.0, -64, false), config).isPresent());

        // Lava
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(20.0f, 20, true, 12.0, -64, false), config).isPresent());

        // Void fall (below minBuildY - 4)
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(20.0f, 20, false, -69.0, -64, false), config).isPresent());

        // Creative / spectator is skipped
        assertTrue(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(1.0f, 0, true, -100.0, -64, true), config).isEmpty());

        // Safety disabled skips failsafe
        config.setSafetyEnabled(false);
        assertFalse(SurvivalFailsafe.evaluate(
                new SurvivalFailsafe.PlayerSnapshot(2.0f, 1, true, -100.0, -64, false), config).isPresent());
    }
}
