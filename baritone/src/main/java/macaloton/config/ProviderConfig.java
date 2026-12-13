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

import java.net.URI;

/**
 * Configuration entry for a single OpenAI-compatible LLM provider.
 */
public class ProviderConfig {

    @SerializedName("name")
    private String name;

    @SerializedName("baseUrl")
    private String baseUrl;

    @SerializedName("model")
    private String model;

    @SerializedName("secretKey")
    private String secretKey;

    @SerializedName("timeoutMs")
    private int timeoutMs = 15000;

    @SerializedName("enabled")
    private boolean enabled = true;

    public ProviderConfig() {
    }

    public ProviderConfig(String name, String baseUrl, String model, String secretKey, int timeoutMs) {
        this(name, baseUrl, model, secretKey, timeoutMs, true);
    }

    public ProviderConfig(String name, String baseUrl, String model, String secretKey, int timeoutMs, boolean enabled) {
        this.name = name;
        this.baseUrl = baseUrl;
        this.model = model;
        this.secretKey = secretKey;
        this.timeoutMs = timeoutMs;
        this.enabled = enabled;
    }

    public ProviderConfig copy() {
        return new ProviderConfig(this.name, this.baseUrl, this.model, this.secretKey, this.timeoutMs, this.enabled);
    }

    public String getName() {
        return name == null || name.isBlank() ? "unnamed-provider" : name.trim();
    }

    public String getBaseUrl() {
        return baseUrl == null ? "" : baseUrl.trim();
    }

    public String getModel() {
        return model == null ? "" : model.trim();
    }

    public String getSecretKey() {
        return secretKey == null ? "" : secretKey.trim();
    }

    public int getTimeoutMs() {
        return timeoutMs > 0 ? timeoutMs : 15000;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    /**
     * Returns {@code true} when {@code rawUrl} is a valid {@code http} or {@code https} URI with a host.
     */
    public static boolean isValidHttpUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null
                    && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && host != null
                    && !host.isBlank();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Resolves the full OpenAI-compatible {@code chat/completions} endpoint URL.
     */
    public String resolveChatCompletionsUrl() {
        String base = getBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.isEmpty()) {
            return "";
        }
        if (base.endsWith("/chat/completions")) {
            return base;
        }
        try {
            String path = URI.create(base).getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                return base + "/v1/chat/completions";
            }
        } catch (IllegalArgumentException ignored) {
            return base + "/chat/completions";
        }
        return base + "/chat/completions";
    }
}
