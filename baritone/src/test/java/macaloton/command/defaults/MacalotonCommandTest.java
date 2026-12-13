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

import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.diagnostics.BuildMetadata;
import macaloton.safety.HookCircuitBreaker;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MacalotonCommandTest {

    @Test
    public void matchesMacalotonSlashAndRootCommands() {
        assertTrue(MacalotonCommand.isRootCommand("macaloton"));
        assertTrue(MacalotonCommand.isRootCommand("  Macaloton status "));
        assertTrue(MacalotonCommand.isRootCommand("macaloton gui"));
        assertTrue(MacalotonCommand.isRootCommand("macaloton\thelp"));
        assertFalse(MacalotonCommand.isRootCommand("macalotonx"));
        assertFalse(MacalotonCommand.isRootCommand("msg player hi"));
        assertFalse(MacalotonCommand.isRootCommand("login SuperSecretPassword123"));
        assertFalse(MacalotonCommand.isRootCommand("register Pass1 Pass1"));
        assertFalse(MacalotonCommand.isRootCommand(null));

        assertTrue(MacalotonCommand.isSlashCommandPrefix("/macaloton"));
        assertTrue(MacalotonCommand.isSlashCommandPrefix("/macaloton status"));
        assertTrue(MacalotonCommand.isSlashCommandPrefix("/macaloton gui"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("#macaloton status"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/msg"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/login myPassword"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/register myPassword myPassword"));
        assertFalse(MacalotonCommand.isSlashCommandPrefix("/macaloton2"));
    }

    @Test
    public void formatsExpandedDiagnosticsStatusLines() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-cmd-status");
        try {
            Files.writeString(tempDir.resolve("config.json"), "{bad", StandardCharsets.UTF_8);
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, k -> null, s -> {});
            mgr.loadOrCreate();

            AtomicLong clock = new AtomicLong(1000L);
            HookCircuitBreaker breaker = new HookCircuitBreaker(2, 5000L, clock::get, s -> {});
            breaker.runGuarded("MixinChatListener", () -> { throw new RuntimeException("a"); });
            breaker.runGuarded("MixinChatListener", () -> { throw new RuntimeException("b"); });

            BuildMetadata.Info info = new BuildMetadata.Info("Macaloton", "0.1.0+mc26.2", "0.1.0+mc26.2+885be20");
            List<String> lines = MacalotonCommand.formatDiagnosticsStatusLines(info, mgr, breaker);
            String joined = String.join("\n", lines);

            assertTrue(joined.contains("buildId=0.1.0+mc26.2+885be20"));
            assertTrue(joined.contains("defaulted (error fallback)"));
            assertTrue(joined.contains("DEFAULTED_ON_ERROR"));
            assertTrue(joined.contains("Automation: disabled"));
            assertTrue(joined.contains("totalFailures=2"));
            assertTrue(joined.contains("MixinChatListener=2"));
            assertTrue(joined.contains("disabled=[MixinChatListener]"));

            mgr.getConfig().setAutomationEnabled(true);
            String armedJoined = String.join("\n", MacalotonCommand.formatDiagnosticsStatusLines(info, mgr, breaker));
            assertTrue(armedJoined.contains("Automation: enabled"));
        } finally {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                for (Path p : walk.sorted((a, b) -> b.compareTo(a)).toList()) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }
}
