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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Loads and reloads {@code config/macaloton/config.json} and {@code config/macaloton/secrets.json},
 * falling back to OS environment variables when a secret key is absent or blank in {@code secrets.json}.
 */
public class MacalotonConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Type SECRETS_MAP_TYPE = new TypeToken<Map<String, String>>() {}.getType();

    private final Path configDir;
    private final Path configFile;
    private final Path secretsFile;
    private final Function<String, String> envLookup;

    private volatile MacalotonConfig config = MacalotonConfig.createDefault();
    private volatile Map<String, String> secrets = Collections.emptyMap();
    private volatile String lastLoadError;

    public MacalotonConfigManager(Path gameDir) {
        this(gameDir.resolve("config").resolve("macaloton"), System::getenv);
    }

    public MacalotonConfigManager(Path configDir, Function<String, String> envLookup) {
        this.configDir = Objects.requireNonNull(configDir, "configDir");
        this.configFile = configDir.resolve("config.json");
        this.secretsFile = configDir.resolve("secrets.json");
        this.envLookup = Objects.requireNonNull(envLookup, "envLookup");
    }

    public synchronized void loadOrCreate() {
        this.lastLoadError = null;
        try {
            Files.createDirectories(this.configDir);

            if (!Files.exists(this.configFile)) {
                MacalotonConfig defaults = MacalotonConfig.createDefault();
                Files.writeString(this.configFile, GSON.toJson(defaults) + "\n", StandardCharsets.UTF_8);
            }
            if (!Files.exists(this.secretsFile)) {
                Map<String, String> template = new LinkedHashMap<>();
                template.put("OPENAI_API_KEY", "");
                template.put("OPENROUTER_API_KEY", "");
                template.put("GROQ_API_KEY", "");
                Files.writeString(this.secretsFile, GSON.toJson(template) + "\n", StandardCharsets.UTF_8);
            }

            String configJson = Files.readString(this.configFile, StandardCharsets.UTF_8);
            MacalotonConfig parsedConfig = GSON.fromJson(configJson, MacalotonConfig.class);
            this.config = parsedConfig != null ? parsedConfig : MacalotonConfig.createDefault();

            String secretsJson = Files.readString(this.secretsFile, StandardCharsets.UTF_8);
            Map<String, String> parsedSecrets = GSON.fromJson(secretsJson, SECRETS_MAP_TYPE);
            this.secrets = parsedSecrets != null ? Collections.unmodifiableMap(new LinkedHashMap<>(parsedSecrets)) : Collections.emptyMap();
        } catch (Exception e) {
            this.lastLoadError = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public MacalotonConfig getConfig() {
        return config;
    }

    public Path getConfigDir() {
        return configDir;
    }

    public Path getConfigFile() {
        return configFile;
    }

    public Path getSecretsFile() {
        return secretsFile;
    }

    public String getLastLoadError() {
        return lastLoadError;
    }

    /**
     * Resolves an API key from {@code secrets.json} first, then falls back to environment variables.
     */
    public String resolveSecret(String secretKey) {
        if (secretKey == null || secretKey.isBlank()) {
            return null;
        }
        String key = secretKey.trim();
        String fromFile = this.secrets.get(key);
        if (fromFile != null && !fromFile.isBlank()) {
            return fromFile.trim();
        }
        String exactEnv = this.envLookup.apply(key);
        if (exactEnv != null && !exactEnv.isBlank()) {
            return exactEnv.trim();
        }
        String normalizedKey = key.toUpperCase(Locale.ROOT).replace('-', '_').replace('.', '_');
        if (!normalizedKey.equals(key)) {
            String normalizedEnv = this.envLookup.apply(normalizedKey);
            if (normalizedEnv != null && !normalizedEnv.isBlank()) {
                return normalizedEnv.trim();
            }
        }
        return null;
    }

    public void saveConfig(MacalotonConfig updated) throws IOException {
        Files.createDirectories(this.configDir);
        Files.writeString(this.configFile, GSON.toJson(updated) + "\n", StandardCharsets.UTF_8);
        this.config = updated;
    }
}
