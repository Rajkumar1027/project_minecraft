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

package macaloton.command.defaults;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonCommandTest {

    @Test
    public void matchesMacalotonSlashAndRootCommands() {
        assertTrue(MacalotonCommand.isRootCommand("macaloton"));
        assertTrue(MacalotonCommand.isRootCommand("  Macaloton status "));
        assertTrue(MacalotonCommand.isRootCommand("macaloton\thelp"));
        assertFalse(MacalotonCommand.isRootCommand("macalotonx"));
        assertFalse(MacalotonCommand.isRootCommand("msg player hi"));
        assertFalse(MacalotonCommand.isRootCommand("login SuperSecretPassword123"));
        assertFalse(MacalotonCommand.isRootCommand("register Pass1 Pass1"));
        assertFalse(MacalotonCommand.isRootCommand(null));

        assertTrue(MacalotonCommand.isSlashCommandPrefix("/macaloton"));
        assertTrue(MacalotonCommand.isSlashCommandPrefix("/macaloton status"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("#macaloton status"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/msg"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/login myPassword"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/register myPassword myPassword"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/macaloton2"));
    }
}
