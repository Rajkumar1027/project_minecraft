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

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Non-secret runtime configuration persisted in {@code config/macaloton/config.json}.
 */
public class MacalotonConfig {

    public static final int CURRENT_CONFIG_VERSION = 2;

    public static final String DEFAULT_SYSTEM_PROMPT =
            "You are Macaloton, an autonomous Minecraft agent running on Macaloton. "
                    + "Translate the owner's whisper into Macaloton/Macaloton commands. "
                    + "Respond ONLY with strict JSON of the form "
                    + "{\"commands\": [\"...\"], \"reply\": \"...\"} with no markdown or extra text. "
                    + "Commands must omit any leading # or / prefix (e.g. \"goto 100 64 -50\", \"mine diamond_ore 8\", \"stop\"). "
                    + "Keep reply concise (under 140 characters).";

    @SerializedName("configVersion")
    private int configVersion = CURRENT_CONFIG_VERSION;

    @SerializedName("automationEnabled")
    private boolean automationEnabled = false;

    @SerializedName("whisperRouterEnabled")
    private boolean whisperRouterEnabled = true;

    @SerializedName("ownerUsernames")
    private List<String> ownerUsernames = new ArrayList<>();

    @SerializedName("systemPrompt")
    private String systemPrompt = DEFAULT_SYSTEM_PROMPT;

    @SerializedName("temperature")
    private double temperature = 0.2;

    @SerializedName("maxTokens")
    private int maxTokens = 256;

    @SerializedName("providers")
    private List<ProviderConfig> providers = new ArrayList<>();

    @SerializedName("safetyEnabled")
    private boolean safetyEnabled = true;

    @SerializedName("allowedCommandPrefixes")
    private List<String> allowedCommandPrefixes = new ArrayList<>(defaultAllowedCommandPrefixes());

    @SerializedName("blockedCommands")
    private List<String> blockedCommands = new ArrayList<>(defaultBlockedCommands());

    @SerializedName("minHealthThreshold")
    private double minHealthThreshold = 6.0;

    @SerializedName("minFoodThreshold")
    private int minFoodThreshold = 4;

    @SerializedName("emergencyDisconnectOnVoidOrLava")
    private boolean emergencyDisconnectOnVoidOrLava = true;

    public static List<String> defaultAllowedCommandPrefixes() {
        return Arrays.asList(
                "goto", "mine", "farm", "follow", "pickup", "explore",
                "build", "litematica", "come", "axis", "tunnel", "surface",
                "thisway", "goal", "path", "stop", "cancel", "pause",
                "resume", "paused", "eta", "status", "help", "waypoints",
                "find", "sel", "elytra", "macaloton status", "macaloton stop",
                "macaloton help", "macaloton version", "macaloton commands"
        );
    }

    public static List<String> defaultBlockedCommands() {
        return Arrays.asList(
                "set", "reset", "repack", "saveall", "reloadall",
                "blacklist", "click", "macaloton reload", "macaloton safety",
                "op", "deop", "ban", "kick", "give", "gamemode", "tp", "kill", "clear"
        );
    }

    public static MacalotonConfig createDefault() {
        MacalotonConfig config = new MacalotonConfig();
        config.providers = new ArrayList<>(Arrays.asList(
                new ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", "OPENAI_API_KEY", 15000),
                new ProviderConfig("openrouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", "OPENROUTER_API_KEY", 15000),
                new ProviderConfig("groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "GROQ_API_KEY", 15000)
        ));
        return config;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public int getConfigVersion() {
        return configVersion;
    }

    public void setConfigVersion(int configVersion) {
        this.configVersion = configVersion;
    }

    public boolean isAutomationEnabled() {
        return automationEnabled;
    }

    public void setAutomationEnabled(boolean automationEnabled) {
        this.automationEnabled = automationEnabled;
    }

    public boolean isWhisperRouterEnabled() {
        return whisperRouterEnabled;
    }

    public void setWhisperRouterEnabled(boolean whisperRouterEnabled) {
        this.whisperRouterEnabled = whisperRouterEnabled;
    }

    public List<String> getOwnerUsernames() {
        return ownerUsernames == null ? Collections.emptyList() : Collections.unmodifiableList(ownerUsernames);
    }

    public void setOwnerUsernames(List<String> ownerUsernames) {
        this.ownerUsernames = ownerUsernames == null ? new ArrayList<>() : new ArrayList<>(ownerUsernames);
    }

    public boolean isOwner(String username) {
        if (username == null || username.isBlank() || ownerUsernames == null) {
            return false;
        }
        String candidate = username.trim();
        for (String owner : ownerUsernames) {
            if (owner != null && !owner.isBlank() && owner.trim().equalsIgnoreCase(candidate)) {
                return true;
            }
        }
        return false;
    }

    public String getSystemPrompt() {
        return systemPrompt == null || systemPrompt.isBlank() ? DEFAULT_SYSTEM_PROMPT : systemPrompt;
    }

    public double getTemperature() {
        return temperature;
    }

    public int getMaxTokens() {
        return maxTokens > 0 ? maxTokens : 256;
    }

    public List<ProviderConfig> getProviders() {
        return providers == null ? Collections.emptyList() : Collections.unmodifiableList(providers);
    }

    public void setProviders(List<ProviderConfig> providers) {
        this.providers = providers == null ? new ArrayList<>() : new ArrayList<>(providers);
    }

    public boolean isSafetyEnabled() {
        return safetyEnabled;
    }

    public void setSafetyEnabled(boolean safetyEnabled) {
        this.safetyEnabled = safetyEnabled;
    }

    public List<String> getAllowedCommandPrefixes() {
        return allowedCommandPrefixes == null ? Collections.emptyList() : Collections.unmodifiableList(allowedCommandPrefixes);
    }

    public void setAllowedCommandPrefixes(List<String> allowedCommandPrefixes) {
        this.allowedCommandPrefixes = allowedCommandPrefixes == null ? new ArrayList<>() : new ArrayList<>(allowedCommandPrefixes);
    }

    public List<String> getBlockedCommands() {
        return blockedCommands == null ? Collections.emptyList() : Collections.unmodifiableList(blockedCommands);
    }

    public void setBlockedCommands(List<String> blockedCommands) {
        this.blockedCommands = blockedCommands == null ? new ArrayList<>() : new ArrayList<>(blockedCommands);
    }

    public double getMinHealthThreshold() {
        return minHealthThreshold;
    }

    public void setMinHealthThreshold(double minHealthThreshold) {
        this.minHealthThreshold = minHealthThreshold;
    }

    public int getMinFoodThreshold() {
        return minFoodThreshold;
    }

    public void setMinFoodThreshold(int minFoodThreshold) {
        this.minFoodThreshold = minFoodThreshold;
    }

    public boolean isEmergencyDisconnectOnVoidOrLava() {
        return emergencyDisconnectOnVoidOrLava;
    }

    public void setEmergencyDisconnectOnVoidOrLava(boolean emergencyDisconnectOnVoidOrLava) {
        this.emergencyDisconnectOnVoidOrLava = emergencyDisconnectOnVoidOrLava;
    }
}
