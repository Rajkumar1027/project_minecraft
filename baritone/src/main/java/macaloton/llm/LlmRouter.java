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

package macaloton.llm;

import macaloton.config.MacalotonConfig;
import macaloton.config.MacalotonConfigManager;
import macaloton.config.ProviderConfig;
import macaloton.llm.dto.ChatCompletionRequest;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous OpenAI-compatible {@code /v1/chat/completions} router with priority failover
 * and monotonic {@code generationId} supersession guarding.
 */
public class LlmRouter {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    @FunctionalInterface
    public interface Transport {
        CompletableFuture<HttpResult> send(String url, String apiKey, String bodyJson, int timeoutMs);
    }

    public record HttpResult(int statusCode, String body) {
    }

    public enum OutcomeStatus {
        SUCCESS,
        SUPERSEDED,
        FAILED
    }

    public record RouteOutcome(
            OutcomeStatus status,
            long generationId,
            String providerName,
            LlmCommandPlan plan,
            String error
    ) {
        public static RouteOutcome success(long generationId, String providerName, LlmCommandPlan plan) {
            return new RouteOutcome(OutcomeStatus.SUCCESS, generationId, providerName, plan, null);
        }

        public static RouteOutcome superseded(long generationId) {
            return new RouteOutcome(OutcomeStatus.SUPERSEDED, generationId, null, null, "Superseded by newer request");
        }

        public static RouteOutcome failed(long generationId, String error) {
            return new RouteOutcome(OutcomeStatus.FAILED, generationId, null, null, error);
        }
    }

    private static final Executor DEFAULT_ASYNC_EXECUTOR = createDefaultExecutor();

    private final MacalotonConfigManager configManager;
    private final Transport transport;
    private final Executor asyncExecutor;
    private final AtomicLong generationCounter = new AtomicLong(0);
    private final AtomicLong totalFailovers = new AtomicLong(0);
    private final AtomicLong supersededCount = new AtomicLong(0);
    private final AtomicLong totalTokensUsed = new AtomicLong(0);
    private final Map<String, ProviderHealth> healthMap = Collections.synchronizedMap(new LinkedHashMap<>());
    private volatile String activeProviderName;

    public LlmRouter(MacalotonConfigManager configManager) {
        this(configManager, new HttpClientTransport(), DEFAULT_ASYNC_EXECUTOR);
    }

    public LlmRouter(MacalotonConfigManager configManager, Transport transport) {
        this(configManager, transport, DEFAULT_ASYNC_EXECUTOR);
    }

    public LlmRouter(MacalotonConfigManager configManager, Transport transport, Executor asyncExecutor) {
        this.configManager = Objects.requireNonNull(configManager, "configManager");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.asyncExecutor = Objects.requireNonNull(asyncExecutor, "asyncExecutor");
    }

