package com.tomato.live.dispatch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SurgeRadiusTest {

    @Test
    void aFreshOrderUsesTheBaseRadius() {
        assertEquals(10.0, DispatchService.radiusFor(10, 0, 20, 3), 1e-9);
        assertEquals(10.0, DispatchService.radiusFor(10, 19, 20, 3), 1e-9);
    }

    @Test
    void aWaitingOrderSearchesFurtherEveryInterval() {
        assertEquals(20.0, DispatchService.radiusFor(10, 20, 20, 3), 1e-9);
        assertEquals(30.0, DispatchService.radiusFor(10, 40, 20, 3), 1e-9);
    }

    @Test
    void theRadiusIsCapped() {
        assertEquals(30.0, DispatchService.radiusFor(10, 600, 20, 3), 1e-9);
    }

    @Test
    void zeroIntervalDisablesExpansion() {
        assertEquals(10.0, DispatchService.radiusFor(10, 600, 0, 3), 1e-9);
    }
}
