package com.tomato.live.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tomato.live.order.OrderStatus;
import org.junit.jupiter.api.Test;

class EtaCalculatorTest {

    private static final double PICKUP_LAT = 18.52, PICKUP_LNG = 73.85;
    private static final double DROP_LAT = 18.55, DROP_LNG = 73.85;   // about 3.3 km north of the restaurant
    private static final double SPEED = 20;

    @Test
    void deliveredIsZeroAndCancelledIsUnknown() {
        assertEquals(0L, EtaCalculator.etaSeconds(OrderStatus.DELIVERED, null, null, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED));
        assertNull(EtaCalculator.etaSeconds(OrderStatus.CANCELLED, 18.5, 73.8, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED));
    }

    @Test
    void unknownUntilARiderHasALocation() {
        assertNull(EtaCalculator.etaSeconds(OrderStatus.READY, null, null, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED));
        assertNull(EtaCalculator.etaSeconds(OrderStatus.PLACED, 18.5, 73.8, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED));
    }

    @Test
    void pickedUpEtaIsDistanceToCustomerOverSpeed() {
        // rider standing at the restaurant, customer about 3.3 km away: 3.3 * 1.3 / 20 h = about 12.9 min
        Long eta = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, PICKUP_LAT, PICKUP_LNG, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        assertNotNull(eta);
        assertTrue(eta > 700 && eta < 850, "got " + eta);
    }

    @Test
    void etaShrinksAsTheRiderGetsCloser() {
        Long far = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, 18.52, 73.85, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        Long mid = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, 18.54, 73.85, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        Long near = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, 18.549, 73.85, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        assertTrue(far > mid && mid > near, far + " " + mid + " " + near);
    }

    @Test
    void beforePickupTheRestaurantLegIsIncluded() {
        // rider 1 km from the restaurant: ETA = that leg + restaurant to customer, so it exceeds the pickup-only ETA
        Long beforePickup = EtaCalculator.etaSeconds(OrderStatus.READY, 18.511, 73.85, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        Long afterPickup = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, 18.52, 73.85, PICKUP_LAT, PICKUP_LNG, DROP_LAT, DROP_LNG, SPEED);
        assertTrue(beforePickup > afterPickup, beforePickup + " vs " + afterPickup);
    }

    @Test
    void missingDeliveryPointFallsBackToTheRestaurant() {
        Long eta = EtaCalculator.etaSeconds(OrderStatus.PICKED_UP, PICKUP_LAT, PICKUP_LNG, PICKUP_LAT, PICKUP_LNG, null, null, SPEED);
        assertEquals(0L, eta);
    }
}
