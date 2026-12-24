package com.tomato.live.support;

import com.tomato.live.auth.AuthUser;
import com.tomato.live.support.SupportDtos.AskRequest;
import com.tomato.live.support.SupportDtos.AskResponse;
import com.tomato.live.support.SupportDtos.DelaysResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService support;

    public SupportController(SupportService support) {
        this.support = support;
    }

    @PostMapping("/ask")
    @Operation(summary = "Ask support about an order (\"Where is my order?\", \"Why is it late?\")",
            description = "Answers come from real order data via tool calls; the AI never sees data it did not fetch through a tool. "
                    + "status, eta_seconds, is_late and delay_reason are exact values from the database. "
                    + "source is 'llm' when the AI phrased the answer, 'fallback' when a template did (AI key missing or unavailable). "
                    + "order_id is optional for customers (their latest order). Limited to 10 questions per user per minute.")
    public AskResponse ask(@AuthenticationPrincipal AuthUser caller, @Valid @RequestBody AskRequest request) {
        return support.ask(caller, request);
    }

    @GetMapping("/delays")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Ops: late orders with a classified delay reason, and counts per reason")
    public DelaysResponse delays() {
        return support.delays();
    }
}
