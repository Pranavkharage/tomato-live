package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;

/**
 * Decides, from facts only, whether an order is late and WHY (a reason code ops can count and chart).
 * No AI involved: the language model only phrases the result, it never decides it.
 *
 * "Late" means the order has spent longer in its current stage than we allow:
 *   waiting for payment > 10 min, restaurant preparing > 30 min, no rider found > 5 min,
 *   rider on the way to the restaurant > 15 min, food on the way > 40 min (or ETA over 45 min).
 * A rider who stopped sending locations (offline) while carrying or collecting an order is always a delay.
 */
public final class DelayAnalyzer {

    public enum Reason {
        NONE, PAYMENT_PENDING, RESTAURANT_PREPARING, NO_RIDER_AVAILABLE,
        RIDER_DELAYED_PICKUP, RIDER_OFFLINE, DELIVERY_TAKING_LONGER, CANCELLED
    }

    public record Analysis(boolean late, Reason reason, String explanation) {
    }

    static final long PAYMENT_MINUTES = 10;
    static final long PREPARATION_MINUTES = 30;
    static final long RIDER_SEARCH_MINUTES = 5;
    static final long PICKUP_MINUTES = 15;
    static final long DELIVERY_MINUTES = 40;
    static final long MAX_ETA_SECONDS = 45 * 60;

    private DelayAnalyzer() {
    }

    public static Analysis analyze(OrderStatus status, PaymentStatus payment, boolean riderAssigned,
                                   boolean riderOnline, long minutesInStage, Long etaSeconds) {
        switch (status) {
            case DELIVERED:
                return new Analysis(false, Reason.NONE, "The order has been delivered.");
            case CANCELLED:
                return new Analysis(false, Reason.CANCELLED, "The order was cancelled.");
            case PLACED:
                if (payment != PaymentStatus.PAID) {
                    boolean late = minutesInStage > PAYMENT_MINUTES;
                    return new Analysis(late, late ? Reason.PAYMENT_PENDING : Reason.NONE,
                            "Payment has not been confirmed yet (waiting " + minutesInStage + " min).");
                }
                return new Analysis(false, Reason.NONE, "The order has been placed.");
            case ACCEPTED: {
                boolean late = minutesInStage > PREPARATION_MINUTES;
                return new Analysis(late, late ? Reason.RESTAURANT_PREPARING : Reason.NONE,
                        "The restaurant has been preparing the order for " + minutesInStage + " min.");
            }
            case READY:
                if (!riderAssigned) {
                    boolean late = minutesInStage > RIDER_SEARCH_MINUTES;
                    return new Analysis(late, late ? Reason.NO_RIDER_AVAILABLE : Reason.NONE,
                            "The order is ready and no rider has accepted it yet (" + minutesInStage + " min).");
                }
                if (!riderOnline) {
                    return new Analysis(true, Reason.RIDER_OFFLINE,
                            "The assigned rider has stopped sending their location.");
                }
                {
                    boolean late = minutesInStage > PICKUP_MINUTES;
                    return new Analysis(late, late ? Reason.RIDER_DELAYED_PICKUP : Reason.NONE,
                            "A rider is on the way to the restaurant (" + minutesInStage + " min since assignment).");
                }
            case PICKED_UP: {
                if (!riderOnline) {
                    return new Analysis(true, Reason.RIDER_OFFLINE,
                            "The rider has the order but has stopped sending their location.");
                }
                boolean late = minutesInStage > DELIVERY_MINUTES || (etaSeconds != null && etaSeconds > MAX_ETA_SECONDS);
                return new Analysis(late, late ? Reason.DELIVERY_TAKING_LONGER : Reason.NONE,
                        "The rider picked up the order " + minutesInStage + " min ago and is on the way.");
            }
            default:
                return new Analysis(false, Reason.NONE, "No delay detected.");
        }
    }
}
