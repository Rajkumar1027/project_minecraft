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

package macaloton.safety;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HookCircuitBreakerTest {

    @Test
    public void logsMessageFreeWarningsAndTripsAfterWindowFailures() {
        AtomicLong clock = new AtomicLong(1_000L);
        List<String> warnings = new ArrayList<>();
        HookCircuitBreaker breaker = new HookCircuitBreaker(3, 5_000L, clock::get, warnings::add);

        AtomicInteger calls = new AtomicInteger(0);
        for (int i = 0; i < 3; i++) {
            clock.addAndGet(100L);
            boolean ok = breaker.runGuarded("MixinChatListener", () -> {
                calls.incrementAndGet();
                throw new IllegalStateException("SENSITIVE_CHAT_TEXT_OR_SECRET_DO_NOT_LOG");
            });
            assertFalse(ok);
        }

        assertEquals(3, calls.get());
        assertEquals(3L, breaker.getFailureCount("MixinChatListener"));
        assertTrue(breaker.isDisabled("MixinChatListener"));
        assertEquals(List.of("MixinChatListener"), breaker.getDisabledComponents());

        // Subsequent calls skip action entirely and emit no additional warnings
        boolean skipped = breaker.runGuarded("MixinChatListener", calls::incrementAndGet);
        assertFalse(skipped);
        assertEquals(3, calls.get());
        assertEquals(4, warnings.size()); // 3 failure lines + 1 circuit-breaker trip line

        for (String w : warnings) {
            assertFalse("Warning must remain strictly message-free", w.contains("SENSITIVE_CHAT_TEXT"));
        }
        assertTrue(warnings.get(0).contains("MixinChatListener"));
        assertTrue(warnings.get(0).contains("IllegalStateException"));
        assertTrue(warnings.get(3).contains("circuit breaker tripped"));
    }

    @Test
    public void slidingWindowDoesNotTripWhenFailuresAreSpreadOut() {
        AtomicLong clock = new AtomicLong(0L);
        List<String> warnings = new ArrayList<>();
        HookCircuitBreaker breaker = new HookCircuitBreaker(3, 1_000L, clock::get, warnings::add);

        breaker.runGuarded("GameEventHandler", () -> { throw new RuntimeException("a"); });
        clock.addAndGet(2_000L);
        breaker.runGuarded("GameEventHandler", () -> { throw new RuntimeException("b"); });
        clock.addAndGet(2_000L);
        breaker.runGuarded("GameEventHandler", () -> { throw new Error("c"); });

        assertEquals(3L, breaker.getFailureCount("GameEventHandler"));
        assertFalse(breaker.isDisabled("GameEventHandler"));
    }
}
