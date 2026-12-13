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

package macaloton.api;

import macaloton.api.utils.SettingsUtil;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingsUtilResilienceTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void skipsBadLinesWithoutRenamingFileAndHandlesEmptyAndMissing() throws Exception {
        Path gameDir = Files.createTempDirectory("macaloton-settings-lines");
        try {
            Settings defaults = new Settings();
            List<String> msgs = new ArrayList<>();
            SettingsUtil.readAndApply(defaults, gameDir, SettingsUtil.SETTINGS_DEFAULT_NAME, msgs::add);
            assertTrue(msgs.stream().anyMatch(m -> m.contains("not found")));

            Path cfgDir = gameDir.resolve("config").resolve("macaloton");
            Files.createDirectories(cfgDir);
            Path settingsFile = cfgDir.resolve(SettingsUtil.SETTINGS_DEFAULT_NAME);

            // Empty settings file keeps defaults
            Files.writeString(settingsFile, "", StandardCharsets.UTF_8);
            Settings empty = new Settings();
            msgs.clear();
            SettingsUtil.readAndApply(empty, gameDir, SettingsUtil.SETTINGS_DEFAULT_NAME, msgs::add);
            assertTrue(msgs.isEmpty());
            assertTrue(empty.smoothLook.value);

            // Bad lines are skipped while valid lines are still applied and file is NOT moved
            Files.writeString(settingsFile, String.join("\n",
                    "smoothLook false",
                    "line_without_space",
                    "smoothLookTicks not_an_integer",
                    "nonExistentSetting 123",
                    "freeLook true"
            ) + "\n", StandardCharsets.UTF_8);

            Settings mixed = new Settings();
            msgs.clear();
            SettingsUtil.readAndApply(mixed, gameDir, SettingsUtil.SETTINGS_DEFAULT_NAME, msgs::add);

            assertFalse(mixed.smoothLook.value);
            assertTrue(mixed.freeLook.value);
            assertEquals(Integer.valueOf(10), mixed.smoothLookTicks.value);
            assertEquals(3, msgs.size());
            assertTrue("Valid settings file with bad lines must NOT be renamed", Files.exists(settingsFile));
            assertEquals(0, countWithPrefix(cfgDir, SettingsUtil.SETTINGS_DEFAULT_NAME + ".bad-"));
        } finally {
            deleteDirRecursive(gameDir);
        }
    }

    @Test
    public void backsUpOnlyWhenWholeSettingsFileIsUnreadable() throws Exception {
        Path gameDir = Files.createTempDirectory("macaloton-settings-unreadable");
        try {
            Path cfgDir = gameDir.resolve("config").resolve("macaloton");
            Files.createDirectories(cfgDir);
            Path settingsFile = cfgDir.resolve(SettingsUtil.SETTINGS_DEFAULT_NAME);

            // Invalid UTF-8 byte sequence makes BufferedReader throw MalformedInputException
            Files.write(settingsFile, new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0x80, (byte) 0x81});

            Settings settings = new Settings();
            List<String> msgs = new ArrayList<>();
            SettingsUtil.readAndApply(settings, gameDir, SettingsUtil.SETTINGS_DEFAULT_NAME, msgs::add);

            assertFalse("Unreadable settings file must be moved to .bad-<timestamp>", Files.exists(settingsFile));
            assertEquals(1, countWithPrefix(cfgDir, SettingsUtil.SETTINGS_DEFAULT_NAME + ".bad-"));
            assertTrue(msgs.stream().anyMatch(m -> m.contains(".bad-")));
        } finally {
            deleteDirRecursive(gameDir);
        }
    }

    @Test
    public void readsLegacyBaritoneSettingsWithAliasMappingWhenMacalotonFileMissing() throws Exception {
        Path gameDir = Files.createTempDirectory("macaloton-settings-legacy");
        try {
            Path legacyDir = gameDir.resolve("baritone");
            Files.createDirectories(legacyDir);
            Files.writeString(legacyDir.resolve("settings.txt"), String.join("\n",
                    "shortBaritonePrefix true",
                    "allowJumpAt256 true",
                    "smoothLookTicks 6"
            ) + "\n", StandardCharsets.UTF_8);

            Settings settings = new Settings();
            List<String> msgs = new ArrayList<>();
            SettingsUtil.readAndApply(settings, gameDir, SettingsUtil.SETTINGS_DEFAULT_NAME, msgs::add);

            assertTrue("Legacy shortBaritonePrefix should map to shortMacalotonPrefix", settings.shortMacalotonPrefix.value);
            assertTrue("Legacy allowJumpAt256 should map to allowJumpAtBuildLimit", settings.allowJumpAtBuildLimit.value);
            assertEquals(Integer.valueOf(6), settings.smoothLookTicks.value);
            assertTrue(msgs.stream().anyMatch(m -> m.contains("legacy Baritone settings")));
        } finally {
            deleteDirRecursive(gameDir);
        }
    }

    private static long countWithPrefix(Path dir, String prefix) throws Exception {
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
}
