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

package macaloton.whisper;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class WhisperParserTest {

    @Test
    public void parsesStandardAndPluginWhisperFormats() {
        WhisperParser.IncomingWhisper vanilla = WhisperParser.parseSystemWhisper("§7Alice whispers to you: mine diamond_ore 4", "Bot");
        assertNotNull(vanilla);
        assertEquals("Alice", vanilla.sender());
        assertEquals("mine diamond_ore 4", vanilla.message());

        WhisperParser.IncomingWhisper bracketMe = WhisperParser.parseSystemWhisper("[Bob_1 -> me] goto 100 64 -20", "Bot");
        assertNotNull(bracketMe);
        assertEquals("Bob_1", bracketMe.sender());
        assertEquals("goto 100 64 -20", bracketMe.message());

        WhisperParser.IncomingWhisper bracketNamed = WhisperParser.parseSystemWhisper("[Bob_1 -> Bot] stop", "Bot");
        assertNotNull(bracketNamed);
        assertEquals("Bob_1", bracketNamed.sender());
        assertEquals("stop", bracketNamed.message());

        WhisperParser.IncomingWhisper fromFmt = WhisperParser.parseSystemWhisper("From Charlie: status", "Bot");
        assertNotNull(fromFmt);
        assertEquals("Charlie", fromFmt.sender());
        assertEquals("status", fromFmt.message());

        WhisperParser.IncomingWhisper fromParen = WhisperParser.parseSystemWhisper("(From SHIFT) macaloton stop", "Bot");
        assertNotNull(fromParen);
        assertEquals("SHIFT", fromParen.sender());
        assertEquals("macaloton stop", fromParen.message());

        WhisperParser.IncomingWhisper fromParenFormatted = WhisperParser.parseSystemWhisper("§7(From §bSHIFT§7) §fstatus", "Bot");
        assertNotNull(fromParenFormatted);
        assertEquals("SHIFT", fromParenFormatted.sender());
        assertEquals("status", fromParenFormatted.message());

        WhisperParser.IncomingWhisper fromParenColon = WhisperParser.parseSystemWhisper("(From SHIFT): mine oak_log 8", "Bot");
        assertNotNull(fromParenColon);
        assertEquals("SHIFT", fromParenColon.sender());
        assertEquals("mine oak_log 8", fromParenColon.message());

        WhisperParser.IncomingWhisper fromParenFormattedStop = WhisperParser.parseSystemWhisper(
                "\u00A7d(From \u00A7bSHIFT\u00A7d)\u00A7r \u00A7fmacaloton stop",
                "Bot"
        );
        assertNotNull(fromParenFormattedStop);
        assertEquals("SHIFT", fromParenFormattedStop.sender());
        assertEquals("macaloton stop", fromParenFormattedStop.message());
    }

    @Test
    public void ignoresNormalChatAndOutgoingWhispers() {
        assertNull(WhisperParser.parseSystemWhisper("<Alice> hello everyone", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("<Alice> (From SHIFT) macaloton stop", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[Rank] Player: message", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[Rank] Player: (From SHIFT) macaloton stop", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("(From ) macaloton stop", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("(From SHIFT)   ", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("(From Bad Name) macaloton stop", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[me -> Alice] hello", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[Alice -> SomeoneElse] hi", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper(null, "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("   ", null));
        assertNull(WhisperParser.parseSystemWhisper("§7§l   ", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[ -> Bot] missing sender", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("[Alice -> ] missing target", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("From : empty sender", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("Alice whispers to you:    ", "Bot"));
        assertNull(WhisperParser.parseSystemWhisper("Alice whispers to you: " + "a".repeat(WhisperParser.MAX_INPUT_LENGTH + 1), "Bot"));
    }
}
