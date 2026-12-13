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
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MacalotonConfigUiValidationTest {

    @Test
    public void defaultsKeepAutomationShopAndOrdersDisabled() {
        MacalotonConfig cfg = MacalotonConfig.createDefault();
        assertFalse(cfg.isAutomationEnabled());
        assertFalse(cfg.getShop().isEnabled());
        assertFalse(cfg.getOrders().isEnabled());
        assertFalse(cfg.isShopEffective());
        assertFalse(cfg.isOrdersEffective());
        assertTrue(cfg.isHudEnabled());
        assertEquals(MacalotonConfig.RlMode.OFF, cfg.getRlMode());
        assertEquals(100_000, cfg.getTokenBudget());
    }

    @Test
    public void rejectsNonOwnerInOrdersTargetPlayers() {
        MacalotonConfig draft = MacalotonConfig.createDefault();
        draft.setOwnerUsernames(List.of("Alice", "Bob_1"));
        draft.getOrders().setTargetPlayers(List.of("Alice", "Mallory"));

        MacalotonConfigValidator.ValidationResult result = MacalotonConfigValidator.validateForSave(draft);
        assertFalse(result.valid());
        assertNotNull(result.errorMessage());
        assertTrue(result.errorMessage().contains("allowlist"));

        try {
            MacalotonConfigValidator.validateOrdersTargetPlayers(List.of("Mallory"), List.of("Alice"));
            fail("Expected non-owner target player to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("allowlist"));
        }

        // Case-insensitive match against owner allowlist should succeed and deduplicate
        List<String> validTargets = MacalotonConfigValidator.validateOrdersTargetPlayers(
                List.of("alice", "Bob_1", "ALICE"),
                List.of("Alice", "Bob_1")
        );
        assertEquals(List.of("alice", "Bob_1"), validTargets);
    }

    @Test
    public void validatesNumericBoundsAndRejectsInvalidUsernamesAndItemIds() {
        assertEquals(5000, MacalotonConfigValidator.parseTokenBudget("5000"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseTokenBudget("0"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseTokenBudget("-10"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseTokenBudget("abc"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseTokenBudget("   "));

        assertEquals(0.75, MacalotonConfigValidator.parseFullnessThreshold("0.75"), 1e-6);
        assertEquals(1.0, MacalotonConfigValidator.parseFullnessThreshold("1.0"), 1e-6);
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseFullnessThreshold("0.0"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseFullnessThreshold("1.05"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseFullnessThreshold("NaN"));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.parseFullnessThreshold("not-a-number"));

        assertThrowsIllegalArg(() -> MacalotonConfigValidator.normalizeAndValidateOwners(List.of("Invalid Space")));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.normalizeAndValidateOwners(List.of("WayTooLongUsername17")));
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.normalizeAndValidateOwners(List.of("  ")));

        List<String> items = MacalotonConfigValidator.normalizeAndValidateItemIds(List.of("Minecraft:Cobblestone", "oak_log"));
        assertEquals(List.of("minecraft:cobblestone", "oak_log"), items);
        assertThrowsIllegalArg(() -> MacalotonConfigValidator.normalizeAndValidateItemIds(List.of("bad item id!")));
    }

    @Test
    public void saveConfigAndSecretsMaintainStrictSecretIsolationAndAtomicPersistence() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-ui-save");
        try {
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, k -> null, s -> {});
            mgr.loadOrCreate();

            MacalotonConfig valid = MacalotonConfig.createDefault();
            valid.setOwnerUsernames(List.of("OwnerOne"));
            valid.setAutomationEnabled(true);
            valid.getShop().setEnabled(true);
            valid.getOrders().setEnabled(true);
            valid.getOrders().setTargetPlayers(List.of("OwnerOne"));
            valid.getOrders().setItems(List.of("minecraft:oak_log", "minecraft:cobblestone"));
            valid.getOrders().setFullnessThreshold(0.9);
            valid.setHudEnabled(false);
            valid.setRlMode(MacalotonConfig.RlMode.TRAINING);
            valid.setTokenBudget(250_000);

            mgr.saveConfig(valid);
            mgr.saveSecrets(Map.of("OPENAI_API_KEY", "sk-test-secret-12345"));

            String rawConfig = Files.readString(tempDir.resolve("config.json"), StandardCharsets.UTF_8);
            String rawSecrets = Files.readString(tempDir.resolve("secrets.json"), StandardCharsets.UTF_8);

            assertFalse("Secrets must NEVER serialize into config.json", rawConfig.contains("sk-test-secret-12345"));
            assertFalse("Mongo/DB fields must be absent in this gate", rawConfig.toLowerCase().contains("mongouri"));
            assertFalse("Mongo/DB fields must be absent in secrets.json", rawSecrets.toLowerCase().contains("mongouri"));
            assertTrue("API key must be persisted into secrets.json", rawSecrets.contains("sk-test-secret-12345"));

            // Attempt an invalid atomic save; disk config must stay unchanged
            MacalotonConfig invalid = valid.copy();
            invalid.getOrders().setTargetPlayers(List.of("Intruder"));
            try {
                mgr.saveConfig(invalid);
                fail("Invalid config save should throw IllegalArgumentException");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("allowlist"));
            }

            String afterFailedSave = Files.readString(tempDir.resolve("config.json"), StandardCharsets.UTF_8);
            assertEquals("Failed validation must leave config.json unchanged", rawConfig, afterFailedSave);

            // Reload fresh manager and confirm everything round-trips cleanly
            MacalotonConfigManager reloaded = new MacalotonConfigManager(tempDir, k -> null, s -> {});
            reloaded.loadOrCreate();
            MacalotonConfig loadedCfg = reloaded.getConfig();
            assertEquals(List.of("OwnerOne"), loadedCfg.getOwnerUsernames());
            assertTrue(loadedCfg.isAutomationEnabled());
            assertTrue(loadedCfg.isShopEffective());
            assertTrue(loadedCfg.isOrdersEffective());
            assertEquals(List.of("OwnerOne"), loadedCfg.getOrders().getTargetPlayers());
            assertEquals(List.of("minecraft:oak_log", "minecraft:cobblestone"), loadedCfg.getOrders().getItems());
            assertEquals(0.9, loadedCfg.getOrders().getFullnessThreshold(), 1e-6);
            assertFalse(loadedCfg.isHudEnabled());
            assertEquals(MacalotonConfig.RlMode.TRAINING, loadedCfg.getRlMode());
            assertEquals(250_000, loadedCfg.getTokenBudget());
            assertEquals("sk-test-secret-12345", reloaded.resolveSecret("OPENAI_API_KEY"));
        } finally {
            deleteDirRecursive(tempDir);
        }
    }

    private static void assertThrowsIllegalArg(Runnable action) {
        try {
            action.run();
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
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
