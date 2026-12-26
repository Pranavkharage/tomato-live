package com.tomato.live.dispatch;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/dispatch")
@PreAuthorize("hasRole('ADMIN')")
public class DispatchStatsController {

    private final DispatchService dispatch;

    public DispatchStatsController(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @GetMapping("/stats")
    @Operation(summary = "Ops: demand against supply right now (surge level)",
            description = "waitingOrders = READY orders without a rider; ridersWithFreeSlots = online riders who can take another order. "
                    + "level is NORMAL, BUSY (demand >= supply) or SURGE (demand >= 2x supply). Orders that wait longer search further away.")
    public DispatchService.DispatchStats stats() {
        return dispatch.stats();
    }
}
