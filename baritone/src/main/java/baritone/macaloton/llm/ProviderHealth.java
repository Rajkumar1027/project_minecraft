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

package baritone.macaloton.llm;

/**
 * Thread-safe health counters and status snapshot for a single LLM provider.
 */
public class ProviderHealth {

    private final String name;
    private final String model;
    private long requests;
    private long successes;
    private long failures;
    private long failovers;
    private int lastHttpStatus;
    private long lastLatencyMs;
    private String lastError;

    public ProviderHealth(String name, String model) {
        this.name = name;
        this.model = model;
    }

    public synchronized void recordSuccess(int httpStatus, long latencyMs) {
        this.requests++;
        this.successes++;
        this.lastHttpStatus = httpStatus;
        this.lastLatencyMs = latencyMs;
        this.lastError = null;
    }

    public synchronized void recordFailure(int httpStatus, long latencyMs, String error, boolean triggeredFailover) {
        this.requests++;
        this.failures++;
        if (triggeredFailover) {
            this.failovers++;
        }
        this.lastHttpStatus = httpStatus;
        this.lastLatencyMs = latencyMs;
        this.lastError = error;
    }

    public synchronized void recordSkipped(String reason, boolean triggeredFailover) {
        this.failures++;
        if (triggeredFailover) {
            this.failovers++;
        }
        this.lastHttpStatus = 0;
        this.lastError = reason;
    }

    public synchronized Snapshot snapshot(boolean active) {
        return new Snapshot(
                name,
                model,
                requests,
                successes,
                failures,
                failovers,
                lastHttpStatus,
                lastLatencyMs,
                lastError,
                active
        );
    }

    public record Snapshot(
            String name,
            String model,
            long requests,
            long successes,
            long failures,
            long failovers,
            int lastHttpStatus,
            long lastLatencyMs,
            String lastError,
            boolean active
    ) {
    }
}
