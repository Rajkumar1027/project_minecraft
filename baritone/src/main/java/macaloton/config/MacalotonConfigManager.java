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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Loads and reloads {@code config/macaloton/config.json} and {@code config/macaloton/secrets.json},
 * isolating failures between files, backing up invalid {@code config.json} files without touching
 * {@code secrets.json}, and falling back to environment variables for missing/unreadable secrets.
 */
public class MacalotonConfigManager {

    public enum LoadState {
        NOT_LOADED,
        LOADED,
        CREATED_DEFAULT,
        MIGRATED,
        DEFAULTED_ON_ERROR
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final DateTimeFormatter BACKUP_TS_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Path configDir;
    private final Path configFile;
    private final Path secretsFile;
    private final Function<String, String> envLookup;
    private final Consumer<String> warningSink;

    private volatile MacalotonConfig config = MacalotonConfig.createDefault();
    private volatile Map<String, String> secrets = Collections.emptyMap();
    private volatile LoadState configLoadState = LoadState.NOT_LOADED;
    private volatile String lastLoadError;
    private volatile String lastSecretsError;
    private volatile List<String> validationWarnings = Collections.emptyList();

    public MacalotonConfigManager(Path gameDir) {
        this(gameDir.resolve("config").resolve("macaloton"), System::getenv, LOGGER::warn);
    }

    public MacalotonConfigManager(Path configDir, Function<String, String> envLookup) {
        this(configDir, envLookup, LOGGER::warn);
    }

    public MacalotonConfigManager(Path configDir, Function<String, String> envLookup, Consumer<String> warningSink) {
        this.configDir = Objects.requireNonNull(configDir, "configDir");
        this.configFile = configDir.resolve("config.json");
        this.secretsFile = configDir.resolve("secrets.json");
        this.envLookup = Objects.requireNonNull(envLookup, "envLookup");
        this.warningSink = Objects.requireNonNull(warningSink, "warningSink");
    }

    public synchronized void loadOrCreate() {
        this.lastLoadError = null;
        this.lastSecretsError = null;
        List<String> warnings = new ArrayList<>();

        try {
            Files.createDirectories(this.configDir);
        } catch (IOException e) {
            String err = e.getClass().getSimpleName() + ": unable to create config directory";
            this.config = MacalotonConfig.createDefault();
            this.configLoadState = LoadState.DEFAULTED_ON_ERROR;
            this.lastLoadError = err;
            this.secrets = Collections.emptyMap();
            this.lastSecretsError = err;
            this.validationWarnings = Collections.singletonList(err);
            this.warningSink.accept("Macaloton failed to create config directory; using in-memory defaults and environment variables");
            return;
        }

        loadConfigSection(warnings);
        loadSecretsSection(warnings);
        this.validationWarnings = Collections.unmodifiableList(warnings);
    }

    private void loadConfigSection(List<String> warnings) {
        try {
            if (!Files.exists(this.configFile)) {
                MacalotonConfig defaults = MacalotonConfig.createDefault();
                Files.writeString(this.configFile, GSON.toJson(defaults) + "\n", StandardCharsets.UTF_8);
                this.config = defaults;
                this.configLoadState = LoadState.CREATED_DEFAULT;
                return;
            }

            String rawConfig = Files.readString(this.configFile, StandardCharsets.UTF_8);
            JsonObject rootObj = parseConfigObjectStrict(rawConfig);
            MacalotonConfig parsed = GSON.fromJson(rootObj, MacalotonConfig.class);
            if (parsed == null) {
                throw new IllegalArgumentException("Empty parsed config object");
            }
            boolean migrated = validateAndMigrateConfig(parsed, rootObj, warnings);
            this.config = parsed;
            this.configLoadState = migrated ? LoadState.MIGRATED : LoadState.LOADED;
        } catch (Exception e) {
            Path backedUp = backupBadFile(this.configFile);
            this.config = MacalotonConfig.createDefault();
            this.configLoadState = LoadState.DEFAULTED_ON_ERROR;
            String reason = safeReason(e);
            this.lastLoadError = e.getClass().getSimpleName() + ": " + reason;
            String backupName = backedUp != null ? backedUp.getFileName().toString() : "(backup failed)";
            String msg = "Macaloton invalid config.json backed up to " + backupName + "; using defaults in memory (" + this.lastLoadError + ")";
            warnings.add(msg);
            this.warningSink.accept(msg);
        }
    }

