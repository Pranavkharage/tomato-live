package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Plain-language answer built only from facts. Used when no AI key is configured or the AI service is
 * unavailable, so support never goes silent and never says anything that is not in the data.
 */
public final class AnswerBuilder {

    private static final Pattern DELAY_WORDS =
            Pattern.compile("\\b(late|delay|delayed|slow|why|long|taking|stuck|wait|waiting|still)\\b");

    private AnswerBuilder() {
    }

    public static boolean isDelayQuestion(String question) {
        return question != null && DELAY_WORDS.matcher(question.toLowerCase(Locale.ROOT)).find();
    }

    public static String build(OrderFacts f, SupportDataService.RiderState rider,
                               DelayAnalyzer.Analysis analysis, boolean delayQuestion) {
        StringBuilder sb = new StringBuilder(statusSentence(f, rider));
        if (!f.terminal() && rider.etaSeconds() != null) {
            long minutes = Math.max(1, (rider.etaSeconds() + 59) / 60);
            sb.append(" Estimated arrival in about ").append(minutes).append(minutes == 1 ? " minute." : " minutes.");
        }
        if (delayQuestion && f.status() != OrderStatus.DELIVERED && f.status() != OrderStatus.CANCELLED) {
            if (analysis.late()) {
                sb.append(" It is running late: ").append(analysis.explanation());
            } else {
                sb.append(" It is not running late right now.");
            }
        }
        return sb.toString();
    }

    static String statusSentence(OrderFacts f, SupportDataService.RiderState rider) {
        switch (f.status()) {
            case PLACED:
                return f.paymentStatus() == PaymentStatus.PAID
                        ? "Your order has been placed."
                        : "Your order has been placed and is waiting for the payment to be confirmed.";
            case ACCEPTED:
                return "The restaurant has accepted your order and is preparing it.";
            case READY:
                return rider.assigned()
                        ? "Your order is ready and your rider is on the way to the restaurant to pick it up."
                        : "Your order is ready and we are looking for a rider.";
            case PICKED_UP:
                return "Your rider has picked up your order and is on the way to you.";
            case DELIVERED:
                return "Your order has been delivered.";
            case CANCELLED:
                return f.cancelReason() == null || f.cancelReason().isBlank()
                        ? "Your order was cancelled."
                        : "Your order was cancelled (" + f.cancelReason() + ").";
            default:
                return "Your order status is " + f.status() + ".";
        }
    }
}
