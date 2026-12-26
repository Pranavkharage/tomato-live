package com.tomato.live.dispatch;

import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.OfferStore.OfferRow;
import com.tomato.live.dispatch.OfferStore.PendingOrder;
import com.tomato.live.dispatch.OfferStore.RiderSlots;
import com.tomato.live.order.OrderChangedEvent;
import com.tomato.live.order.OrderReadyEvent;
import com.tomato.live.rider.RiderDtos.OfferActionResponse;
import com.tomato.live.rider.RiderDtos.OfferView;
import com.tomato.live.rider.RiderLocationStore;
import com.tomato.live.rider.RiderLocationStore.Candidate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dispatch = "offer READY orders to the nearest free rider", plus the rider's accept/decline.
 *
 * Safety does NOT depend on the dispatcher being perfect. The guarantees live in accept():
 *   1. offer      PENDING -> ACCEPTED   (only if not expired)
 *   2. order      rider_id NULL -> rider (only if still READY)       => one rider per order
 *   3. rider      active_orders + 1      (only if active_orders < capacity) => never over capacity
 * Each is one atomic conditional UPDATE inside one transaction; if any fails, everything rolls back.
 */
@Service
public class DispatchService {

    private static final int CANDIDATES_PER_ORDER = 25;

    public record DispatchResult(int offersCreated, boolean pendingOffers, boolean stuckOrders, Set<UUID> offeredRiders) {
    }

    private final OfferStore offers;
    private final RiderLocationStore locations;
    private final ApplicationEventPublisher events;
    private final OfferPollCache pollCache;
    private final double radiusKm;
    private final int offerTtlSeconds;
    private final int batchSize;
    private final int maxOrderAgeMinutes;
    private final int expandEverySeconds;
    private final int maxRadiusMultiplier;

    public DispatchService(OfferStore offers, RiderLocationStore locations, ApplicationEventPublisher events,
                           OfferPollCache pollCache,
                           @Value("${app.dispatch.radius-km:10}") double radiusKm,
                           @Value("${app.dispatch.offer-ttl-seconds:30}") int offerTtlSeconds,
                           @Value("${app.dispatch.batch-size:100}") int batchSize,
                           @Value("${app.dispatch.max-order-age-minutes:15}") int maxOrderAgeMinutes,
                           @Value("${app.dispatch.expand-every-seconds:20}") int expandEverySeconds,
                           @Value("${app.dispatch.max-radius-multiplier:3}") int maxRadiusMultiplier) {
        this.offers = offers;
        this.locations = locations;
        this.events = events;
        this.pollCache = pollCache;
        this.radiusKm = radiusKm;
        this.offerTtlSeconds = offerTtlSeconds;
        this.batchSize = batchSize;
        this.maxOrderAgeMinutes = maxOrderAgeMinutes;
        this.expandEverySeconds = expandEverySeconds;
        this.maxRadiusMultiplier = maxRadiusMultiplier;
    }

    // ------------------------------------------------------------------ the worker's job

    @Transactional
    public DispatchResult dispatchOnce() {
        offers.expireDue();

        List<PendingOrder> pending = offers.lockOrdersNeedingOffer(batchSize, maxOrderAgeMinutes);
        int created = 0;
        boolean stuck = false;
        Set<UUID> offeredRiders = new HashSet<>();

        if (!pending.isEmpty()) {
            Set<UUID> online = locations.onlineRiderIds();
            Map<UUID, RiderSlots> slots = offers.loadSlots(online);
            Map<UUID, Set<UUID>> alreadyOffered = offers.loadOfferedRiders(
                    pending.stream().map(PendingOrder::orderId).collect(Collectors.toList()));

            for (PendingOrder order : pending) {
                Set<UUID> tried = alreadyOffered.getOrDefault(order.orderId(), Set.of());
                boolean offered = false;
                for (Candidate c : locations.nearest(order.pickupLat(), order.pickupLng(),
                        radiusFor(radiusKm, order.waitedSeconds(), expandEverySeconds, maxRadiusMultiplier), CANDIDATES_PER_ORDER)) {
                    RiderSlots s = slots.get(c.riderId());
                    if (s == null || !s.hasFreeSlot() || tried.contains(c.riderId())) {
                        continue;
                    }
                    if (offers.createOffer(order.orderId(), c.riderId(), offerTtlSeconds)) {
                        s.pending++;
                        created++;
                        offeredRiders.add(c.riderId());
                        offered = true;
                        break;
                    }
                }
                if (!offered) {
                    stuck = true;
                }
            }
        }
        return new DispatchResult(created, offers.anyPending(), stuck, offeredRiders);
    }

