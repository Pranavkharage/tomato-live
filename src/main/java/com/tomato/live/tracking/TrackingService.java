package com.tomato.live.tracking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.OrderChangedEvent;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.rider.RiderLocationStore;
import com.tomato.live.tracking.TrackingDtos.RiderPoint;
import com.tomato.live.tracking.TrackingDtos.TrackingEvent;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Live tracking over Server-Sent Events (SSE).
 *
 * A customer opens GET /api/orders/{id}/track and keeps the connection open. They get:
 *   - "snapshot" immediately (current status, rider, location, ETA)
 *   - "status"   whenever the order changes (paid, ready, rider assigned, picked up, delivered...)
 *   - "location" every time the assigned rider pings (about every 5 s), with a fresh ETA
 * A ": ping" comment is sent every 15 s so proxies do not close an idle connection.
 *
 * Only orders somebody is watching are kept in memory, and the rider-ping path returns instantly
 * when nobody is watching, so tracking costs nothing when unused. SSE was chosen over WebSocket because
 * the data only flows server to client, it needs no extra protocol, and browsers reconnect by themselves.
 */
@Service
public class TrackingService {

    private static final long SSE_TIMEOUT_MS = 30L * 60 * 1000;

    private record OrderSnapshot(OrderStatus status, UUID riderId, Double deliveryLat, Double deliveryLng,
                                 double pickupLat, double pickupLng) {
    }

    private static final class OrderTrack {
        final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        volatile OrderSnapshot snap;
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final RiderLocationStore locations;
    private final double speedKmh;

    private final ConcurrentHashMap<UUID, OrderTrack> tracks = new ConcurrentHashMap<>();

    /** Status changes must never be lost, so this queue is unbounded. */
    private final ExecutorService statusExecutor = Executors.newFixedThreadPool(2, daemon("tracking-status"));
    /** A dropped location ping is harmless (another comes in 5 s), so overload just discards them. */
    private final ThreadPoolExecutor locationExecutor = new ThreadPoolExecutor(4, 4, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2000), daemon("tracking-location"), new ThreadPoolExecutor.DiscardPolicy());

    public TrackingService(JdbcTemplate jdbc, ObjectMapper mapper, RiderLocationStore locations,
                           @Value("${app.tracking.speed-kmh:20}") double speedKmh) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.locations = locations;
        this.speedKmh = speedKmh;
    }

    // ------------------------------------------------------------------ subscribe

    public SseEmitter subscribe(UUID orderId) {
        OrderSnapshot snap = loadSnapshot(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "No order with this id"));
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        tracks.compute(orderId, (id, existing) -> {
            OrderTrack track = existing == null ? new OrderTrack() : existing;
            track.snap = snap;
            track.emitters.add(emitter);
            return track;
        });
        emitter.onCompletion(() -> unsubscribe(orderId, emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> unsubscribe(orderId, emitter));

        send(orderId, emitter, "snapshot");
        if (snap.status() == OrderStatus.DELIVERED || snap.status() == OrderStatus.CANCELLED) {
            emitter.complete(); // nothing more will ever happen to this order
        }
        return emitter;
    }

    private void unsubscribe(UUID orderId, SseEmitter emitter) {
        tracks.computeIfPresent(orderId, (id, track) -> {
            track.emitters.remove(emitter);
            return track.emitters.isEmpty() ? null : track;
        });
    }

    // ------------------------------------------------------------------ triggers

    /** After the database commit of any order change: refresh what we know and tell the watchers. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderChanged(OrderChangedEvent event) {
        if (!tracks.containsKey(event.orderId())) {
            return; // nobody is watching this order
        }
        statusExecutor.execute(() -> {
            OrderTrack track = tracks.get(event.orderId());
            if (track == null) {
                return;
            }
            Optional<OrderSnapshot> fresh = loadSnapshot(event.orderId());
            if (fresh.isEmpty()) {
                return;
            }
            track.snap = fresh.get();
            push(event.orderId(), track, "status");
        });
    }

    /** Called on every rider ping. Returns immediately when nobody is watching. */
    public void onRiderLocation(UUID riderId) {
        if (tracks.isEmpty()) {
            return;
        }
        locationExecutor.execute(() -> {
            for (Map.Entry<UUID, OrderTrack> entry : tracks.entrySet()) {
                OrderSnapshot s = entry.getValue().snap;
                if (s != null && riderId.equals(s.riderId())) {
                    push(entry.getKey(), entry.getValue(), "location");
                }
            }
        });
    }

    @Scheduled(fixedDelay = 15_000)
    public void heartbeat() {
        for (Map.Entry<UUID, OrderTrack> entry : tracks.entrySet()) {
            for (SseEmitter emitter : entry.getValue().emitters) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException e) {
                    unsubscribe(entry.getKey(), emitter);
                }
            }
        }
    }

    // ------------------------------------------------------------------ sending

    private void push(UUID orderId, OrderTrack track, String type) {
        for (SseEmitter emitter : track.emitters) {
            send(orderId, emitter, type);
        }
        OrderSnapshot s = track.snap;
        if (!"location".equals(type) && s != null
                && (s.status() == OrderStatus.DELIVERED || s.status() == OrderStatus.CANCELLED)) {
            track.emitters.forEach(SseEmitter::complete); // the story is over: close the stream
        }
    }

    private void send(UUID orderId, SseEmitter emitter, String type) {
        OrderTrack track = tracks.get(orderId);
        if (track == null || track.snap == null) {
            return;
        }
        try {
            String json = mapper.writeValueAsString(build(orderId, track.snap, type));
            emitter.send(SseEmitter.event().name(type).data(json, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            unsubscribe(orderId, emitter); // the client went away
        }
    }

    private TrackingEvent build(UUID orderId, OrderSnapshot s, String type) {
        Optional<RiderLocationStore.Location> loc = s.riderId() == null
                ? Optional.empty() : locations.get(s.riderId());
        Long eta = EtaCalculator.etaSeconds(s.status(),
                loc.map(RiderLocationStore.Location::lat).orElse(null),
                loc.map(RiderLocationStore.Location::lng).orElse(null),
                s.pickupLat(), s.pickupLng(), s.deliveryLat(), s.deliveryLng(), speedKmh);
        RiderPoint point = loc.map(l -> new RiderPoint(l.lat(), l.lng(), Instant.ofEpochMilli(l.updatedAtMillis())))
                .orElse(null);
        return new TrackingEvent(type, orderId.toString(), s.status(),
                s.riderId() == null ? null : s.riderId().toString(),
                point, eta, eta == null ? null : (eta + 59) / 60, Instant.now());
    }

    private Optional<OrderSnapshot> loadSnapshot(UUID orderId) {
        return jdbc.query("SELECT o.status, o.rider_id, o.delivery_lat, o.delivery_lng, r.lat AS plat, r.lng AS plng "
                        + "FROM orders o JOIN restaurant_profiles r ON r.user_id = o.restaurant_id WHERE o.id = ?",
                (rs, i) -> new OrderSnapshot(OrderStatus.valueOf(rs.getString("status")),
                        rs.getObject("rider_id", UUID.class),
                        rs.getObject("delivery_lat", Double.class), rs.getObject("delivery_lng", Double.class),
                        rs.getDouble("plat"), rs.getDouble("plng")),
                orderId).stream().findFirst();
    }

    private static ThreadFactory daemon(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    @PreDestroy
    public void shutdown() {
        statusExecutor.shutdownNow();
        locationExecutor.shutdownNow();
    }
}
