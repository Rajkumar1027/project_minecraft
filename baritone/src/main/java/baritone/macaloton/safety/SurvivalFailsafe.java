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

import java.util.Locale;
import java.util.Optional;

/**
 * Evaluates player vitals and environmental hazards for emergency stop & disconnect triggers.
 */
public final class SurvivalFailsafe {

    private static final double VOID_BUFFER_BLOCKS = 4.0;

    private SurvivalFailsafe() {
    }

    public record PlayerSnapshot(
            float health,
            int foodLevel,
            boolean inLava,
            double y,
            int minBuildY,
            boolean creativeOrSpectator
    ) {
    }

    public static Optional<String> evaluate(PlayerSnapshot snapshot, MacalotonConfig config) {
        if (snapshot == null || config == null || !config.isSafetyEnabled() || snapshot.creativeOrSpectator()) {
            return Optional.empty();
        }
        double minHealth = config.getMinHealthThreshold();
        if (minHealth > 0.0 && snapshot.health() <= minHealth) {
            return Optional.of(String.format(Locale.ROOT, "Critical health (%.1f <= %.1f)", snapshot.health(), minHealth));
        }
        int minFood = config.getMinFoodThreshold();
        if (minFood >= 0 && snapshot.foodLevel() <= minFood) {
            return Optional.of(String.format(Locale.ROOT, "Critical hunger (%d <= %d)", snapshot.foodLevel(), minFood));
        }
        if (config.isEmergencyDisconnectOnVoidOrLava()) {
            if (snapshot.inLava()) {
                return Optional.of("Player entered lava");
            }
            if (snapshot.y() < (snapshot.minBuildY() - VOID_BUFFER_BLOCKS)) {
                return Optional.of(String.format(Locale.ROOT, "Void fall detected (y=%.1f, minY=%d)", snapshot.y(), snapshot.minBuildY()));
            }
        }
        return Optional.empty();
    }
}
