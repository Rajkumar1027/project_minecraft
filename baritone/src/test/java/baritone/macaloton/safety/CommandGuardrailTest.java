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

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CommandGuardrailTest {

    @Test
    public void allowsSafeBaritoneCommandsAndBlocksDestructiveOnes() {
        MacalotonConfig config = MacalotonConfig.createDefault();

        CommandGuardrail.Decision gotoCmd = CommandGuardrail.evaluate("#goto 100 64 -20", config);
        assertTrue(gotoCmd.allowed());
        assertEquals("goto 100 64 -20", gotoCmd.normalizedCommand());

        CommandGuardrail.Decision statusCmd = CommandGuardrail.evaluate("/macaloton status", config);
        assertTrue(statusCmd.allowed());
        assertEquals("macaloton status", statusCmd.normalizedCommand());

        assertFalse(CommandGuardrail.evaluate("set allowBreak false", config).allowed());
        assertFalse(CommandGuardrail.evaluate("macaloton safety off", config).allowed());
        assertFalse(CommandGuardrail.evaluate("macaloton reload", config).allowed());
        assertFalse(CommandGuardrail.evaluate("op EvilUser", config).allowed());
        assertFalse(CommandGuardrail.evaluate("gotox 1 2 3", config).allowed());
        assertFalse(CommandGuardrail.evaluate("goto 1 2 3; set allowBreak true", config).allowed());
    }

    @Test
    public void respectsBlockedPrecedenceAndSafetyToggle() {
        MacalotonConfig config = MacalotonConfig.createDefault();
        config.setAllowedCommandPrefixes(List.of("goto", "mine", "set"));
        config.setBlockedCommands(List.of("set", "mine bedrock"));

        // Blocked always wins over allowed
        assertFalse(CommandGuardrail.evaluate("set allowBreak false", config).allowed());
        assertFalse(CommandGuardrail.evaluate("mine bedrock", config).allowed());
        assertTrue(CommandGuardrail.evaluate("mine diamond_ore", config).allowed());

        // Empty allowlist falls back to denylist-only
        config.setAllowedCommandPrefixes(Collections.emptyList());
        assertTrue(CommandGuardrail.evaluate("customcmd arg", config).allowed());
        assertFalse(CommandGuardrail.evaluate("set allowBreak false", config).allowed());

        // Safety disabled permits valid commands regardless of allow/block lists
        config.setSafetyEnabled(false);
        assertTrue(CommandGuardrail.evaluate("set allowBreak false", config).allowed());
    }
}