    private void loadSecretsSection(List<String> warnings) {
        // Strictly never rename, overwrite, or delete an existing secrets.json.
        try {
            if (!Files.exists(this.secretsFile)) {
                Map<String, String> template = new LinkedHashMap<>();
                template.put("OPENAI_API_KEY", "");
                template.put("OPENROUTER_API_KEY", "");
                template.put("GROQ_API_KEY", "");
                Files.writeString(this.secretsFile, GSON.toJson(template) + "\n", StandardCharsets.UTF_8);
                this.secrets = Collections.emptyMap();
                return;
            }

            String rawSecrets = Files.readString(this.secretsFile, StandardCharsets.UTF_8);
            if (rawSecrets.isBlank()) {
                throw new IllegalArgumentException("Empty secrets.json");
            }
            JsonElement root = JsonParser.parseString(rawSecrets);
            if (!root.isJsonObject()) {
                throw new IllegalArgumentException("secrets.json must be a JSON object");
            }
            JsonObject obj = root.getAsJsonObject();
            Map<String, String> parsed = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                JsonElement val = entry.getValue();
                if (val == null || val.isJsonNull()) {
                    continue;
                }
                if (!val.isJsonPrimitive() || !((JsonPrimitive) val).isString()) {
                    throw new IllegalArgumentException("secrets.json values must be strings");
                }
                parsed.put(entry.getKey(), val.getAsString());
            }
            this.secrets = Collections.unmodifiableMap(parsed);
        } catch (Exception e) {
            this.secrets = Collections.emptyMap();
            this.lastSecretsError = e.getClass().getSimpleName() + ": using environment variables";
            String msg = "Macaloton failed to read secrets.json (" + e.getClass().getSimpleName() + "); using environment variables in memory";
            warnings.add(msg);
            this.warningSink.accept(msg);
        }
    }

