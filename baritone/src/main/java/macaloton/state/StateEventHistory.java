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

package macaloton.state;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

/**
 * Thread-safe bounded ring buffer for recent state-action-reward events and observer notifications.
 */
public final class StateEventHistory {

    public interface StateObserver {
        void onStateUpdated(MacalotonStateSnapshot snapshot);
    }

    public interface ActionRewardSink {
        ActionRewardSink NO_OP = event -> {};

        void record(MacalotonStateSnapshot.StateActionEvent event);
    }

    public static final int DEFAULT_CAPACITY = 32;

    private final int maxEntries;
    private final LongSupplier clockMs;
    private final Deque<MacalotonStateSnapshot.StateActionEvent> events = new ArrayDeque<>();
    private final List<StateObserver> observers = new CopyOnWriteArrayList<>();
    private volatile ActionRewardSink rewardSink = ActionRewardSink.NO_OP;

    public StateEventHistory() {
        this(DEFAULT_CAPACITY, System::currentTimeMillis);
    }

    public StateEventHistory(int maxEntries, LongSupplier clockMs) {
        this.maxEntries = Math.max(1, maxEntries);
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
    }

    public void setRewardSink(ActionRewardSink sink) {
        this.rewardSink = sink == null ? ActionRewardSink.NO_OP : sink;
    }

    public void addObserver(StateObserver observer) {
        if (observer != null) {
            this.observers.add(observer);
        }
    }

    public void removeObserver(StateObserver observer) {
        if (observer != null) {
            this.observers.remove(observer);
        }
    }

    public void notifyObservers(MacalotonStateSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        for (StateObserver observer : this.observers) {
            try {
                observer.onStateUpdated(snapshot);
            } catch (Throwable ignored) {
                // Keep observers isolated from runtime tick
            }
        }
    }

    public MacalotonStateSnapshot.StateActionEvent record(String category, String action, String detail, double rewardDelta) {
        MacalotonStateSnapshot.StateActionEvent event = new MacalotonStateSnapshot.StateActionEvent(
                this.clockMs.getAsLong(),
                category == null ? "general" : category,
                action == null ? "event" : action,
                detail == null ? "" : detail,
                rewardDelta
        );
        synchronized (this.events) {
            while (this.events.size() >= this.maxEntries) {
                this.events.removeFirst();
            }
            this.events.addLast(event);
        }
        try {
            this.rewardSink.record(event);
        } catch (Throwable ignored) {
            // Keep reward sink failures isolated
        }
        return event;
    }

    public synchronized List<MacalotonStateSnapshot.StateActionEvent> snapshot() {
        synchronized (this.events) {
            return List.copyOf(new ArrayList<>(this.events));
        }
    }

    public void clear() {
        synchronized (this.events) {
            this.events.clear();
        }
    }
}
