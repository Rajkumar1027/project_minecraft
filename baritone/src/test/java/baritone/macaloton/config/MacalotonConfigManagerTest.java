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

package baritone.macaloton.config;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
            assertFalse(mgr.getConfig().getProviders().isEmpty());

            // Secrets file starts with empty placeholders, so env fallback is used
            assertEquals("env-openai-key", mgr.resolveSecret("OPENAI_API_KEY"));
            assertEquals("env-groq-key", mgr.resolveSecret("GROQ_API_KEY"));
            assertNull(mgr.resolveSecret("OPENROUTER_API_KEY"));

            // Secrets file overrides env when populated
            Files.writeString(mgr.getSecretsFile(), "{\"OPENAI_API_KEY\": \"file-openai-key\"}\n", StandardCharsets.UTF_8);
            mgr.loadOrCreate();
            assertEquals("file-openai-key", mgr.resolveSecret("OPENAI_API_KEY"));
        } finally {
            Files.deleteIfExists(tempDir.resolve("config.json"));
            Files.deleteIfExists(tempDir.resolve("secrets.json"));
            Files.deleteIfExists(tempDir);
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
