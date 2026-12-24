package com.tomato.live.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Minimal client for Google's Gemini API (generateContent) with function calling.
 *
 * The model is never given order data in the prompt. It is given three TOOLS and told to call them;
 * we run the tools against our database and hand the results back. Round 1 forces at least one tool call
 * (mode ANY) so the model cannot answer from imagination. Any failure (no key, quota, timeout, bad model name)
 * returns Optional.empty() and the caller falls back to a data-only answer. The API key goes in a header and is never logged.
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    private static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final int MAX_ROUNDS = 4;

    public record Outcome(String answer, List<String> toolsUsed) {
    }

    @FunctionalInterface
    public interface ToolExecutor {
        Map<String, Object> execute(String toolName, JsonNode arguments);
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;

    public GeminiClient(ObjectMapper mapper,
                        @Value("${app.support.gemini.api-key:}") String apiKey,
                        @Value("${app.support.gemini.model:gemini-flash-latest}") String model,
                        @Value("${app.support.gemini.timeout-seconds:20}") int timeoutSeconds) {
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        String m = model == null ? "" : model.trim();
        this.model = m.startsWith("models/") ? m.substring("models/".length()) : m;
        this.timeoutSeconds = timeoutSeconds;
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty() && !model.isEmpty();
    }

    public Optional<Outcome> converse(String systemPrompt, String question, ToolExecutor tools) {
        if (!isConfigured()) {
            return Optional.empty();
        }
        try {
            ObjectNode root = mapper.createObjectNode();
            root.putObject("systemInstruction").putArray("parts").addObject().put("text", systemPrompt);
            root.set("tools", toolDeclarations());
            root.putObject("generationConfig").put("temperature", 0.1).put("maxOutputTokens", 2048);

            ArrayNode contents = root.putArray("contents");
            ObjectNode user = contents.addObject();
            user.put("role", "user");
            user.putArray("parts").addObject().put("text", question);

            List<String> toolsUsed = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            for (int round = 0; round < MAX_ROUNDS; round++) {
                // round 0: the model MUST call a tool; later rounds it may answer
                root.putObject("toolConfig").putObject("functionCallingConfig")
                        .put("mode", round == 0 ? "ANY" : "AUTO");

                JsonNode reply = post(root, deadline);
                if (reply == null) {
                    return Optional.empty();
                }
                JsonNode content = reply.path("candidates").path(0).path("content");
                JsonNode parts = content.path("parts");
                if (!parts.isArray() || parts.isEmpty()) {
                    log.warn("Gemini returned no content (finishReason={})",
                            reply.path("candidates").path(0).path("finishReason").asText("?"));
                    return Optional.empty();
                }

                List<JsonNode> calls = new ArrayList<>();
                StringBuilder text = new StringBuilder();
                for (JsonNode part : parts) {
                    if (part.has("functionCall")) {
                        calls.add(part.get("functionCall"));
                    } else if (part.has("text") && !part.path("thought").asBoolean(false)) {
                        text.append(part.get("text").asText());
                    }
                }

                if (calls.isEmpty()) {
                    String answer = text.toString().trim();
                    return answer.isEmpty() || toolsUsed.isEmpty()
                            ? Optional.empty() : Optional.of(new Outcome(answer, toolsUsed));
                }

                contents.add(content); // the model's turn, exactly as received (keeps any thought signatures)
                ObjectNode toolTurn = contents.addObject();
                toolTurn.put("role", "user");
                ArrayNode responseParts = toolTurn.putArray("parts");
                for (JsonNode call : calls) {
                    String name = call.path("name").asText();
                    Map<String, Object> result = tools.execute(name, call.path("args"));
                    toolsUsed.add(name);
                    ObjectNode fr = responseParts.addObject().putObject("functionResponse");
                    fr.put("name", name);
                    fr.set("response", mapper.valueToTree(result));
                }
            }
            log.warn("Gemini kept asking for tools after {} rounds; giving up", MAX_ROUNDS);
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Gemini call failed: {}", e.toString());
            return Optional.empty();
        }
    }

    /**
     * One call to Gemini. Temporary problems (timeouts, 429, 500-504) are retried once; everything must fit
     * inside the overall deadline so a customer never waits long. Returns null when it did not work out.
     */
    private JsonNode post(ObjectNode body, long deadlineNanos) throws IOException, InterruptedException {
        String json = mapper.writeValueAsString(body);
        for (int attempt = 0; attempt < 2; attempt++) {
            long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000;
            if (remainingMs < 3000) {
                log.warn("Gemini: out of time budget");
                return null;
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + model + ":generateContent"))
                    .timeout(Duration.ofMillis(Math.min(timeoutSeconds * 1000L, remainingMs)))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey) // header, not URL: the key can never end up in a log line
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                if (code == 200) {
                    return mapper.readTree(response.body());
                }
                String text = response.body() == null ? "" : response.body();
                log.warn("Gemini answered HTTP {} for model '{}' (attempt {}): {}", code, model, attempt + 1,
                        text.substring(0, Math.min(300, text.length())));
                boolean temporary = code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
                if (!temporary || attempt == 1) {
                    return null;
                }
            } catch (IOException e) { // timeouts, resets, unreadable body
                log.warn("Gemini request failed (attempt {}): {}", attempt + 1, e.toString());
                if (attempt == 1) {
                    return null;
                }
            }
            Thread.sleep(1200);
        }
        return null;
    }

    private ArrayNode toolDeclarations() {
        ArrayNode tools = mapper.createArrayNode();
        ArrayNode declarations = tools.addObject().putArray("functionDeclarations");
        declare(declarations, "get_order_status",
                "Current status of the customer's order: status, payment status, total, how long it has been in this status, whether a rider is assigned.");
        declare(declarations, "get_rider_location",
                "Where the assigned rider is right now, whether the rider is online, and the estimated time of arrival in seconds and minutes.");
        declare(declarations, "get_delay_analysis",
                "Whether the order is running late and the reason code and explanation, computed from real order data.");
        return tools;
    }

    private static void declare(ArrayNode declarations, String name, String description) {
        ObjectNode fn = declarations.addObject();
        fn.put("name", name);
        fn.put("description", description);
        ObjectNode params = fn.putObject("parameters");
        params.put("type", "OBJECT");
        params.putObject("properties").putObject("order_id")
                .put("type", "STRING").put("description", "The order id from the conversation context");
        params.putArray("required").add("order_id");
    }
}
