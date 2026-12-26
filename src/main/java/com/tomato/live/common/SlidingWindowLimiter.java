package com.tomato.live.common;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** "At most N events per key in the last T milliseconds" (sliding window), in memory. */
public final class SlidingWindowLimiter {

    private final int max;
    private final long windowMillis;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, ArrayDeque<Long>> events = new ConcurrentHashMap<>();

    public SlidingWindowLimiter(int max, long windowMillis) {
        this(max, windowMillis, System::currentTimeMillis);
    }

    SlidingWindowLimiter(int max, long windowMillis, LongSupplier clock) {
        this.max = max;
        this.windowMillis = windowMillis;
        this.clock = clock;
    }

    /** Counts one event unless the limit is already reached. @return false when the caller must be refused. */
    public boolean tryAcquire(String key) {
        ArrayDeque<Long> window = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            prune(window);
            if (window.size() >= max) {
                return false;
            }
            window.addLast(clock.getAsLong());
            return true;
        }
    }

    /** True if the key has already used up its allowance (does not count an event). */
    public boolean isBlocked(String key) {
        ArrayDeque<Long> window = events.get(key);
        if (window == null) {
            return false;
        }
        synchronized (window) {
            prune(window);
            return window.size() >= max;
        }
    }

    /** Counts an event unconditionally (used for failed logins). */
    public void record(String key) {
        ArrayDeque<Long> window = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            prune(window);
            window.addLast(clock.getAsLong());
        }
    }

    public void reset(String key) {
        events.remove(key);
    }

    /** Drops keys that have no recent events so the map cannot grow forever. */
    public void evictIdle() {
        events.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                prune(e.getValue());
                return e.getValue().isEmpty();
            }
        });
    }

    private void prune(ArrayDeque<Long> window) {
        long cutoff = clock.getAsLong() - windowMillis;
        while (!window.isEmpty() && window.peekFirst() <= cutoff) {
            window.pollFirst();
        }
    }
}
