package com.tomato.live.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.tomato.live.auth.AuthUser;
import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.OrderService;
import com.tomato.live.support.SupportDataService.RiderState;
import com.tomato.live.support.SupportDtos.AskRequest;
import com.tomato.live.support.SupportDtos.AskResponse;
import com.tomato.live.support.SupportDtos.DelaysResponse;
import com.tomato.live.support.SupportDtos.LateOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * "Where is my order?" and "Why is it late?".
 *
 * Grounding rules (what makes the answer trustworthy):
 *  1. The caller must be allowed to see the order (same rule as reading it). Tools are locked to THAT order id,
 *     so a clever question cannot make the AI look at someone else's order.
 *  2. The AI gets no order data in its prompt. It must call tools, and the tools read the database.
 *  3. The structured fields in the response (status, eta, is_late, delay_reason) are computed from the database
 *     and returned as they are, so even a badly worded AI answer cannot change them.
 *  4. If the AI is unavailable, a template built from the same facts answers instead (source = "fallback").
 */
@Service
public class SupportService {

    private final SupportDataService data;
    private final OrderService orders;
    private final GeminiClient gemini;
    private final AskRateLimiter limiter;
    private final Semaphore llmPermits;

    public SupportService(SupportDataService data, OrderService orders, GeminiClient gemini, AskRateLimiter limiter,
                          @Value("${app.support.max-concurrent-llm:3}") int maxConcurrentLlm) {
        this.data = data;
        this.orders = orders;
        this.gemini = gemini;
        this.limiter = limiter;
        this.llmPermits = new Semaphore(maxConcurrentLlm);
    }

    public AskResponse ask(AuthUser caller, AskRequest request) {
        limiter.check(caller.id());

        UUID orderId = resolveOrder(caller, request);
        orders.get(caller, orderId); // 403 / 404 exactly like reading the order

        OrderFacts facts = data.load(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "No order with this id"));
        RiderState rider = data.riderState(facts);
        DelayAnalyzer.Analysis analysis = data.analyze(facts, rider);
        String question = request.question().trim();

        String answer = null;
        List<String> toolsUsed = List.of();
        String source = "fallback";
        String fallbackReason = null;

        if (!gemini.isConfigured()) {
            fallbackReason = "NOT_CONFIGURED";
        } else if (!llmPermits.tryAcquire()) {
            fallbackReason = "AI_BUSY";
        } else {
            try {
                Optional<GeminiClient.Outcome> outcome = gemini.converse(systemPrompt(orderId), question,
                        (name, args) -> runTool(name, args, orderId, facts, rider, analysis));
                if (outcome.isPresent()) {
                    answer = outcome.get().answer();
                    toolsUsed = outcome.get().toolsUsed();
                    source = "llm";
                } else {
                    fallbackReason = "AI_UNAVAILABLE";
                }
            } finally {
                llmPermits.release();
            }
        }
        if (answer == null) {
            answer = AnswerBuilder.build(facts, rider, analysis, AnswerBuilder.isDelayQuestion(question));
            toolsUsed = List.of("get_order_status", "get_rider_location", "get_delay_analysis");
        }

        return new AskResponse(answer, orderId.toString(), facts.status(), facts.paymentStatus(),
                facts.terminal() ? null : rider.etaSeconds(), analysis.late(), analysis.reason().name(),
                analysis.explanation(), toolsUsed, source, fallbackReason);
    }

    /** Ops view: every unfinished order that is late, with a reason code, plus counts per reason. */
    public DelaysResponse delays() {
        List<OrderFacts> active = data.loadActive(200);
        List<LateOrder> late = new ArrayList<>();
        Map<String, Long> counts = new TreeMap<>();
        Instant now = Instant.now();
        for (OrderFacts f : active) {
            RiderState rider = data.riderState(f);
            DelayAnalyzer.Analysis a = data.analyze(f, rider);
            if (a.late()) {
                late.add(new LateOrder(f.orderId().toString(), f.status(), a.reason().name(), a.explanation(),
                        f.minutesInStage(now)));
                counts.merge(a.reason().name(), 1L, Long::sum);
            }
        }
        return new DelaysResponse(active.size(), late, counts);
    }

    private UUID resolveOrder(AuthUser caller, AskRequest request) {
        if (request.orderId() != null) {
            return request.orderId();
        }
        if (caller.role() != Role.CUSTOMER) {
            throw ApiException.badRequest("MISSING_ORDER_ID", "order_id is required");
        }
        return data.latestOrderOf(caller.id())
                .orElseThrow(() -> ApiException.notFound("NO_ORDER", "You have not placed any orders yet"));
    }

    private static String systemPrompt(UUID orderId) {
        return "You are the customer support assistant of Tomato, a food delivery service. "
                + "The customer is asking about order " + orderId + ". "
                + "Always call the tools with exactly this order_id before answering. "
                + "Use ONLY facts returned by the tools. Never guess or invent a status, a time, a location or a reason. "
                + "If a tool does not provide something, say you do not have that information. "
                + "If the customer asks why the order is late, explain using the delay analysis tool. "
                + "Answer in 1 to 3 short, friendly sentences. Do not mention tools, ids or technical terms.";
    }

    private Map<String, Object> runTool(String name, JsonNode args, UUID allowedOrder, OrderFacts facts,
                                        RiderState rider, DelayAnalyzer.Analysis analysis) {
        String requested = args.path("order_id").asText("");
        if (!requested.isEmpty() && !requested.equalsIgnoreCase(allowedOrder.toString())) {
            return Map.of("error", "You may only ask about the order of this conversation.");
        }
        return switch (name) {
            case "get_order_status" -> data.orderStatusTool(facts, rider);
            case "get_rider_location" -> data.riderLocationTool(facts, rider);
            case "get_delay_analysis" -> data.delayTool(analysis);
            default -> Map.of("error", "Unknown tool " + name);
        };
    }
}
