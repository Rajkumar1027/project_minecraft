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
import org.junit.Test;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class LlmRouterTest {

    private static String wrapChatCompletion(String content) {
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"choices\":[{\"message\":{\"content\":\"" + escaped + "\"}}]}";
    }

    @Test
    public void failsOverAcross429And402And5xxAndTimeout() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-router-failover");
        try {
            Map<String, String> env = Map.of(
                    "K1", "secret1",
                    "K2", "secret2",
                    "K3", "secret3",
                    "K4", "secret4",
                    "K5", "secret5"
            );
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, env::get);
            MacalotonConfig cfg = new MacalotonConfig();
            cfg.setProviders(Arrays.asList(
                    new ProviderConfig("p-429", "https://p1.test/v1", "m1", "K1", 1000),
                    new ProviderConfig("p-402", "https://p2.test/v1", "m2", "K2", 1000),
                    new ProviderConfig("p-503", "https://p3.test/v1", "m3", "K3", 1000),
                    new ProviderConfig("p-timeout", "https://p4.test/v1", "m4", "K4", 1000),
                    new ProviderConfig("p-ok", "https://p5.test/v1", "m5", "K5", 1000)
            ));
            mgr.saveConfig(cfg);
            mgr.loadOrCreate();

            LlmRouter router = new LlmRouter(mgr, (url, key, body, timeout) -> {
                if (url.contains("p1.test")) {
                    return CompletableFuture.completedFuture(new LlmRouter.HttpResult(429, "rate limited"));
                }
                if (url.contains("p2.test")) {
                    return CompletableFuture.completedFuture(new LlmRouter.HttpResult(402, "quota"));
                }
                if (url.contains("p3.test")) {
                    return CompletableFuture.completedFuture(new LlmRouter.HttpResult(503, "unavailable"));
                }
                if (url.contains("p4.test")) {
                    return CompletableFuture.failedFuture(new HttpTimeoutException("timed out"));
                }
                return CompletableFuture.completedFuture(new LlmRouter.HttpResult(
                        200,
                        wrapChatCompletion("{\"commands\":[\"#goto 10 64 20\",\"/stop\"],\"reply\":\"Moving to target.\"}")
                ));
            });

            LlmRouter.RouteOutcome outcome = router.routeAsync("go to 10 64 20").get(5, TimeUnit.SECONDS);
            assertEquals(LlmRouter.OutcomeStatus.SUCCESS, outcome.status());
            assertEquals("p-ok", outcome.providerName());
            assertEquals("p-ok", router.getActiveProviderName());
            assertEquals(4, router.getTotalFailovers());
            assertEquals(List.of("goto 10 64 20", "stop"), outcome.plan().getCommands());
            assertEquals("Moving to target.", outcome.plan().getReply());
        } finally {
            Files.deleteIfExists(tempDir.resolve("config.json"));
            Files.deleteIfExists(tempDir.resolve("secrets.json"));
            Files.deleteIfExists(tempDir);
        }
    }

    @Test
    public void discardsSupersededAsyncResponseUsingGenerationId() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-router-gen");
        try {
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, Map.of("K1", "secret1")::get);
            MacalotonConfig cfg = new MacalotonConfig();
            cfg.setProviders(List.of(new ProviderConfig("p1", "https://p1.test/v1", "m1", "K1", 1000)));
            mgr.saveConfig(cfg);
            mgr.loadOrCreate();

            CompletableFuture<LlmRouter.HttpResult> firstInFlight = new CompletableFuture<>();
            CompletableFuture<LlmRouter.HttpResult> secondInFlight = new CompletableFuture<>();
            CountDownLatch firstDispatched = new CountDownLatch(1);
            int[] callCount = {0};

            LlmRouter router = new LlmRouter(mgr, (url, key, body, timeout) -> {
                callCount[0]++;
                if (callCount[0] == 1) {
                    firstDispatched.countDown();
                    return firstInFlight;
                }
                return secondInFlight;
            });

            CompletableFuture<LlmRouter.RouteOutcome> firstFuture = router.routeAsync("first command");
            assertTrue(firstDispatched.await(5, TimeUnit.SECONDS));
            CompletableFuture<LlmRouter.RouteOutcome> secondFuture = router.routeAsync("second command");

            // Complete the first request AFTER the second request already bumped generationId
            firstInFlight.complete(new LlmRouter.HttpResult(
                    200,
                    wrapChatCompletion("{\"commands\":[\"mine iron_ore\"],\"reply\":\"old\"}")
            ));
            secondInFlight.complete(new LlmRouter.HttpResult(
                    200,
                    wrapChatCompletion("{\"commands\":[\"stop\"],\"reply\":\"new\"}")
            ));

            LlmRouter.RouteOutcome firstOutcome = firstFuture.get(5, TimeUnit.SECONDS);
            LlmRouter.RouteOutcome secondOutcome = secondFuture.get(5, TimeUnit.SECONDS);

            assertEquals(LlmRouter.OutcomeStatus.SUPERSEDED, firstOutcome.status());
            assertEquals(LlmRouter.OutcomeStatus.SUCCESS, secondOutcome.status());
            assertEquals(List.of("stop"), secondOutcome.plan().getCommands());
            assertEquals(1, router.getSupersededCount());
        } finally {
            Files.deleteIfExists(tempDir.resolve("config.json"));
            Files.deleteIfExists(tempDir.resolve("secrets.json"));
            Files.deleteIfExists(tempDir);
        }
    }

    @Test
    public void failsOverOnNetworkErrorAndValidatesStrictJson() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> LlmCommandPlan.parseStrict("Sure! Here is JSON: {\"commands\":[],\"reply\":\"hi\"}"));
        assertThrows(IllegalArgumentException.class, () -> LlmCommandPlan.parseStrict("{\"commands\":[123],\"reply\":\"hi\"}"));
        assertThrows(IllegalArgumentException.class, () -> LlmCommandPlan.parseStrict("{\"commands\":[\"stop\"]}"));

        LlmCommandPlan fenced = LlmCommandPlan.parseStrict("```json\n{\"commands\":[\"#status\"],\"reply\":\"ok\"}\n```");
        assertEquals(List.of("status"), fenced.getCommands());
        assertEquals("ok", fenced.getReply());

        Path tempDir = Files.createTempDirectory("macaloton-router-net");
        try {
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, Map.of("K1", "s1", "K2", "s2", "K3", "s3")::get);
            MacalotonConfig cfg = new MacalotonConfig();
            cfg.setProviders(Arrays.asList(
                    new ProviderConfig("p-net", "https://net.test/v1", "m1", "K1", 1000),
                    new ProviderConfig("p-401", "https://auth.test/v1", "m2", "K2", 1000),
                    new ProviderConfig("p-bad", "https://bad.test/v1", "m3", "K3", 1000)
            ));
            mgr.saveConfig(cfg);
            mgr.loadOrCreate();

            LlmRouter router = new LlmRouter(mgr, (url, key, body, timeout) -> {
                if (url.contains("net.test")) {
                    return CompletableFuture.failedFuture(new IOException("connection reset"));
                }
                if (url.contains("auth.test")) {
                    return CompletableFuture.completedFuture(new LlmRouter.HttpResult(401, "invalid key"));
                }
                return CompletableFuture.completedFuture(new LlmRouter.HttpResult(400, "bad request"));
            });

            LlmRouter.RouteOutcome outcome = router.routeAsync("status").get(5, TimeUnit.SECONDS);
            assertEquals(LlmRouter.OutcomeStatus.FAILED, outcome.status());
            assertTrue(outcome.error().contains("HTTP 400"));
            assertEquals(2, router.getTotalFailovers());

            // Non-object choices / null content fail gracefully without throwing
            assertThrows(IllegalArgumentException.class, () -> LlmCommandPlan.extractAssistantContent("{\"choices\":[123]}"));
            assertThrows(IllegalArgumentException.class, () -> LlmCommandPlan.extractAssistantContent("{\"choices\":[{\"message\":{\"content\":{}}}]}"));
        } finally {
            Files.deleteIfExists(tempDir.resolve("config.json"));
            Files.deleteIfExists(tempDir.resolve("secrets.json"));
            Files.deleteIfExists(tempDir);
        }
    }

    @Test
    public void executesRouterOffCallerThreadAndHandlesMalformedUrlCleanly() throws Exception {
        Path tempDir = Files.createTempDirectory("macaloton-router-thread");
        try {
            MacalotonConfigManager mgr = new MacalotonConfigManager(tempDir, Map.of("K1", "secret1")::get);
            MacalotonConfig cfg = new MacalotonConfig();
            cfg.setProviders(List.of(new ProviderConfig("p1", "https://p1.test/v1", "m1", "K1", 1000)));
            mgr.saveConfig(cfg);
            mgr.loadOrCreate();

            Thread callerThread = Thread.currentThread();
            AtomicReference<Thread> transportThread = new AtomicReference<>();

            LlmRouter router = new LlmRouter(mgr, (url, key, body, timeout) -> {
                transportThread.set(Thread.currentThread());
                return CompletableFuture.completedFuture(new LlmRouter.HttpResult(
                        200,
                        wrapChatCompletion("{\"commands\":[\"status\"],\"reply\":\"ok\"}")
                ));
            });

            LlmRouter.RouteOutcome outcome = router.routeAsync("status").get(5, TimeUnit.SECONDS);
            assertEquals(LlmRouter.OutcomeStatus.SUCCESS, outcome.status());
            assertTrue("Transport/router must execute off caller thread", transportThread.get() != callerThread);

            // HttpClientTransport rejects invalid URI cleanly via failed CompletableFuture rather than sync throw
            LlmRouter.HttpClientTransport realTransport = new LlmRouter.HttpClientTransport();
            CompletableFuture<LlmRouter.HttpResult> badUriFuture = realTransport.send("ht tp://invalid url", "k", "{}", 1000);
            assertTrue(badUriFuture.isCompletedExceptionally());
        } finally {
            Files.deleteIfExists(tempDir.resolve("config.json"));
            Files.deleteIfExists(tempDir.resolve("secrets.json"));
            Files.deleteIfExists(tempDir);
        }
    }
}
