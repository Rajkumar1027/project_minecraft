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

package macaloton.diagnostics;

import macaloton.config.MacalotonConfigManager;
import macaloton.safety.HookCircuitBreaker;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MacalotonDiagnosticsTest {

    @Test
    public void parsesBuildMetadataFromManifestAndIgnoresOtherMods() {
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().putValue("Implementation-Title", "Macaloton");
        m.getMainAttributes().putValue("Implementation-Version", "0.1.0+mc26.2");
        m.getMainAttributes().putValue("Macaloton-Build-Id", "0.1.0+mc26.2+885be20");

        BuildMetadata.Info info = BuildMetadata.fromManifest(m);
        assertNotNull(info);
        assertEquals("0.1.0+mc26.2", info.version());
        assertEquals("0.1.0+mc26.2+885be20", info.buildId());

        Manifest other = new Manifest();
        other.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        other.getMainAttributes().putValue("Implementation-Title", "SomeOtherMod");
        assertNull(BuildMetadata.fromManifest(other));
    }

    @Test
    public void writesStructuredPrivacySafeLogEntriesAndIntegratesCircuitBreaker() throws Exception {
        Path gameDir = Files.createTempDirectory("macaloton-diag-log");
        try {
            AtomicLong clock = new AtomicLong(1_765_000_000_000L);
            Path logPath = MacalotonDiagnosticLog.defaultLogPath(gameDir);
            MacalotonDiagnosticLog diag = new MacalotonDiagnosticLog(logPath, clock::get, 4096L);

            diag.logStartup(new BuildMetadata.Info("Macaloton", "0.1.0+mc26.2", "0.1.0+mc26.2+testsha"));
            diag.logConfigLoad(MacalotonConfigManager.LoadState.DEFAULTED_ON_ERROR, true, 2);

            List<String> warnings = new ArrayList<>();
            HookCircuitBreaker breaker = new HookCircuitBreaker(
                    2,
                    5_000L,
                    clock::get,
                    warnings::add,
                    new HookCircuitBreaker.DiagnosticSink() {
                        @Override
                        public void onHookFailure(String component, String exceptionType, long totalCount) {
                            diag.logHookFailure(component, exceptionType, totalCount);
                        }

                        @Override
                        public void onCircuitBreakerTripped(String component, int failuresInWindow, long windowMs) {
                            diag.logCircuitBreakerTripped(component, failuresInWindow, windowMs);
                        }
                    }
            );

            for (int i = 0; i < 2; i++) {
                clock.addAndGet(50L);
                breaker.runGuarded("MixinChatListener", () -> {
                    throw new IllegalStateException("SECRET_API_KEY_123 PlayerAlice hello world");
                });
            }

            assertTrue(Files.exists(logPath));
            String content = Files.readString(logPath, StandardCharsets.UTF_8);
            assertTrue(content.contains("[INFO] STARTUP version=0.1.0+mc26.2 buildId=0.1.0+mc26.2+testsha"));
            assertTrue(content.contains("[WARN] CONFIG_LOAD state=DEFAULTED_ON_ERROR secretsFallback=true warnings=2"));
            assertTrue(content.contains("[WARN] HOOK_FAILURE component=MixinChatListener exception=IllegalStateException count=1"));
            assertTrue(content.contains("[ERROR] CIRCUIT_BREAKER_TRIPPED component=MixinChatListener failuresInWindow=2 windowMs=5000"));
            assertFalse("Log must never contain secrets or chat text", content.contains("SECRET_API_KEY_123"));
            assertFalse("Log must never contain player names or chat text", content.contains("PlayerAlice"));
        } finally {
            deleteDirRecursive(gameDir);
        }
    }

    @Test
    public void rotatesLogFileWhenExceedingMaxSize() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-diag-rotate");
        try {
            Path logPath = tempDir.resolve("macaloton.log");
            MacalotonDiagnosticLog diag = new MacalotonDiagnosticLog(logPath, System::currentTimeMillis, 4096L);
            for (int i = 0; i < 90; i++) {
                diag.logHookFailure("MixinMinecraft", "RuntimeException", i + 1);
            }
            Path rotated = tempDir.resolve("macaloton.log.1");
            assertTrue("Expected rotated backup macaloton.log.1", Files.exists(rotated));
            assertTrue(Files.exists(logPath));
        } finally {
            deleteDirRecursive(tempDir);
        }
    }

    private static void deleteDirRecursive(Path dir) throws Exception {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted((a, b) -> b.compareTo(a)).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
