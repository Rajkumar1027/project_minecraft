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

import macaloton.diagnostics.MacalotonDiagnosticLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Isolates hook and runtime entry points against uncaught {@link Throwable}s and
 * disables repeatedly failing components for the remainder of the session.
 */
public final class HookCircuitBreaker {

    public static final int DEFAULT_MAX_FAILURES_IN_WINDOW = 5;
    public static final long DEFAULT_WINDOW_MS = 10_000L;

    public interface DiagnosticSink {
        void onHookFailure(String component, String exceptionType, long totalCount);

        void onCircuitBreakerTripped(String component, int failuresInWindow, long windowMs);
    }

    private static final DiagnosticSink GLOBAL_DIAGNOSTIC_SINK = new DiagnosticSink() {
        @Override
        public void onHookFailure(String component, String exceptionType, long totalCount) {
            MacalotonDiagnosticLog log = MacalotonDiagnosticLog.global();
            if (log != null) {
                log.logHookFailure(component, exceptionType, totalCount);
            }
        }

        @Override
        public void onCircuitBreakerTripped(String component, int failuresInWindow, long windowMs) {
            MacalotonDiagnosticLog log = MacalotonDiagnosticLog.global();
            if (log != null) {
                log.logCircuitBreakerTripped(component, failuresInWindow, windowMs);
            }
        }
    };

    private static final Logger LOGGER = LoggerFactory.getLogger("Macaloton");
    private static final HookCircuitBreaker GLOBAL = new HookCircuitBreaker(
            DEFAULT_MAX_FAILURES_IN_WINDOW,
            DEFAULT_WINDOW_MS,
            System::currentTimeMillis,
            LOGGER::warn,
            GLOBAL_DIAGNOSTIC_SINK
    );

    private static final class ComponentState {
        private final AtomicLong totalFailures = new AtomicLong(0);
        private final AtomicBoolean disabled = new AtomicBoolean(false);
        private final Deque<Long> failureTimestamps = new ArrayDeque<>();
    }

    private final int maxFailuresInWindow;
    private final long windowMs;
    private final LongSupplier clockMs;
    private final Consumer<String> warningSink;
    private final DiagnosticSink diagnosticSink;
    private final ConcurrentHashMap<String, ComponentState> states = new ConcurrentHashMap<>();

    public HookCircuitBreaker(
            int maxFailuresInWindow,
            long windowMs,
            LongSupplier clockMs,
            Consumer<String> warningSink
    ) {
        this(maxFailuresInWindow, windowMs, clockMs, warningSink, null);
    }

    public HookCircuitBreaker(
            int maxFailuresInWindow,
            long windowMs,
            LongSupplier clockMs,
            Consumer<String> warningSink,
            DiagnosticSink diagnosticSink
    ) {
        if (maxFailuresInWindow < 1) {
            throw new IllegalArgumentException("maxFailuresInWindow must be >= 1");
        }
        if (windowMs < 1L) {
            throw new IllegalArgumentException("windowMs must be >= 1");
        }
        this.maxFailuresInWindow = maxFailuresInWindow;
        this.windowMs = windowMs;
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.warningSink = Objects.requireNonNull(warningSink, "warningSink");
        this.diagnosticSink = diagnosticSink;
    }

    public static HookCircuitBreaker global() {
        return GLOBAL;
    }

    /**
     * Executes {@code action} unless {@code component} has tripped its circuit breaker.
     * Any {@link Throwable} is caught, counted, logged message-free, and never rethrown.
     */
    public boolean runGuarded(String component, Runnable action) {
        if (component == null || component.isBlank() || action == null) {
            return false;
        }
        ComponentState state = this.states.computeIfAbsent(component, ignored -> new ComponentState());
        if (state.disabled.get()) {
            return false;
        }
        try {
            action.run();
            return true;
        } catch (Throwable t) {
            recordFailure(component, t);
            return false;
        }
    }

    public void recordFailure(String component, Throwable throwable) {
        if (component == null || component.isBlank()) {
            return;
        }
        ComponentState state = this.states.computeIfAbsent(component, ignored -> new ComponentState());
        long total = state.totalFailures.incrementAndGet();
        String exceptionType = throwable == null ? "UnknownThrowable" : throwable.getClass().getSimpleName();
        if (exceptionType.isEmpty()) {
            exceptionType = throwable.getClass().getName();
        }
        // Strictly message-free warning: never emit exception messages, chat text, or secrets.
        this.warningSink.accept(
                "Macaloton hook failure component=" + component + " exception=" + exceptionType + " count=" + total
        );
        if (this.diagnosticSink != null) {
            this.diagnosticSink.onHookFailure(component, exceptionType, total);
        }

        long now = this.clockMs.getAsLong();
        boolean tripNow = false;
        int windowCount;
        synchronized (state) {
            long cutoff = now - this.windowMs;
            while (!state.failureTimestamps.isEmpty() && state.failureTimestamps.peekFirst() < cutoff) {
                state.failureTimestamps.removeFirst();
            }
            state.failureTimestamps.addLast(now);
            windowCount = state.failureTimestamps.size();
            if (windowCount >= this.maxFailuresInWindow && state.disabled.compareAndSet(false, true)) {
                tripNow = true;
            }
        }

        if (tripNow) {
            this.warningSink.accept(
                    "Macaloton circuit breaker tripped component=" + component
                            + " failuresInWindow=" + windowCount
                            + " windowMs=" + this.windowMs
                            + "; disabled for session"
            );
            if (this.diagnosticSink != null) {
                this.diagnosticSink.onCircuitBreakerTripped(component, windowCount, this.windowMs);
            }
        }
    }

    public boolean isDisabled(String component) {
        if (component == null) {
            return false;
        }
        ComponentState state = this.states.get(component);
        return state != null && state.disabled.get();
    }

    public long getFailureCount(String component) {
        if (component == null) {
            return 0L;
        }
        ComponentState state = this.states.get(component);
        return state == null ? 0L : state.totalFailures.get();
    }

    public Map<String, Long> getFailureCountsSnapshot() {
        List<String> keys = new ArrayList<>(this.states.keySet());
        Collections.sort(keys);
        Map<String, Long> snapshot = new LinkedHashMap<>();
        for (String key : keys) {
            ComponentState state = this.states.get(key);
            if (state != null && state.totalFailures.get() > 0) {
                snapshot.put(key, state.totalFailures.get());
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    public List<String> getDisabledComponents() {
        List<String> disabled = new ArrayList<>();
        for (Map.Entry<String, ComponentState> entry : this.states.entrySet()) {
            if (entry.getValue().disabled.get()) {
                disabled.add(entry.getKey());
            }
        }
        Collections.sort(disabled);
        return Collections.unmodifiableList(disabled);
    }

    public void reset() {
        this.states.clear();
    }
}
