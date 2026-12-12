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

package baritone.macaloton.safety;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe telemetry holder for safety guardrail blocks and survival failsafe triggers.
 */
public class SafetyMonitor {

    public static final int MAX_RECENT_TRIGGERS = 10;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    public record TriggerRecord(String timestamp, String category, String reason) {
    }

    private final AtomicLong blockedCommandsCount = new AtomicLong(0);
    private final AtomicLong failsafeTriggersCount = new AtomicLong(0);
    private final Deque<TriggerRecord> recentTriggers = new ArrayDeque<>(MAX_RECENT_TRIGGERS);

    public void recordBlockedCommand(String command, String reason) {
        this.blockedCommandsCount.incrementAndGet();
        append("COMMAND_BLOCKED", command + " (" + reason + ")");
    }

    public void recordFailsafeTrigger(String reason) {
        this.failsafeTriggersCount.incrementAndGet();
        append("SURVIVAL_FAILSAFE", reason);
    }

    private synchronized void append(String category, String reason) {
        if (this.recentTriggers.size() >= MAX_RECENT_TRIGGERS) {
            this.recentTriggers.removeFirst();
        }
        this.recentTriggers.addLast(new TriggerRecord(TIME_FMT.format(Instant.now()), category, reason));
    }

    public long getBlockedCommandsCount() {
        return blockedCommandsCount.get();
    }

    public long getFailsafeTriggersCount() {
        return failsafeTriggersCount.get();
    }

    public synchronized List<TriggerRecord> getRecentTriggers() {
        return new ArrayList<>(this.recentTriggers);
    }
}
