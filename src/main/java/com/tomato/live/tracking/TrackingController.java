package com.tomato.live.tracking;

import com.tomato.live.auth.AuthUser;
import com.tomato.live.order.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final OrderService orderService;
    private final TrackingService tracking;

    public TrackingController(OrderService orderService, TrackingService tracking) {
        this.orderService = orderService;
        this.tracking = tracking;
    }

    @GetMapping("/{id}/track")
    @Operation(summary = "Live tracking (Server-Sent Events)",
            description = "Keep the connection open. Events: snapshot (first), status (order changed), location (rider moved). "
                    + "Each event's data is JSON: order_id, status, rider_id, rider_location{lat,lng,updated_at}, "
                    + "eta_seconds, eta_minutes, timestamp. The stream closes when the order is DELIVERED or CANCELLED. "
                    + "Auth: Authorization: Bearer <token>, or ?token=<jwt> for browsers (EventSource cannot set headers).")
    public SseEmitter track(@AuthenticationPrincipal AuthUser caller, @PathVariable UUID id,
                            HttpServletResponse response) {
        orderService.get(caller, id); // same access rules as reading the order: 403 / 404 otherwise
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no"); // ask proxies not to buffer the stream
        return tracking.subscribe(id);
    }
}
