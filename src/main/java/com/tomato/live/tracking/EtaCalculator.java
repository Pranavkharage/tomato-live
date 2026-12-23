package com.tomato.live.tracking;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.rider.RiderLocationStore;

/**
 * Estimated time of arrival, in seconds, from straight-line distance.
 *
 *   READY  (rider assigned, heading to the restaurant): rider -> restaurant -> customer
 *   PICKED_UP (food on board):                          rider -> customer
 *   DELIVERED: 0.   CANCELLED or no rider/location yet: unknown (null).
 *
 * Straight-line distance is multiplied by 1.3 because roads are never straight.
 * Speed is configurable (default 20 km/h, a realistic city average for a scooter).
 */
public final class EtaCalculator {

    static final double ROAD_FACTOR = 1.3;

    private EtaCalculator() {
    }

    public static Long etaSeconds(OrderStatus status, Double riderLat, Double riderLng,
                                  double pickupLat, double pickupLng,
                                  Double deliveryLat, Double deliveryLng, double speedKmh) {
        if (status == OrderStatus.DELIVERED) {
            return 0L;
        }
        if (status == OrderStatus.CANCELLED || riderLat == null || riderLng == null || speedKmh <= 0) {
            return null;
        }
        double dropLat = deliveryLat != null ? deliveryLat : pickupLat;
        double dropLng = deliveryLng != null ? deliveryLng : pickupLng;

        double km;
        if (status == OrderStatus.PICKED_UP) {
            km = RiderLocationStore.distanceKm(riderLat, riderLng, dropLat, dropLng);
        } else if (status == OrderStatus.READY) {
            km = RiderLocationStore.distanceKm(riderLat, riderLng, pickupLat, pickupLng)
                    + RiderLocationStore.distanceKm(pickupLat, pickupLng, dropLat, dropLng);
        } else {
            return null; // PLACED / ACCEPTED: no rider yet
        }
        return Math.round(km * ROAD_FACTOR / speedKmh * 3600.0);
    }
}
