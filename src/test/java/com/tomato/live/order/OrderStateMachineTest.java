package com.tomato.live.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderStateMachineTest {

    @Test
    void happyPathIsLegal() {
        assertTrue(OrderStateMachine.canMove(OrderStatus.PLACED, OrderStatus.ACCEPTED));
        assertTrue(OrderStateMachine.canMove(OrderStatus.ACCEPTED, OrderStatus.READY));
        assertTrue(OrderStateMachine.canMove(OrderStatus.READY, OrderStatus.PICKED_UP));
        assertTrue(OrderStateMachine.canMove(OrderStatus.PICKED_UP, OrderStatus.DELIVERED));
    }

    @Test
    void skippingStepsIsIllegal() {
        assertFalse(OrderStateMachine.canMove(OrderStatus.PLACED, OrderStatus.READY));
        assertFalse(OrderStateMachine.canMove(OrderStatus.PLACED, OrderStatus.PICKED_UP));
        assertFalse(OrderStateMachine.canMove(OrderStatus.PLACED, OrderStatus.DELIVERED));
        assertFalse(OrderStateMachine.canMove(OrderStatus.ACCEPTED, OrderStatus.DELIVERED));
    }

    @Test
    void goingBackwardsIsIllegal() {
        assertFalse(OrderStateMachine.canMove(OrderStatus.READY, OrderStatus.ACCEPTED));
        assertFalse(OrderStateMachine.canMove(OrderStatus.DELIVERED, OrderStatus.PICKED_UP));
    }

    @Test
    void cancellationAllowedOnlyBeforePickup() {
        assertTrue(OrderStateMachine.canMove(OrderStatus.PLACED, OrderStatus.CANCELLED));
        assertTrue(OrderStateMachine.canMove(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        assertTrue(OrderStateMachine.canMove(OrderStatus.READY, OrderStatus.CANCELLED));
        assertFalse(OrderStateMachine.canMove(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
    }

    @Test
    void terminalStatesHaveNoExit() {
        for (OrderStatus to : OrderStatus.values()) {
            assertFalse(OrderStateMachine.canMove(OrderStatus.DELIVERED, to));
            assertFalse(OrderStateMachine.canMove(OrderStatus.CANCELLED, to));
        }
        assertEquals(Set.of(), OrderStateMachine.allowedFrom(OrderStatus.DELIVERED));
    }
}
