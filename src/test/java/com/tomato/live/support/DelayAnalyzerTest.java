package com.tomato.live.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.support.DelayAnalyzer.Analysis;
import com.tomato.live.support.DelayAnalyzer.Reason;
import org.junit.jupiter.api.Test;

class DelayAnalyzerTest {

    @Test
    void freshOrdersAreNotLate() {
        assertFalse(DelayAnalyzer.analyze(OrderStatus.PLACED, PaymentStatus.PENDING, false, false, 2, null).late());
        assertFalse(DelayAnalyzer.analyze(OrderStatus.ACCEPTED, PaymentStatus.PAID, false, false, 10, null).late());
        assertFalse(DelayAnalyzer.analyze(OrderStatus.READY, PaymentStatus.PAID, false, false, 2, null).late());
        assertFalse(DelayAnalyzer.analyze(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, true, 10, 600L).late());
    }

    @Test
    void eachStageHasItsOwnReasonWhenTooSlow() {
        assertEquals(Reason.PAYMENT_PENDING,
                DelayAnalyzer.analyze(OrderStatus.PLACED, PaymentStatus.PENDING, false, false, 11, null).reason());
        assertEquals(Reason.RESTAURANT_PREPARING,
                DelayAnalyzer.analyze(OrderStatus.ACCEPTED, PaymentStatus.PAID, false, false, 31, null).reason());
        assertEquals(Reason.NO_RIDER_AVAILABLE,
                DelayAnalyzer.analyze(OrderStatus.READY, PaymentStatus.PAID, false, false, 6, null).reason());
        assertEquals(Reason.RIDER_DELAYED_PICKUP,
                DelayAnalyzer.analyze(OrderStatus.READY, PaymentStatus.PAID, true, true, 16, null).reason());
        assertEquals(Reason.DELIVERY_TAKING_LONGER,
                DelayAnalyzer.analyze(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, true, 41, null).reason());
    }

    @Test
    void aLongEtaCountsAsLate() {
        Analysis a = DelayAnalyzer.analyze(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, true, 5, 50 * 60L);
        assertTrue(a.late());
        assertEquals(Reason.DELIVERY_TAKING_LONGER, a.reason());
    }

    @Test
    void anOfflineRiderIsAlwaysADelay() {
        assertEquals(Reason.RIDER_OFFLINE,
                DelayAnalyzer.analyze(OrderStatus.READY, PaymentStatus.PAID, true, false, 1, null).reason());
        assertEquals(Reason.RIDER_OFFLINE,
                DelayAnalyzer.analyze(OrderStatus.PICKED_UP, PaymentStatus.PAID, true, false, 1, null).reason());
    }

    @Test
    void finishedOrdersAreNeverLate() {
        Analysis delivered = DelayAnalyzer.analyze(OrderStatus.DELIVERED, PaymentStatus.PAID, true, true, 500, null);
        Analysis cancelled = DelayAnalyzer.analyze(OrderStatus.CANCELLED, PaymentStatus.PAID, false, false, 500, null);
        assertFalse(delivered.late());
        assertFalse(cancelled.late());
        assertEquals(Reason.CANCELLED, cancelled.reason());
    }
}
