package com.tomato.live.payment;

import com.tomato.live.payment.PaymentDtos.WebhookResult;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final SignatureVerifier verifier;
    private final PaymentService paymentService;

    public PaymentController(SignatureVerifier verifier, PaymentService paymentService) {
        this.verifier = verifier;
        this.paymentService = paymentService;
    }

    @PostMapping("/webhook")
    @Operation(summary = "Payment provider webhook (signed)",
            description = "Header X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 of \"<t>.<raw body>\">. "
                    + "Forged or stale signatures return 401. A re-delivered event id returns 200 with result=duplicate "
                    + "and changes nothing. A successful payment marks the order PAID and moves PLACED to ACCEPTED.")
    public WebhookResult webhook(@RequestBody byte[] rawBody,
                                 @RequestHeader(value = "X-Signature", required = false) String signature) {
        verifier.verify(signature, rawBody); // BEFORE anything is parsed or trusted
        return paymentService.process(rawBody);
    }
}
