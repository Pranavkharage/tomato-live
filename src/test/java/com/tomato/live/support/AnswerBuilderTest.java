package com.tomato.live.support;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.support.DelayAnalyzer.Analysis;
import com.tomato.live.support.DelayAnalyzer.Reason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AnswerBuilderTest {

    private static OrderFacts facts(OrderStatus status, PaymentStatus payment, UUID rider) {
        return new OrderFacts(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), rider, status, payment,
                new BigDecimal("398.00"), null, Instant.now(), Instant.now(), 18.55, 73.85, 18.52, 73.85);
    }

    private static final SupportDataService.RiderState NO_RIDER =
            new SupportDataService.RiderState(false, false, null, null, null, null);

    @Test
    void recognisesDelayQuestions() {
        assertTrue(AnswerBuilder.isDelayQuestion("Why is it late?"));
        assertTrue(AnswerBuilder.isDelayQuestion("why is my order taking so long"));
        assertFalse(AnswerBuilder.isDelayQuestion("Where is my order?"));
    }

    @Test
    void describesTheRealStatusAndNothingElse() {
        String text = AnswerBuilder.build(facts(OrderStatus.PLACED, PaymentStatus.PENDING, null), NO_RIDER,
                new Analysis(false, Reason.NONE, "x"), false);
        assertTrue(text.contains("waiting for the payment"), text);
        assertFalse(text.toLowerCase().contains("delivered"), text);
    }

    @Test
    void includesTheEtaWhenKnownAndTheDelayReasonWhenLate() {
        SupportDataService.RiderState rider = new SupportDataService.RiderState(true, true, 18.53, 73.85, 3L, 420L);
        Analysis late = new Analysis(true, Reason.DELIVERY_TAKING_LONGER, "The rider picked up the order 45 min ago.");
        String text = AnswerBuilder.build(facts(OrderStatus.PICKED_UP, PaymentStatus.PAID, UUID.randomUUID()), rider, late, true);
        assertTrue(text.contains("7 minutes"), text);
        assertTrue(text.contains("running late"), text);
    }

    @Test
    void finishedOrdersDoNotMentionEtaOrDelays() {
        String text = AnswerBuilder.build(facts(OrderStatus.DELIVERED, PaymentStatus.PAID, UUID.randomUUID()),
                new SupportDataService.RiderState(true, true, 18.5, 73.8, 1L, 0L),
                new Analysis(false, Reason.NONE, "x"), true);
        assertTrue(text.contains("delivered"), text);
        assertFalse(text.contains("Estimated"), text);
        assertFalse(text.contains("late"), text);
    }
}
