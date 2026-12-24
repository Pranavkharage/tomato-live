package com.tomato.live.support;

import com.tomato.live.common.ApiException;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** At most N questions per user per minute (sliding window). Protects the free AI quota from loops and abuse. */
@Component
public class AskRateLimiter {

    private final int maxPerMinute;
    private final LongSupplier clock;
    private final ConcurrentHashMap<UUID, ArrayDeque<Long>> hits = new ConcurrentHashMap<>();

    @Autowired
    public AskRateLimiter(@Value("${app.support.rate-limit-per-minute:10}") int maxPerMinute) {
        this(maxPerMinute, System::currentTimeMillis);
    }

    AskRateLimiter(int maxPerMinute, LongSupplier clock) {
        this.maxPerMinute = maxPerMinute;
        this.clock = clock;
    }

    public void check(UUID user) {
        long now = clock.getAsLong();
        ArrayDeque<Long> window = hits.computeIfAbsent(user, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() > 60_000) {
                window.pollFirst();
            }
            if (window.size() >= maxPerMinute) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "Too many questions. Please wait a minute and try again.");
            }
            window.addLast(now);
        }
    }
}
