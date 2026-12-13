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

package macaloton.safety;

import macaloton.MacalotonRuntime;
import macaloton.MacalotonRuntime.WhisperAction;
import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.llm.LlmRouter;
import macaloton.whisper.WhisperParser;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonRuntimeSafetyTest {

    @Test
    public void blocksAllProcessingWithoutPlayerLevelOwnerOrAutomation() {
        MacalotonConfig config = MacalotonConfig.createDefault();
        assertFalse("automationEnabled must default to false", config.isAutomationEnabled());
        config.setOwnerUsernames(List.of("OwnerAlice"));

        // Message before player/level exists -> ignored even for owner & kill switch
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(false, config, "OwnerAlice", "goto 10 64 10"));
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(false, config, "OwnerAlice", "macaloton stop"));

        // Hostile / null / empty / oversized messages -> ignored
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, null, "goto 10 64 10"));
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "   ", "goto 10 64 10"));
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", null));
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "   "));
        String huge = "x".repeat(MacalotonRuntime.MAX_INCOMING_WHISPER_LENGTH + 50);
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", huge));

        // Kill switch ALWAYS works for owners even when automationEnabled is false
        assertEquals(WhisperAction.KILL_SWITCH,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "owneralice", "macaloton stop"));
        assertEquals(WhisperAction.KILL_SWITCH,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "#macaloton   stop"));
        assertEquals(WhisperAction.KILL_SWITCH,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "/macaloton stop"));

        // Kill switch rejected from non-owners
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "RandomPlayer", "macaloton stop"));

        // Regular whispers ignored while automationEnabled is false
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "mine oak_log 8"));

        // Enabled automation: non-owners and unowned configs still blocked first
        config.setAutomationEnabled(true);
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "RandomPlayer", "mine oak_log 8"));
        assertEquals(WhisperAction.ROUTE_LLM,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "mine oak_log 8"));

        config.setOwnerUsernames(List.of());
        assertEquals(WhisperAction.IGNORE,
                MacalotonRuntime.classifyIncomingWhisper(true, config, "OwnerAlice", "mine oak_log 8"));
    }

    @Test
    public void survivalFailsafeDoesNothingDuringManualOrDisarmedPlay() {
        MacalotonConfig config = MacalotonConfig.createDefault();
        config.setSafetyEnabled(true);

        // Disarmed default (automationEnabled=false) never triggers even with active task flag
        assertFalse(MacalotonRuntime.shouldEvaluateSurvivalFailsafe(config, false));
        assertFalse(MacalotonRuntime.shouldEvaluateSurvivalFailsafe(config, true));

        // Armed (automationEnabled=true) still does nothing when idle (manual play / no active task)
        config.setAutomationEnabled(true);
        assertFalse(MacalotonRuntime.shouldEvaluateSurvivalFailsafe(config, false));

        // Triggers only when automation is enabled, safety is enabled, and bot has active work
        assertTrue(MacalotonRuntime.shouldEvaluateSurvivalFailsafe(config, true));

        config.setSafetyEnabled(false);
        assertFalse(MacalotonRuntime.shouldEvaluateSurvivalFailsafe(config, true));
    }

    @Test
    public void customParenthesizedOwnerWhisperTriggersKillSwitchAndBumpsGenerationId() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-whisper-kill-test");
        try {
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, ignored -> null);
            mgr.loadOrCreate();
            MacalotonConfig config = mgr.getConfig();
            config.setOwnerUsernames(List.of("SHIFT"));
            LlmRouter router = new LlmRouter(mgr, (u, k, b, t) -> new CompletableFuture<>());

            long initialGen = router.getCurrentGenerationId();
            WhisperParser.IncomingWhisper parsed = WhisperParser.parseSystemWhisper("(From SHIFT) macaloton stop", "Bot");
            assertEquals("SHIFT", parsed.sender());
            assertEquals("macaloton stop", parsed.message());
            assertEquals(WhisperAction.KILL_SWITCH,
                    MacalotonRuntime.classifyIncomingWhisper(true, config, parsed.sender(), parsed.message()));

            long bumped = router.bumpGeneration();
            assertEquals(initialGen + 1L, bumped);
            assertEquals(initialGen + 1L, router.getCurrentGenerationId());

            // Non-owner in same format is strictly ignored
            WhisperParser.IncomingWhisper nonOwner = WhisperParser.parseSystemWhisper("(From Intruder) macaloton stop", "Bot");
            assertEquals(WhisperAction.IGNORE,
                    MacalotonRuntime.classifyIncomingWhisper(true, config, nonOwner.sender(), nonOwner.message()));

            // Public chat mimicking format does not parse as a whisper
            assertEquals(null, WhisperParser.parseSystemWhisper("<SHIFT> macaloton stop", "Bot"));
            assertEquals(null, WhisperParser.parseSystemWhisper("[Admin] SHIFT: macaloton stop", "Bot"));
        } finally {
            Files.walk(tempDir)
                    .sorted((a, b) -> b.compareTo(a))
                    .forEach(p -> p.toFile().delete());
        }
    }
}
