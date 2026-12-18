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

    public static final int CURRENT_CONFIG_VERSION = 3;

    public enum RlMode {
        OFF("Off"),
        TRAINING("Training"),
        TESTING("Testing");

        private final String displayName;

        RlMode(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }

        public RlMode next() {
            RlMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    public static class ShopConfig {
        @SerializedName("enabled")
        private boolean enabled = false;

        public ShopConfig() {
        }

        public ShopConfig(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public ShopConfig copy() {
            return new ShopConfig(this.enabled);
        }
    }

    public static class OrdersConfig {
        public static final double DEFAULT_FULLNESS_THRESHOLD = 0.85;
        public static final boolean DEFAULT_AUTO_TRIGGER = true;
        public static final int DEFAULT_CLICK_DELAY_TICKS = 2;
        public static final int DEFAULT_COOLDOWN_SECONDS = 15;
        public static final boolean DEFAULT_SOUND_ENABLED = true;
        public static final boolean DEFAULT_CHAT_MESSAGES_ENABLED = true;

        @SerializedName("enabled")
        private boolean enabled = false;

        @SerializedName("autoTrigger")
        private boolean autoTrigger = DEFAULT_AUTO_TRIGGER;

        @SerializedName("targetPlayers")
        private List<String> targetPlayers = new ArrayList<>();

        @SerializedName("items")
        private List<String> items = new ArrayList<>();

        @SerializedName("fullnessThreshold")
        private double fullnessThreshold = DEFAULT_FULLNESS_THRESHOLD;

        @SerializedName("clickDelayTicks")
        private int clickDelayTicks = DEFAULT_CLICK_DELAY_TICKS;

        @SerializedName("cooldownSeconds")
        private int cooldownSeconds = DEFAULT_COOLDOWN_SECONDS;

        @SerializedName("soundEnabled")
        private boolean soundEnabled = DEFAULT_SOUND_ENABLED;

        @SerializedName("chatMessagesEnabled")
        private boolean chatMessagesEnabled = DEFAULT_CHAT_MESSAGES_ENABLED;

        public OrdersConfig() {
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isAutoTrigger() {
            return autoTrigger;
        }

        public void setAutoTrigger(boolean autoTrigger) {
            this.autoTrigger = autoTrigger;
        }

        public List<String> getTargetPlayers() {
            return targetPlayers == null ? Collections.emptyList() : Collections.unmodifiableList(targetPlayers);
        }

        public void setTargetPlayers(List<String> targetPlayers) {
            this.targetPlayers = targetPlayers == null ? new ArrayList<>() : new ArrayList<>(targetPlayers);
        }

        public List<String> getItems() {
            return items == null ? Collections.emptyList() : Collections.unmodifiableList(items);
        }

        public void setItems(List<String> items) {
            this.items = items == null ? new ArrayList<>() : new ArrayList<>(items);
        }

        public double getFullnessThreshold() {
            return fullnessThreshold;
        }

        public void setFullnessThreshold(double fullnessThreshold) {
            this.fullnessThreshold = fullnessThreshold;
        }

        public int getClickDelayTicks() {
            return Math.max(0, Math.min(20, clickDelayTicks));
        }

        public void setClickDelayTicks(int clickDelayTicks) {
            this.clickDelayTicks = Math.max(0, Math.min(20, clickDelayTicks));
        }

        public int getCooldownSeconds() {
            return Math.max(1, Math.min(300, cooldownSeconds));
        }

        public void setCooldownSeconds(int cooldownSeconds) {
            this.cooldownSeconds = Math.max(1, Math.min(300, cooldownSeconds));
        }

        public boolean isSoundEnabled() {
            return soundEnabled;
        }

        public void setSoundEnabled(boolean soundEnabled) {
            this.soundEnabled = soundEnabled;
        }

        public boolean isChatMessagesEnabled() {
            return chatMessagesEnabled;
        }

        public void setChatMessagesEnabled(boolean chatMessagesEnabled) {
            this.chatMessagesEnabled = chatMessagesEnabled;
        }

        public OrdersConfig copy() {
            OrdersConfig copy = new OrdersConfig();
            copy.setEnabled(this.enabled);
            copy.setAutoTrigger(this.autoTrigger);
            copy.setTargetPlayers(this.getTargetPlayers());
            copy.setItems(this.getItems());
            copy.setFullnessThreshold(this.fullnessThreshold);
            copy.setClickDelayTicks(this.getClickDelayTicks());
            copy.setCooldownSeconds(this.getCooldownSeconds());
            copy.setSoundEnabled(this.soundEnabled);
            copy.setChatMessagesEnabled(this.chatMessagesEnabled);
            return copy;
        }
    }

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

    @SerializedName("hudEnabled")
    private boolean hudEnabled = true;

    @SerializedName("rlMode")
    private RlMode rlMode = RlMode.OFF;

    @SerializedName("tokenBudget")
    private int tokenBudget = 100_000;

    @SerializedName("shop")
    private ShopConfig shop = new ShopConfig();

    @SerializedName("orders")
    private OrdersConfig orders = new OrdersConfig();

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

    public boolean isHudEnabled() {
        return hudEnabled;
    }

    public void setHudEnabled(boolean hudEnabled) {
        this.hudEnabled = hudEnabled;
    }

    public RlMode getRlMode() {
        return rlMode == null ? RlMode.OFF : rlMode;
    }

    public void setRlMode(RlMode rlMode) {
        this.rlMode = rlMode == null ? RlMode.OFF : rlMode;
    }

    public int getTokenBudget() {
        return tokenBudget;
    }

    public void setTokenBudget(int tokenBudget) {
        this.tokenBudget = tokenBudget;
    }

    public ShopConfig getShop() {
        if (shop == null) {
            shop = new ShopConfig();
        }
        return shop;
    }

    public void setShop(ShopConfig shop) {
        this.shop = shop == null ? new ShopConfig() : shop;
    }

    public OrdersConfig getOrders() {
        if (orders == null) {
            orders = new OrdersConfig();
        }
        return orders;
    }

    public void setOrders(OrdersConfig orders) {
        this.orders = orders == null ? new OrdersConfig() : orders;
    }

    public boolean isShopEffective() {
        return isAutomationEnabled() && getShop().isEnabled();
    }

    public boolean isOrdersEffective() {
        return isAutomationEnabled() && getOrders().isEnabled();
    }

    public MacalotonConfig copy() {
        MacalotonConfig clone = new MacalotonConfig();
        clone.setConfigVersion(this.configVersion);
        clone.setAutomationEnabled(this.automationEnabled);
        clone.setWhisperRouterEnabled(this.whisperRouterEnabled);
        clone.setOwnerUsernames(this.getOwnerUsernames());
        clone.systemPrompt = this.systemPrompt;
        clone.setTemperature(this.temperature);
        clone.setMaxTokens(this.maxTokens);
        List<ProviderConfig> clonedProviders = new ArrayList<>();
        for (ProviderConfig p : this.getProviders()) {
            if (p != null) {
                clonedProviders.add(p.copy());
            }
        }
        clone.setProviders(clonedProviders);
        clone.setSafetyEnabled(this.safetyEnabled);
        clone.setAllowedCommandPrefixes(this.getAllowedCommandPrefixes());
        clone.setBlockedCommands(this.getBlockedCommands());
        clone.setMinHealthThreshold(this.minHealthThreshold);
        clone.setMinFoodThreshold(this.minFoodThreshold);
        clone.setEmergencyDisconnectOnVoidOrLava(this.emergencyDisconnectOnVoidOrLava);
        clone.setHudEnabled(this.hudEnabled);
        clone.setRlMode(this.getRlMode());
        clone.setTokenBudget(this.tokenBudget);
        clone.setShop(this.getShop().copy());
        clone.setOrders(this.getOrders().copy());
        return clone;
    }
}
