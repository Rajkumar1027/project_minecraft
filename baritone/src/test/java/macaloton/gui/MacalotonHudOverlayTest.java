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

package macaloton.gui;

import macaloton.config.MacalotonConfig;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonHudOverlayTest {

    @Test
    public void formatsAllBotStatesAndRlModesSafely() {
        for (MacalotonBotState state : MacalotonBotState.values()) {
            MacalotonHudOverlay.HudBadgeLines lines = MacalotonHudOverlay.formatBadgeLines(
                    state,
                    MacalotonConfig.RlMode.TESTING,
                    4200L,
                    100_000
            );
            assertEquals("MACALOTON | " + state.name(), lines.primaryLine());
            assertEquals("RL:TESTING | TOK:4200/100000", lines.secondaryLine());
            assertFalse(lines.primaryLine().contains("sk-"));
            assertFalse(lines.secondaryLine().contains("mongo"));
        }
    }

    @Test
    public void handlesNullAndNegativeInputsGracefully() {
        MacalotonHudOverlay.HudBadgeLines lines = MacalotonHudOverlay.formatBadgeLines(null, null, -50L, 0);
        assertEquals(MacalotonBotState.IDLE, lines.state());
        assertEquals("MACALOTON | IDLE", lines.primaryLine());
        assertTrue(lines.secondaryLine().contains("RL:OFF"));
        assertTrue(lines.secondaryLine().contains("TOK:0/1"));
    }
}