    /**
     * Surge-aware search radius: an order that has waited for a rider grows its search area by one base radius
     * every `expandEverySeconds` (up to `maxMultiplier` times), so demand beyond the nearby supply pulls in riders
     * from further away instead of leaving the order stranded. A fresh order always starts with the base radius.
     */
    static double radiusFor(double baseKm, long waitedSeconds, int expandEverySeconds, int maxMultiplier) {
        if (expandEverySeconds <= 0) {
            return baseKm;
        }
        long multiplier = Math.min(maxMultiplier, 1 + waitedSeconds / expandEverySeconds);
        return baseKm * Math.max(1, multiplier);
    }

    public record DispatchStats(int waitingOrders, int pendingOffers, int onlineRiders, int ridersWithFreeSlots,
                                double demandPerFreeRider, String level, double baseRadiusKm, double maxRadiusKm) {
    }

    /** Ops view of demand against supply: NORMAL, BUSY (more waiting orders than free riders) or SURGE (twice as many). */
    public DispatchStats stats() {
        Set<UUID> online = locations.onlineRiderIds();
        Map<UUID, RiderSlots> slots = offers.loadSlots(online);
        int free = (int) slots.values().stream().filter(RiderSlots::hasFreeSlot).count();
        int waiting = offers.countWaitingOrders(maxOrderAgeMinutes);
        double ratio = (double) waiting / Math.max(1, free);
        String level = waiting == 0 ? "NORMAL" : ratio >= 2 ? "SURGE" : ratio >= 1 ? "BUSY" : "NORMAL";
        return new DispatchStats(waiting, offers.countPendingOffers(), online.size(), free,
                Math.round(ratio * 100.0) / 100.0, level, radiusKm, radiusKm * maxRadiusMultiplier);
    }

    // ------------------------------------------------------------------ rider-facing

    /**
     * The most frequent request in the system (every rider polls). No transaction on purpose, so a poll that is
     * answered from memory never touches a database connection at all.
     */
    public List<OfferView> listOffers(UUID riderId) {
        if (pollCache.knownEmpty(riderId)) {
            return List.of();
        }
        long version = pollCache.version(riderId); // read BEFORE the query (see OfferPollCache)
        List<OfferView> found = offers.pendingForRider(riderId);
        if (found.isEmpty()) {
            pollCache.markEmpty(riderId, version);
        }
        return found;
    }

    @Transactional
    public OfferActionResponse accept(UUID riderId, UUID offerId) {
        Optional<UUID> accepted = offers.markAccepted(offerId, riderId);

        if (accepted.isEmpty()) {
            OfferRow row = offers.find(offerId)
                    .filter(r -> r.riderId().equals(riderId))
                    .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "No such offer for this rider"));
            switch (row.status()) {
                case "ACCEPTED":
                    // The same rider accepting twice is harmless: report success, change nothing.
                    return new OfferActionResponse(offerId.toString(), row.orderId().toString(), "ACCEPTED");
                case "PENDING": // past its deadline but the sweeper has not marked it yet
                case "EXPIRED":
                    throw ApiException.conflict("OFFER_EXPIRED",
                            "This offer expired (30 seconds) and was passed to the next rider");
                case "CANCELLED":
                    throw ApiException.conflict("OFFER_CANCELLED", "The order is no longer available");
                default:
                    throw ApiException.conflict("OFFER_CLOSED", "This offer is already " + row.status());
            }
        }

        UUID orderId = accepted.get();
        if (!offers.claimOrder(orderId, riderId)) {
            throw ApiException.conflict("ORDER_NOT_AVAILABLE", "The order was cancelled or already taken");
        }
        if (!offers.reserveSlot(riderId)) {
            throw ApiException.conflict("RIDER_AT_CAPACITY", "You are already carrying the maximum number of orders");
        }
        events.publishEvent(new OrderChangedEvent(orderId)); // customer sees the rider being assigned
        return new OfferActionResponse(offerId.toString(), orderId.toString(), "ACCEPTED");
    }

    @Transactional
    public OfferActionResponse decline(UUID riderId, UUID offerId) {
        Optional<UUID> declined = offers.markDeclined(offerId, riderId);
        if (declined.isPresent()) {
            events.publishEvent(new OrderReadyEvent(declined.get())); // wake dispatch: next rider, now
            return new OfferActionResponse(offerId.toString(), declined.get().toString(), "DECLINED");
        }
        OfferRow row = offers.find(offerId)
                .filter(r -> r.riderId().equals(riderId))
                .orElseThrow(() -> ApiException.notFound("OFFER_NOT_FOUND", "No such offer for this rider"));
        if ("DECLINED".equals(row.status())) {
            return new OfferActionResponse(offerId.toString(), row.orderId().toString(), "DECLINED");
        }
        throw ApiException.conflict("OFFER_CLOSED", "This offer is already " + row.status());
    }
}
