package com.tomato.live.order;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The single source of truth for which status moves are legal.
 *
 * PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED, plus CANCELLED from
 * PLACED, ACCEPTED or READY (never after the rider has picked the food up).
 * DELIVERED and CANCELLED are terminal.
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> NEXT = new EnumMap<>(OrderStatus.class);

    static {
        NEXT.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        NEXT.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        NEXT.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        NEXT.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        NEXT.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        NEXT.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    private OrderStateMachine() {
    }

    public static boolean canMove(OrderStatus from, OrderStatus to) {
        return NEXT.get(from).contains(to);
    }

    public static Set<OrderStatus> allowedFrom(OrderStatus from) {
        return Collections.unmodifiableSet(NEXT.get(from));
    }
}