    private static JsonObject parseConfigObjectStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Empty config.json");
        }
        JsonElement root = JsonParser.parseString(raw);
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("config.json must be a JSON object");
        }
        JsonObject obj = root.getAsJsonObject();
        validateExpectedTypes(obj);
        return obj;
    }

    private static void validateExpectedTypes(JsonObject obj) {
        requireOptionalNumber(obj, "configVersion");
        requireOptionalBoolean(obj, "automationEnabled");
        requireOptionalBoolean(obj, "whisperRouterEnabled");
        requireOptionalBoolean(obj, "safetyEnabled");
        requireOptionalBoolean(obj, "hudEnabled");
        requireOptionalBoolean(obj, "emergencyDisconnectOnVoidOrLava");
        requireOptionalNumber(obj, "temperature");
        requireOptionalNumber(obj, "maxTokens");
        requireOptionalNumber(obj, "tokenBudget");
        requireOptionalNumber(obj, "minHealthThreshold");
        requireOptionalNumber(obj, "minFoodThreshold");
        requireOptionalString(obj, "systemPrompt");
        requireOptionalString(obj, "rlMode");
        requireOptionalStringArray(obj, "ownerUsernames");
        requireOptionalStringArray(obj, "owners");
        requireOptionalStringArray(obj, "allowedCommandPrefixes");
        requireOptionalStringArray(obj, "blockedCommands");

        if (obj.has("shop") && !obj.get("shop").isJsonNull()) {
            JsonElement shopElem = obj.get("shop");
            if (!shopElem.isJsonObject()) {
                throw new IllegalArgumentException("'shop' must be an object");
            }
            requireOptionalBoolean(shopElem.getAsJsonObject(), "enabled");
        }

        if (obj.has("orders") && !obj.get("orders").isJsonNull()) {
            JsonElement ordersElem = obj.get("orders");
            if (!ordersElem.isJsonObject()) {
                throw new IllegalArgumentException("'orders' must be an object");
            }
            JsonObject oObj = ordersElem.getAsJsonObject();
            requireOptionalBoolean(oObj, "enabled");
            requireOptionalNumber(oObj, "fullnessThreshold");
            requireOptionalStringArray(oObj, "targetPlayers");
            requireOptionalStringArray(oObj, "items");
        }

        if (obj.has("providers") && !obj.get("providers").isJsonNull()) {
            JsonElement providersElem = obj.get("providers");
            if (!providersElem.isJsonArray()) {
                throw new IllegalArgumentException("'providers' must be an array");
            }
            JsonArray arr = providersElem.getAsJsonArray();
            for (JsonElement elem : arr) {
                if (elem == null || elem.isJsonNull()) {
                    continue;
                }
                if (!elem.isJsonObject()) {
                    throw new IllegalArgumentException("Every entry in 'providers' must be an object");
                }
                JsonObject pObj = elem.getAsJsonObject();
                requireOptionalString(pObj, "name");
                requireOptionalString(pObj, "baseUrl");
                requireOptionalString(pObj, "model");
                requireOptionalString(pObj, "secretKey");
                requireOptionalNumber(pObj, "timeoutMs");
                requireOptionalBoolean(pObj, "enabled");
            }
        }
    }

    private boolean validateAndMigrateConfig(MacalotonConfig cfg, JsonObject rawObj, List<String> warnings) {
        boolean migrated = false;

        int rawVersion = rawObj.has("configVersion") && !rawObj.get("configVersion").isJsonNull()
                ? rawObj.get("configVersion").getAsInt()
                : 0;
        if (rawVersion < MacalotonConfig.CURRENT_CONFIG_VERSION) {
            cfg.setConfigVersion(MacalotonConfig.CURRENT_CONFIG_VERSION);
            migrated = true;
        }

        if (!rawObj.has("ownerUsernames") || rawObj.get("ownerUsernames").isJsonNull()) {
            if (rawObj.has("owners") && rawObj.get("owners").isJsonArray()) {
                List<String> aliased = new ArrayList<>();
                for (JsonElement el : rawObj.getAsJsonArray("owners")) {
                    if (el != null && el.isJsonPrimitive() && ((JsonPrimitive) el).isString()) {
                        aliased.add(el.getAsString());
                    }
                }
                cfg.setOwnerUsernames(sanitizeNonBlankStrings(aliased));
                migrated = true;
            } else {
                cfg.setOwnerUsernames(Collections.emptyList());
            }
        } else {
            cfg.setOwnerUsernames(sanitizeNonBlankStrings(cfg.getOwnerUsernames()));
        }

        if (!rawObj.has("allowedCommandPrefixes") || rawObj.get("allowedCommandPrefixes").isJsonNull()) {
            cfg.setAllowedCommandPrefixes(MacalotonConfig.defaultAllowedCommandPrefixes());
            migrated = true;
        } else {
            cfg.setAllowedCommandPrefixes(sanitizeNonBlankStrings(cfg.getAllowedCommandPrefixes()));
        }

        if (!rawObj.has("blockedCommands") || rawObj.get("blockedCommands").isJsonNull()) {
            cfg.setBlockedCommands(MacalotonConfig.defaultBlockedCommands());
            migrated = true;
        } else {
            cfg.setBlockedCommands(sanitizeNonBlankStrings(cfg.getBlockedCommands()));
        }

        if (!rawObj.has("providers") || rawObj.get("providers").isJsonNull()) {
            cfg.setProviders(MacalotonConfig.createDefault().getProviders());
            migrated = true;
        } else {
            List<ProviderConfig> cleanProviders = new ArrayList<>();
            for (ProviderConfig p : cfg.getProviders()) {
                if (p == null) {
                    migrated = true;
                    continue;
                }
                if (p.getTimeoutMs() <= 0) {
                    p.setTimeoutMs(15000);
                    migrated = true;
                }
                if (!ProviderConfig.isValidHttpUrl(p.getBaseUrl())) {
                    if (p.isEnabled()) {
                        p.setEnabled(false);
                        String warn = "Macaloton config disabled provider '" + p.getName() + "' due to invalid baseUrl";
                        warnings.add(warn);
                        this.warningSink.accept(warn);
                    }
                    migrated = true;
                }
                cleanProviders.add(p);
            }
            cfg.setProviders(cleanProviders);
        }

        double temp = cfg.getTemperature();
        if (Double.isNaN(temp) || Double.isInfinite(temp) || temp < 0.0 || temp > 2.0) {
            cfg.setTemperature(0.2);
            migrated = true;
        }
        if (cfg.getMaxTokens() <= 0) {
            cfg.setMaxTokens(256);
            migrated = true;
        }
        double minHp = cfg.getMinHealthThreshold();
        if (Double.isNaN(minHp) || Double.isInfinite(minHp) || minHp < 0.0) {
            cfg.setMinHealthThreshold(6.0);
            migrated = true;
        }
        if (cfg.getTokenBudget() <= 0) {
            cfg.setTokenBudget(100_000);
            migrated = true;
        }
        if (!rawObj.has("hudEnabled")) {
            cfg.setHudEnabled(true);
            migrated = true;
        }
        if (cfg.getRlMode() == null) {
            cfg.setRlMode(MacalotonConfig.RlMode.OFF);
            migrated = true;
        }
        if (!rawObj.has("shop") || rawObj.get("shop").isJsonNull()) {
            cfg.setShop(new MacalotonConfig.ShopConfig());
            migrated = true;
        }
        if (!rawObj.has("orders") || rawObj.get("orders").isJsonNull()) {
            cfg.setOrders(new MacalotonConfig.OrdersConfig());
            migrated = true;
        } else {
            MacalotonConfig.OrdersConfig orders = cfg.getOrders();
            double fullness = orders.getFullnessThreshold();
            if (Double.isNaN(fullness) || Double.isInfinite(fullness)
                    || fullness < MacalotonConfigValidator.MIN_FULLNESS_THRESHOLD
                    || fullness > MacalotonConfigValidator.MAX_FULLNESS_THRESHOLD) {
                orders.setFullnessThreshold(MacalotonConfig.OrdersConfig.DEFAULT_FULLNESS_THRESHOLD);
                migrated = true;
            }
            List<String> validTargets = new ArrayList<>();
            for (String target : sanitizeNonBlankStrings(orders.getTargetPlayers())) {
                if (cfg.isOwner(target) && MacalotonConfigValidator.isValidMinecraftUsername(target)) {
                    validTargets.add(target);
                } else {
                    String warn = "Macaloton config removed non-owner orders target '" + target + "'";
                    warnings.add(warn);
                    this.warningSink.accept(warn);
                    migrated = true;
                }
            }
            orders.setTargetPlayers(validTargets);
            List<String> validItems = new ArrayList<>();
            for (String item : sanitizeNonBlankStrings(orders.getItems())) {
                if (MacalotonConfigValidator.isValidItemId(item)) {
                    validItems.add(item.toLowerCase(Locale.ROOT));
                } else {
                    migrated = true;
                }
            }
            orders.setItems(validItems);
        }

        return migrated;
    }

    private static List<String> sanitizeNonBlankStrings(List<String> input) {
        List<String> clean = new ArrayList<>();
        if (input != null) {
            for (String s : input) {
                if (s != null && !s.isBlank()) {
                    clean.add(s.trim());
                }
            }
        }
        return clean;
    }

    private static void requireOptionalBoolean(JsonObject obj, String field) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return;
        }
        JsonElement el = obj.get(field);
        if (!el.isJsonPrimitive() || !((JsonPrimitive) el).isBoolean()) {
            throw new IllegalArgumentException("'" + field + "' must be a boolean");
        }
    }

    private static void requireOptionalNumber(JsonObject obj, String field) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return;
        }
        JsonElement el = obj.get(field);
        if (!el.isJsonPrimitive() || !((JsonPrimitive) el).isNumber()) {
            throw new IllegalArgumentException("'" + field + "' must be a number");
        }
    }

    private static void requireOptionalString(JsonObject obj, String field) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return;
        }
        JsonElement el = obj.get(field);
        if (!el.isJsonPrimitive() || !((JsonPrimitive) el).isString()) {
            throw new IllegalArgumentException("'" + field + "' must be a string");
        }
    }

    private static void requireOptionalStringArray(JsonObject obj, String field) {
        if (!obj.has(field) || obj.get(field).isJsonNull()) {
            return;
        }
        JsonElement el = obj.get(field);
        if (!el.isJsonArray()) {
            throw new IllegalArgumentException("'" + field + "' must be an array");
        }
        for (JsonElement item : el.getAsJsonArray()) {
            if (item == null || item.isJsonNull()) {
                continue;
            }
            if (!item.isJsonPrimitive() || !((JsonPrimitive) item).isString()) {
                throw new IllegalArgumentException("Every entry in '" + field + "' must be a string");
            }
        }
    }

    private Path backupBadFile(Path sourceFile) {
        try {
            if (!Files.exists(sourceFile)) {
                return null;
            }
            String stamp = BACKUP_TS_FMT.format(Instant.now());
            String baseName = sourceFile.getFileName().toString() + ".bad-" + stamp;
            Path target = sourceFile.resolveSibling(baseName);
            int counter = 1;
            while (Files.exists(target)) {
                target = sourceFile.resolveSibling(baseName + "-" + counter++);
            }
            Files.move(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String safeReason(Throwable t) {
        if (t instanceof IllegalArgumentException && t.getMessage() != null && !t.getMessage().isBlank()) {
            return t.getMessage();
        }
        return t.getClass().getSimpleName();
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

    public LoadState getConfigLoadState() {
        return configLoadState;
    }

    public String getLastLoadError() {
        if (lastLoadError != null) {
            return lastLoadError;
        }
        return lastSecretsError;
    }

    public String getLastConfigError() {
        return lastLoadError;
    }

    public String getLastSecretsError() {
        return lastSecretsError;
    }

    public List<String> getValidationWarnings() {
        return validationWarnings;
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

    public synchronized List<String> getEditableSecretKeys() {
        Set<String> keys = new LinkedHashSet<>();
        if (this.config != null) {
            for (ProviderConfig p : this.config.getProviders()) {
                if (p != null && !p.getSecretKey().isBlank()) {
                    keys.add(p.getSecretKey());
                }
            }
        }
        if (this.secrets != null) {
            for (String k : this.secrets.keySet()) {
                if (k != null && !k.isBlank()) {
                    keys.add(k.trim());
                }
            }
        }
        return new ArrayList<>(keys);
    }

    public boolean hasStoredFileSecret(String secretKey) {
        if (secretKey == null || secretKey.isBlank()) {
            return false;
        }
        String val = this.secrets.get(secretKey.trim());
        return val != null && !val.isBlank();
    }

    public synchronized void saveConfig(MacalotonConfig updated) throws IOException {
        MacalotonConfigValidator.ValidationResult result = MacalotonConfigValidator.validateForSave(updated);
        if (!result.valid()) {
            throw new IllegalArgumentException(result.errorMessage());
        }
        Files.createDirectories(this.configDir);
        writeAtomic(this.configFile, GSON.toJson(result.normalized()) + "\n");
        this.config = result.normalized();
        this.configLoadState = LoadState.LOADED;
        this.lastLoadError = null;
    }

    public synchronized void saveSecrets(Map<String, String> updatedKeys) throws IOException {
        if (updatedKeys == null) {
            throw new IllegalArgumentException("Secrets update map cannot be null");
        }
        Files.createDirectories(this.configDir);
        Map<String, String> merged = new LinkedHashMap<>(this.secrets);
        for (Map.Entry<String, String> entry : updatedKeys.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                continue;
            }
            String key = entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            merged.put(key, value);
        }
        writeAtomic(this.secretsFile, GSON.toJson(merged) + "\n");
        this.secrets = Collections.unmodifiableMap(merged);
        this.lastSecretsError = null;
    }

    private static void writeAtomic(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
