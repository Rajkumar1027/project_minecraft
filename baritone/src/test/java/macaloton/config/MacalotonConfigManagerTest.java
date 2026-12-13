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

package macaloton.config;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MacalotonConfigManagerTest {

    @Test
    public void createsDefaultFilesAndFallsBackToEnvironmentVariables() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-cfg-test");
        try {
            Map<String, String> env = Map.of(
                    "OPENAI_API_KEY", "env-openai-key",
                    "GROQ_API_KEY", "env-groq-key"
            );
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, env::get);
            mgr.loadOrCreate();

            assertTrue(Files.exists(mgr.getConfigFile()));
            assertTrue(Files.exists(mgr.getSecretsFile()));
            assertNull(mgr.getLastLoadError());
            assertEquals(MacalotonConfigManager.LoadState.CREATED_DEFAULT, mgr.getConfigLoadState());
            assertEquals(MacalotonConfig.CURRENT_CONFIG_VERSION, mgr.getConfig().getConfigVersion());
            assertFalse(mgr.getConfig().getProviders().isEmpty());

            // Secrets file starts with empty placeholders, so env fallback is used
            assertEquals("env-openai-key", mgr.resolveSecret("OPENAI_API_KEY"));
            assertEquals("env-groq-key", mgr.resolveSecret("GROQ_API_KEY"));
            assertNull(mgr.resolveSecret("OPENROUTER_API_KEY"));

            // Secrets file overrides env when populated
            Files.writeString(mgr.getSecretsFile(), "{\"OPENAI_API_KEY\": \"file-openai-key\"}\n", StandardCharsets.UTF_8);
            mgr.loadOrCreate();
            assertEquals(MacalotonConfigManager.LoadState.LOADED, mgr.getConfigLoadState());
            assertEquals("file-openai-key", mgr.resolveSecret("OPENAI_API_KEY"));
        } finally {
            deleteDirRecursive(tempDir);
        }
    }

    @Test
    public void isolatesCorruptEmptyAndWrongTypeConfigWhilePreservingSecrets() throws Exception {
        for (String badContent : List.of(
                "",
                "   \n",
                "{corrupt json",
                "[]",
                "{\"automationEnabled\": \"not-a-boolean\"}",
                "{\"providers\": \"not-an-array\"}",
                "{\"providers\": [123]}",
                "{\"minFoodThreshold\": \"bad-int\"}"
        )) {
            Path tempDir = Files.createTempDirectory("macaloton-cfg-bad");
            try {
                Path cfgFile = tempDir.resolve("config.json");
                Path secFile = tempDir.resolve("secrets.json");
                Files.writeString(cfgFile, badContent, StandardCharsets.UTF_8);
                String validSecrets = "{\"OPENAI_API_KEY\": \"secret-still-loaded\"}\n";
                Files.writeString(secFile, validSecrets, StandardCharsets.UTF_8);

                List<String> warnings = new ArrayList<>();
                MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, k -> null, warnings::add);
                mgr.loadOrCreate();

                assertEquals(MacalotonConfigManager.LoadState.DEFAULTED_ON_ERROR, mgr.getConfigLoadState());
                assertNotNull(mgr.getLastConfigError());
                assertNull(mgr.getLastSecretsError());
                assertFalse("Corrupt config.json must be renamed away", Files.exists(cfgFile));
                assertEquals(1, countBadBackups(tempDir, "config.json.bad-"));
                assertEquals(1, warnings.size());

                // Defaults in memory and secrets.json still loaded via separate try/catch
                assertFalse(mgr.getConfig().isAutomationEnabled());
                assertFalse(mgr.getConfig().getProviders().isEmpty());
                assertEquals("secret-still-loaded", mgr.resolveSecret("OPENAI_API_KEY"));
                assertTrue(Files.exists(secFile));
                assertEquals(validSecrets, Files.readString(secFile, StandardCharsets.UTF_8));
            } finally {
                deleteDirRecursive(tempDir);
            }
        }
    }

    @Test
    public void neverModifiesOrDeletesInvalidSecretsAndFallsBackToEnv() throws Exception {
        for (String badSecrets : List.of("", "   ", "{bad json", "[]", "{\"OPENAI_API_KEY\": 12345}")) {
            Path tempDir = Files.createTempDirectory("macaloton-sec-bad");
            try {
                MacalotonConfig valid = MacalotonConfig.createDefault();
                valid.setOwnerUsernames(List.of("OwnerOne"));
                MacalotonConfigManager setup = new MacalotonConfigManager(tempDir, k -> null);
                setup.saveConfig(valid);
                Files.writeString(tempDir.resolve("secrets.json"), badSecrets, StandardCharsets.UTF_8);

                List<String> warnings = new ArrayList<>();
                MacalotonConfigManager mgr = new MacalotonConfigManager(
                        tempDir,
                        Map.of("OPENAI_API_KEY", "env-fallback-token")::get,
                        warnings::add
                );
                mgr.loadOrCreate();

                // secrets.json is preserved byte-for-byte with NO .bad backup created
                assertTrue(Files.exists(mgr.getSecretsFile()));
                assertEquals(badSecrets, Files.readString(mgr.getSecretsFile(), StandardCharsets.UTF_8));
                assertEquals(0, countBadBackups(tempDir, "secrets.json.bad-"));
                assertEquals(1, warnings.size());
                assertNotNull(mgr.getLastSecretsError());

                // Fallback to env works and valid config.json still loaded cleanly
                assertEquals("env-fallback-token", mgr.resolveSecret("OPENAI_API_KEY"));
                assertTrue(mgr.getConfig().isOwner("OwnerOne"));
                assertNull(mgr.getLastConfigError());
            } finally {
                deleteDirRecursive(tempDir);
            }
        }
    }

    @Test
    public void migratesOldFormatConfigNullCollectionsAndValidatesProviderUrls() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-cfg-migrate");
        try {
            String legacyConfig = """
                    {
                      "whisperRouterEnabled": true,
                      "ownerUsernames": ["Alice", "  "],
                      "providers": [
                        {
                          "name": "bad-url-provider",
                          "baseUrl": "ht tp://not valid",
                          "model": "m1",
                          "secretKey": "K1",
                          "enabled": true
                        },
                        {
                          "name": "ftp-provider",
                          "baseUrl": "ftp://wrong.scheme/v1",
                          "model": "m2",
                          "secretKey": "K2",
                          "enabled": true
                        },
                        {
                          "name": "valid-provider",
                          "baseUrl": "https://api.example.com/v1",
                          "model": "m3",
                          "secretKey": "K3",
                          "timeoutMs": -100,
                          "enabled": true
                        }
                      ],
                      "allowedCommandPrefixes": null,
                      "blockedCommands": null
                    }
                    """;
            Files.writeString(tempDir.resolve("config.json"), legacyConfig, StandardCharsets.UTF_8);

            List<String> warnings = new ArrayList<>();
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, k -> null, warnings::add);
            mgr.loadOrCreate();

            assertEquals(MacalotonConfigManager.LoadState.MIGRATED, mgr.getConfigLoadState());
            assertNull(mgr.getLastConfigError());
            MacalotonConfig cfg = mgr.getConfig();
            assertEquals(MacalotonConfig.CURRENT_CONFIG_VERSION, cfg.getConfigVersion());
            assertEquals(List.of("Alice"), cfg.getOwnerUsernames());
            assertFalse(cfg.getAllowedCommandPrefixes().isEmpty());
            assertFalse(cfg.getBlockedCommands().isEmpty());

            assertEquals(3, cfg.getProviders().size());
            assertFalse("Invalid URL provider must be disabled", cfg.getProviders().get(0).isEnabled());
            assertFalse("Non-HTTP(S) provider must be disabled", cfg.getProviders().get(1).isEnabled());
            assertTrue("Valid HTTPS provider stays enabled", cfg.getProviders().get(2).isEnabled());
            assertEquals(15000, cfg.getProviders().get(2).getTimeoutMs());
            assertEquals(2, warnings.size());

            // Explicit null providers falls back to default providers on migration
            String nullProviders = "{\"configVersion\": 1, \"providers\": null}";
            Files.writeString(tempDir.resolve("config.json"), nullProviders, StandardCharsets.UTF_8);
            mgr.loadOrCreate();
            assertEquals(MacalotonConfigManager.LoadState.MIGRATED, mgr.getConfigLoadState());
            assertFalse(mgr.getConfig().getProviders().isEmpty());
        } finally {
            deleteDirRecursive(tempDir);
        }
    }

    private static long countBadBackups(Path dir, String prefix) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().startsWith(prefix)).count();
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

    @Test
    public void matchesOwnersCaseInsensitivelyAndNormalizesUrls() {
        MacalotonConfig config = new MacalotonConfig();
        config.setOwnerUsernames(List.of("Alice", "Bob_123"));
        assertTrue(config.isOwner("alice"));
        assertTrue(config.isOwner("BOB_123"));
        assertFalse(config.isOwner("Mallory"));
        assertFalse(config.isOwner(""));

        assertEquals("https://api.openai.com/v1/chat/completions",
                new ProviderConfig("p1", "https://api.openai.com/v1", "m", "k", 5000).resolveChatCompletionsUrl());
        assertEquals("https://api.openai.com/v1/chat/completions",
                new ProviderConfig("p2", "https://api.openai.com/v1/", "m", "k", 5000).resolveChatCompletionsUrl());
        assertEquals("https://example.com/v1/chat/completions",
                new ProviderConfig("p3", "https://example.com", "m", "k", 5000).resolveChatCompletionsUrl());
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                new ProviderConfig("gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "m", "k", 5000).resolveChatCompletionsUrl());
        assertEquals("https://api.z.ai/api/paas/v4/chat/completions",
                new ProviderConfig("zai", "https://api.z.ai/api/paas/v4", "m", "k", 5000).resolveChatCompletionsUrl());
        assertEquals("https://example.com/custom/v1/chat/completions",
                new ProviderConfig("p4", "https://example.com/custom/v1/chat/completions", "m", "k", 5000).resolveChatCompletionsUrl());
    }
}
