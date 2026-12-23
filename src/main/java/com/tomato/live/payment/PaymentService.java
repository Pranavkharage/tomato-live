package com.tomato.live.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.CustomerOrder;
import com.tomato.live.order.CustomerOrderRepository;
import com.tomato.live.order.OrderChangedEvent;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.payment.PaymentDtos.WebhookEvent;
import com.tomato.live.payment.PaymentDtos.WebhookResult;
import java.io.IOException;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final String SUCCEEDED = "payment.succeeded";

    private final CustomerOrderRepository orders;
    private final PaymentEventStore events;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher publisher;

    public PaymentService(CustomerOrderRepository orders, PaymentEventStore events, ObjectMapper mapper,
                          ApplicationEventPublisher publisher) {
        this.orders = orders;
        this.events = events;
        this.mapper = mapper;
        this.publisher = publisher;
    }

    /** Call only AFTER the signature has been verified. */
    @Transactional
    public WebhookResult process(byte[] rawBody) {
        WebhookEvent event = parse(rawBody);

        if (!SUCCEEDED.equals(event.type())) {
            return new WebhookResult(true, "ignored");
        }
        if (event.id() == null || event.id().isBlank() || event.data() == null || event.data().orderId() == null) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "Event needs an id and data.order_id");
        }

        // Same event delivered twice: the second claim fails, nothing is applied again.
        if (!events.claim(event.id(), event.data().orderId(), event.type())) {
            return new WebhookResult(true, "duplicate");
        }

        CustomerOrder order = orders.findById(event.data().orderId())
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "No order with this id"));

        if (event.data().amount() != null && order.getTotal().compareTo(event.data().amount()) != 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AMOUNT_MISMATCH",
                    "Paid amount does not match the order total");
        }

        int changed = orders.markPaidAndAccept(order.getId(), Instant.now(),
                PaymentStatus.PAID, OrderStatus.ACCEPTED, PaymentStatus.PENDING, OrderStatus.PLACED);
        if (changed == 1) {
            publisher.publishEvent(new OrderChangedEvent(order.getId()));
            return new WebhookResult(true, "processed");
        }

        CustomerOrder current = orders.findById(order.getId()).orElse(order);
        if (current.getPaymentStatus() == PaymentStatus.PAID) {
            return new WebhookResult(true, "already_paid");
        }
        log.warn("Payment {} arrived for order {} in status {}: ignored (needs a refund)",
                event.id(), order.getId(), current.getStatus());
        return new WebhookResult(true, "ignored");
    }

    private WebhookEvent parse(byte[] rawBody) {
        try {
            return mapper.readValue(rawBody, WebhookEvent.class);
        } catch (IOException e) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "Webhook body is not valid JSON for this event");
        }
    }
}