    private static Executor createDefaultExecutor() {
        AtomicInteger ids = new AtomicInteger(1);
        return Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "macaloton-llm-" + ids.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Bumps the monotonic generation ID to invalidate any in-flight LLM responses.
     */
    public long bumpGeneration() {
        return this.generationCounter.incrementAndGet();
    }

    public long getCurrentGenerationId() {
        return this.generationCounter.get();
    }

    public long getTotalFailovers() {
        return this.totalFailovers.get();
    }

    public long getSupersededCount() {
        return this.supersededCount.get();
    }

    public long getTotalTokensUsed() {
        return this.totalTokensUsed.get();
    }

    public String getActiveProviderName() {
        return this.activeProviderName;
    }

    public List<ProviderHealth.Snapshot> getHealthSnapshots() {
        MacalotonConfig cfg = this.configManager.getConfig();
        List<ProviderConfig> configured = cfg.getProviders();
        List<ProviderHealth.Snapshot> snapshots = new ArrayList<>();
        String active = this.activeProviderName;
        synchronized (this.healthMap) {
            for (ProviderConfig p : configured) {
                if (!p.isEnabled()) {
                    continue;
                }
                ProviderHealth health = getOrCreateHealth(p);
                snapshots.add(health.snapshot(p.getName().equals(active)));
            }
        }
        return snapshots;
    }

    public void resetHealthForReload() {
        synchronized (this.healthMap) {
            this.healthMap.clear();
            this.activeProviderName = null;
        }
    }

    /**
     * Routes a prompt asynchronously across enabled providers in priority order.
     */
    public CompletableFuture<RouteOutcome> routeAsync(String userMessage) {
        long gen = this.generationCounter.incrementAndGet();
        return CompletableFuture.supplyAsync(() -> {
            MacalotonConfig cfg = this.configManager.getConfig();
            if (cfg == null) {
                return CompletableFuture.completedFuture(RouteOutcome.failed(gen, "Config unavailable"));
            }
            List<ProviderConfig> enabledProviders = new ArrayList<>();
            for (ProviderConfig p : cfg.getProviders()) {
                if (p != null && p.isEnabled()) {
                    enabledProviders.add(p);
                }
            }
            if (enabledProviders.isEmpty()) {
                return CompletableFuture.completedFuture(RouteOutcome.failed(gen, "No enabled LLM providers configured"));
            }
            return tryProviderAt(gen, cfg, userMessage, enabledProviders, 0, "No provider attempted");
        }, this.asyncExecutor).thenCompose(future -> future);
    }

    private CompletableFuture<RouteOutcome> tryProviderAt(
            long gen,
            MacalotonConfig cfg,
            String userMessage,
            List<ProviderConfig> providers,
            int index,
            String lastFailure
    ) {
        if (this.generationCounter.get() != gen) {
            this.supersededCount.incrementAndGet();
            return CompletableFuture.completedFuture(RouteOutcome.superseded(gen));
        }
        if (index >= providers.size()) {
            return CompletableFuture.completedFuture(RouteOutcome.failed(gen, lastFailure));
        }

        ProviderConfig provider = providers.get(index);
        ProviderHealth health = getOrCreateHealth(provider);
        boolean hasNext = index + 1 < providers.size();

        String url = provider.resolveChatCompletionsUrl();
        if (url.isEmpty() || provider.getModel().isEmpty()) {
            String reason = "Invalid provider baseUrl or model for " + provider.getName();
            health.recordSkipped(reason, hasNext);
            if (hasNext) {
                this.totalFailovers.incrementAndGet();
            }
            return tryProviderAt(gen, cfg, userMessage, providers, index + 1, reason);
        }

        String apiKey = this.configManager.resolveSecret(provider.getSecretKey());
        if (apiKey == null || apiKey.isBlank()) {
            String reason = "Missing secret '" + provider.getSecretKey() + "' for " + provider.getName();
            health.recordSkipped(reason, hasNext);
            if (hasNext) {
                this.totalFailovers.incrementAndGet();
            }
            return tryProviderAt(gen, cfg, userMessage, providers, index + 1, reason);
        }

        ChatCompletionRequest payload = new ChatCompletionRequest(
                provider.getModel(),
                Arrays.asList(
                        new ChatCompletionRequest.Message("system", cfg.getSystemPrompt()),
                        new ChatCompletionRequest.Message("user", userMessage)
                ),
                cfg.getTemperature(),
                cfg.getMaxTokens()
        );
        String bodyJson = GSON.toJson(payload);
        long startNanos = System.nanoTime();

        return this.transport.send(url, apiKey, bodyJson, provider.getTimeoutMs())
                .handle((result, throwable) -> {
                    long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
                    if (this.generationCounter.get() != gen) {
                        this.supersededCount.incrementAndGet();
                        return CompletableFuture.completedFuture(RouteOutcome.superseded(gen));
                    }

                    if (throwable != null) {
                        Throwable cause = unwrap(throwable);
                        return failOrFailover(gen, cfg, userMessage, providers, index, health, 0, latencyMs, classifyThrowable(cause), true);
                    }
                    if (result == null) {
                        return failOrFailover(gen, cfg, userMessage, providers, index, health, 0, latencyMs, "Null HTTP response", true);
                    }

                    int status = result.statusCode();
                    if (status >= 200 && status < 300) {
                        try {
                            String assistantContent = LlmCommandPlan.extractAssistantContent(result.body());
                            LlmCommandPlan plan = LlmCommandPlan.parseStrict(assistantContent);
                            long tokens = extractTotalTokens(result.body());
                            if (tokens > 0) {
                                this.totalTokensUsed.addAndGet(tokens);
                            }
                            health.recordSuccess(status, latencyMs);
                            this.activeProviderName = provider.getName();
                            return CompletableFuture.completedFuture(RouteOutcome.success(gen, provider.getName(), plan));
                        } catch (Throwable parseErr) {
                            String err = "Invalid JSON plan (" + parseErr.getClass().getSimpleName() + ")";
                            return failOrFailover(gen, cfg, userMessage, providers, index, health, status, latencyMs, err, true);
                        }
                    }

                    String httpErr = "HTTP " + status;
                    return failOrFailover(gen, cfg, userMessage, providers, index, health, status, latencyMs, httpErr, isFailoverStatus(status));
                })
                .thenCompose(f -> f);
    }

    private CompletableFuture<RouteOutcome> failOrFailover(
            long gen,
            MacalotonConfig cfg,
            String userMessage,
            List<ProviderConfig> providers,
            int index,
            ProviderHealth health,
            int httpStatus,
            long latencyMs,
            String err,
            boolean shouldFailover
    ) {
        ProviderConfig provider = providers.get(index);
        boolean hasNext = index + 1 < providers.size();
        boolean willFailover = shouldFailover && hasNext;
        health.recordFailure(httpStatus, latencyMs, err, willFailover);
        String summary = provider.getName() + ": " + err;
        if (willFailover) {
            this.totalFailovers.incrementAndGet();
            return tryProviderAt(gen, cfg, userMessage, providers, index + 1, summary);
        }
        return CompletableFuture.completedFuture(RouteOutcome.failed(gen, summary));
    }

    public static boolean isFailoverStatus(int statusCode) {
        return statusCode >= 400 && statusCode < 600;
    }

    private ProviderHealth getOrCreateHealth(ProviderConfig provider) {
        String key = provider.getName() + "|" + provider.getModel();
        synchronized (this.healthMap) {
            return this.healthMap.computeIfAbsent(key, k -> new ProviderHealth(provider.getName(), provider.getModel()));
        }
    }

    private static long extractTotalTokens(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return 0L;
        }
        try {
            JsonElement root = JsonParser.parseString(responseBody);
            if (!root.isJsonObject()) {
                return 0L;
            }
            JsonObject obj = root.getAsJsonObject();
            if (!obj.has("usage") || !obj.get("usage").isJsonObject()) {
                return 0L;
            }
            JsonObject usage = obj.getAsJsonObject("usage");
            if (usage.has("total_tokens") && usage.get("total_tokens").isJsonPrimitive() && usage.get("total_tokens").getAsJsonPrimitive().isNumber()) {
                return Math.max(0L, usage.get("total_tokens").getAsLong());
            }
            long prompt = usage.has("prompt_tokens") && usage.get("prompt_tokens").isJsonPrimitive() && usage.get("prompt_tokens").getAsJsonPrimitive().isNumber()
                    ? Math.max(0L, usage.get("prompt_tokens").getAsLong())
                    : 0L;
            long completion = usage.has("completion_tokens") && usage.get("completion_tokens").isJsonPrimitive() && usage.get("completion_tokens").getAsJsonPrimitive().isNumber()
                    ? Math.max(0L, usage.get("completion_tokens").getAsLong())
                    : 0L;
            return prompt + completion;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while (cur instanceof CompletionException && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String classifyThrowable(Throwable cause) {
        if (cause instanceof HttpTimeoutException || cause instanceof TimeoutException) {
            return "Timeout";
        }
        String msg = cause.getMessage();
        return msg == null || msg.isBlank() ? cause.getClass().getSimpleName() : cause.getClass().getSimpleName() + ": " + msg;
    }

    /**
     * Default {@link Transport} backed by {@link java.net.http.HttpClient}.
     */
    public static final class HttpClientTransport implements Transport {

        private volatile HttpClient client;

        public HttpClientTransport() {
        }

        private HttpClient getOrCreateClient() {
            HttpClient existing = this.client;
            if (existing != null) {
                return existing;
            }
            synchronized (this) {
                if (this.client == null) {
                    this.client = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(10))
                            .build();
                }
                return this.client;
            }
        }

        @Override
        public CompletableFuture<HttpResult> send(String url, String apiKey, String bodyJson, int timeoutMs) {
            try {
                URI uri = URI.create(url);
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + apiKey)
                        .POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8))
                        .build();

                return getOrCreateClient()
                        .sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                        .thenApply(resp -> new HttpResult(resp.statusCode(), resp.body()));
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            }
        }
    }
}
