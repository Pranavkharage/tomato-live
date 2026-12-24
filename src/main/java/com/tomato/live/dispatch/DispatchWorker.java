package com.tomato.live.dispatch;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.tomato.live.order.OrderReadyEvent;

/**
 * Background dispatcher. It never runs inside an HTTP request.
 *
 * - A single worker thread runs dispatch passes one after another.
 * - It is woken immediately when an order becomes READY (event, after the transaction commits).
 * - While there is work (live offers to expire, or READY orders waiting for a rider) it re-checks every
 *   second (or every few seconds if only unservable orders remain). When there is nothing to do it goes
 *   idle and touches the database no more, which also lets the free Neon database go to sleep.
 */
@Component
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchService service;
    private final OfferPollCache pollCache;
    private final long stuckRetryMs;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dispatch-worker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean queued = new AtomicBoolean(false);
    private final AtomicBoolean wakeRequested = new AtomicBoolean(false);
    private final AtomicBoolean active = new AtomicBoolean(true); // true at boot: handle anything left over
    private final AtomicLong nextRunAt = new AtomicLong(0);

    public DispatchWorker(DispatchService service, OfferPollCache pollCache,
                          @Value("${app.dispatch.stuck-retry-ms:5000}") long stuckRetryMs) {
        this.service = service;
        this.pollCache = pollCache;
        this.stuckRetryMs = stuckRetryMs;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.tick-ms:1000}")
    public void tick() {
        if (active.get() && System.currentTimeMillis() >= nextRunAt.get()) {
            submit();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDispatchNeeded(OrderReadyEvent event) {
        wakeRequested.set(true);
        active.set(true);
        nextRunAt.set(0);
        submit();
    }

    private void submit() {
        if (queued.compareAndSet(false, true)) {
            executor.execute(this::runPasses);
        }
    }

    private void runPasses() {
        queued.set(false);
        wakeRequested.set(false);
        DispatchService.DispatchResult result;
        try {
            int guard = 0;
            do {
                result = service.dispatchOnce();
                // the offers are committed now: riders must be allowed to see them on their next poll
                result.offeredRiders().forEach(pollCache::invalidate);
            } while (result.offersCreated() > 0 && ++guard < 20);
        } catch (Exception e) {
            log.error("Dispatch pass failed, will retry", e);
            active.set(true);
            nextRunAt.set(System.currentTimeMillis() + 2000);
            return;
        }

        if (wakeRequested.get()) { // something new arrived while we were busy
            active.set(true);
            nextRunAt.set(0);
            submit();
        } else if (result.pendingOffers()) {
            active.set(true);
            nextRunAt.set(System.currentTimeMillis() + 1000);
        } else if (result.stuckOrders()) {
            active.set(true);
            nextRunAt.set(System.currentTimeMillis() + stuckRetryMs);
        } else {
            active.set(false); // nothing to do: stay idle until an event wakes us
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
