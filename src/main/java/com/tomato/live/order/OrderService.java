package com.tomato.live.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.auth.AuthUser;
import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;
import com.tomato.live.dispatch.OfferStore;
import com.tomato.live.order.OrderDtos.CreateOrderRequest;
import com.tomato.live.order.OrderDtos.ItemRequest;
import com.tomato.live.order.OrderDtos.OrderResponse;
import com.tomato.live.restaurant.RestaurantProfileRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    private final CustomerOrderRepository orders;
    private final RestaurantProfileRepository restaurants;
    private final IdempotencyStore idempotency;
    private final ObjectMapper mapper;
    private final OfferStore offers;
    private final ApplicationEventPublisher events;

    public OrderService(CustomerOrderRepository orders, RestaurantProfileRepository restaurants,
                        IdempotencyStore idempotency, ObjectMapper mapper,
                        OfferStore offers, ApplicationEventPublisher events) {
        this.orders = orders;
        this.restaurants = restaurants;
        this.idempotency = idempotency;
        this.mapper = mapper;
        this.offers = offers;
        this.events = events;
    }

    public record CreateResult(OrderResponse order, boolean replayed) {
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public CreateResult create(AuthUser caller, String rawIdempotencyKey, CreateOrderRequest req) {
        String key = normalizeKey(rawIdempotencyKey);
        String hash = hashOf(req);

        // Atomic claim: only ONE of any number of concurrent requests with this key gets past here.
        if (!idempotency.claim(caller.id(), key, hash)) {
            return new CreateResult(replay(caller.id(), key, hash), true);
        }

        if (!restaurants.existsById(req.restaurantId())) {
            throw ApiException.notFound("RESTAURANT_NOT_FOUND", "No restaurant with this id");
        }

        List<OrderItem> items = req.items().stream().map(OrderService::toItem).toList();
        BigDecimal total = items.stream()
                .map(i -> i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        if (total.signum() <= 0) {
            throw ApiException.badRequest("VALIDATION_FAILED", "Order total must be greater than zero");
        }

        Double lat = null;
        Double lng = null;
        if (req.delivery() != null) {
            lat = req.delivery().lat();
            lng = req.delivery().lng();
        } else if (req.deliveryLat() != null && req.deliveryLng() != null) {
            lat = req.deliveryLat();
            lng = req.deliveryLng();
        }

        CustomerOrder order = orders.saveAndFlush(
                new CustomerOrder(caller.id(), req.restaurantId(), total, lat, lng, items));
        idempotency.attach(caller.id(), key, order.getId());
        return new CreateResult(OrderResponse.from(order), false);
    }

    private OrderResponse replay(UUID customerId, String key, String hash) {
        IdempotencyStore.Entry entry = idempotency.find(customerId, key)
                .orElseThrow(() -> ApiException.conflict("IDEMPOTENCY_CONFLICT", "Please retry the request"));
        if (!entry.requestHash().equals(hash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request body");
        }
        if (entry.orderId() == null) {
            throw ApiException.conflict("IDEMPOTENCY_IN_PROGRESS", "The original request is still being processed");
        }
        return orders.findById(entry.orderId())
                .map(OrderResponse::from)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found"));
    }

    private static OrderItem toItem(ItemRequest r) {
        String name = (r.name() == null || r.name().isBlank()) ? "Item" : r.name().trim();
        int quantity = r.quantity() == null ? 1 : r.quantity();
        return new OrderItem(name, quantity, r.unitPrice().setScale(2, RoundingMode.HALF_UP));
    }

    private static String normalizeKey(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.badRequest("MISSING_IDEMPOTENCY_KEY", "The Idempotency-Key header is required");
        }
        String key = raw.trim();
        if (key.length() > 100) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be at most 100 characters");
        }
        return key;
    }

    private String hashOf(CreateOrderRequest req) {
        try {
            byte[] json = mapper.writeValueAsBytes(req);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not hash request", e);
        }
    }

    // ------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public OrderResponse get(AuthUser caller, UUID id) {
        CustomerOrder order = load(id);
        assertCanView(caller, order);
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> list(AuthUser caller) {
        List<CustomerOrder> found = switch (caller.role()) {
            case CUSTOMER -> orders.findTop50ByCustomerIdOrderByCreatedAtDesc(caller.id());
            case RESTAURANT -> orders.findTop50ByRestaurantIdOrderByCreatedAtDesc(caller.id());
            case RIDER -> orders.findTop50ByRiderIdOrderByCreatedAtDesc(caller.id());
            case ADMIN -> orders.findTop50ByOrderByCreatedAtDesc();
        };
        return found.stream().map(OrderResponse::from).toList();
    }

    // ------------------------------------------------------------------ status changes

    /**
     * Order of checks (on purpose): exists -> caller belongs to the order (403) -> move is legal (409)
     * -> caller's role may make THIS move (403) -> business rules (409) -> atomic compare-and-set.
     */
    @Transactional
    public OrderResponse changeStatus(AuthUser caller, UUID id, String requested, String reason) {
        OrderStatus target = parseStatus(requested);
        CustomerOrder order = load(id);
        assertParty(caller, order);
        OrderStatus from = order.getStatus();

        // Payment already auto-accepted the order; a restaurant confirming it again is harmless.
        if (target == OrderStatus.ACCEPTED && from == OrderStatus.ACCEPTED
                && order.getPaymentStatus() == PaymentStatus.PAID
                && mayPerform(caller, order, from, target)) {
            return OrderResponse.from(order);
        }

        if (!OrderStateMachine.canMove(from, target)) {
            throw ApiException.conflict("ILLEGAL_TRANSITION",
                    "Cannot move an order from " + from + " to " + target);
        }
        if (!mayPerform(caller, order, from, target)) {
            throw ApiException.forbidden("FORBIDDEN_TRANSITION",
                    "Your role is not allowed to move this order from " + from + " to " + target);
        }
        if (target == OrderStatus.ACCEPTED && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict("PAYMENT_REQUIRED", "The order cannot be accepted before payment succeeds");
        }
        if (target == OrderStatus.PICKED_UP && order.getRiderId() == null) {
            throw ApiException.conflict("NO_RIDER_ASSIGNED", "No rider has been assigned to this order yet");
        }

        String cancelReason = (target == OrderStatus.CANCELLED && reason != null && !reason.isBlank())
                ? reason.trim() : null;
        int updated = orders.transition(id, from, target, Instant.now(), cancelReason);
        if (updated == 0) {
            throw ApiException.conflict("CONCURRENT_UPDATE", "The order was changed by someone else; reload and retry");
        }
        if (target == OrderStatus.READY) {
            events.publishEvent(new OrderReadyEvent(id)); // wake the dispatcher: find a rider now
        }
        if (target == OrderStatus.CANCELLED) {
            offers.cancelPendingOffers(id); // nobody can accept a cancelled order
        }
        if (target == OrderStatus.CANCELLED || target == OrderStatus.DELIVERED) {
            // Read the rider AFTER our own update of the row: a rider accepting at the same moment
            // cannot slip past us, so the slot is always handed back.
            UUID riderId = offers.currentRider(id);
            if (riderId != null) {
                offers.releaseSlot(riderId);
                events.publishEvent(new OrderReadyEvent(id)); // a slot is free: waiting orders may go out
            }
        }
        events.publishEvent(new OrderChangedEvent(id)); // live tracking pushes the new status
        return OrderResponse.from(load(id));
    }

    private static boolean mayPerform(AuthUser caller, CustomerOrder o, OrderStatus from, OrderStatus to) {
        return switch (caller.role()) {
            case ADMIN -> true;
            case CUSTOMER -> to == OrderStatus.CANCELLED
                    && (from == OrderStatus.PLACED || from == OrderStatus.ACCEPTED);
            case RESTAURANT -> to == OrderStatus.ACCEPTED || to == OrderStatus.READY || to == OrderStatus.CANCELLED;
            case RIDER -> to == OrderStatus.PICKED_UP || to == OrderStatus.DELIVERED;
        };
    }

    private static void assertParty(AuthUser caller, CustomerOrder o) {
        boolean party = switch (caller.role()) {
            case ADMIN -> true;
            case CUSTOMER -> o.getCustomerId().equals(caller.id());
            case RESTAURANT -> o.getRestaurantId().equals(caller.id());
            case RIDER -> o.getRiderId() != null && o.getRiderId().equals(caller.id());
        };
        if (!party) {
            throw ApiException.forbidden("FORBIDDEN", "You are not a party to this order");
        }
    }

    /** Like assertParty, but a rider may also read an order they have a live offer for. */
    private void assertCanView(AuthUser caller, CustomerOrder o) {
        if (caller.role() == Role.RIDER
                && (o.getRiderId() == null || !o.getRiderId().equals(caller.id()))
                && offers.hasPendingOffer(o.getId(), caller.id())) {
            return;
        }
        assertParty(caller, o);
    }

    private CustomerOrder load(UUID id) {
        return orders.findById(id)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "No order with this id"));
    }

    private static OrderStatus parseStatus(String raw) {
        try {
            return OrderStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_STATUS",
                    "Unknown status '" + raw + "'. Use one of PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, CANCELLED");
        }
    }
}
