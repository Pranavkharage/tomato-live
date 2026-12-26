package com.tomato.live.order;

import com.tomato.live.auth.AuthUser;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.RateLimiters;
import com.tomato.live.order.OrderDtos.CreateOrderRequest;
import com.tomato.live.order.OrderDtos.OrderResponse;
import com.tomato.live.order.OrderDtos.StatusRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final RateLimiters limiters;

    public OrderController(OrderService orderService, RateLimiters limiters) {
        this.orderService = orderService;
        this.limiters = limiters;
    }

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Place an order (CUSTOMER)",
            description = "Requires an Idempotency-Key header. Sending the same key with the same body again "
                    + "returns the SAME order (never a second one). Same key with a different body returns 422.")
    public ResponseEntity<OrderResponse> create(
            @AuthenticationPrincipal AuthUser caller,
            @Parameter(description = "Unique key per order attempt, e.g. a UUID", required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        if (!limiters.orderCreate.tryAcquire(caller.id().toString())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many orders in a short time. Please wait a minute.");
        }
        OrderService.CreateResult result = orderService.create(caller, idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(result.order());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one order (customer, its restaurant, its rider, or admin)")
    public OrderResponse get(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id) {
        return orderService.get(caller, id);
    }

    @GetMapping
    @Operation(summary = "List my latest 50 orders (admin sees all)")
    public List<OrderResponse> list(@AuthenticationPrincipal AuthUser caller) {
        return orderService.list(caller);
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Move an order to a new status",
            description = "Only legal moves are allowed: PLACED > ACCEPTED > READY > PICKED_UP > DELIVERED, "
                    + "and CANCELLED from PLACED/ACCEPTED/READY. Illegal moves return 409.")
    public OrderResponse updateStatus(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                                      @Valid @RequestBody StatusRequest request) {
        return orderService.changeStatus(caller, id, request.status(), request.reason());
    }
}
