package com.tomato.live.payment;

import com.tomato.live.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Verifies the header  X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256("<t>.<raw body>")>.
 * - uses the RAW request bytes (re-serialised JSON would change the signature)
 * - compares in constant time
 * - rejects timestamps outside the tolerance window (stops replays of old captured requests)
 */
@Component
public class SignatureVerifier {

    private final byte[] secret;
    private final long toleranceSeconds;

    public SignatureVerifier(@Value("${app.payment.webhook-secret}") String secret,
                             @Value("${app.payment.tolerance-seconds:300}") long toleranceSeconds) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.toleranceSeconds = toleranceSeconds;
    }

    public void verify(String header, byte[] rawBody) {
        verify(header, rawBody, Instant.now().getEpochSecond());
    }

    void verify(String header, byte[] rawBody, long nowEpochSeconds) {
        if (header == null || header.isBlank()) {
            throw ApiException.unauthorized("MISSING_SIGNATURE", "The X-Signature header is required");
        }

        String tRaw = null;
        List<String> candidates = new ArrayList<>();
        for (String part : header.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (name.equals("t")) {
                tRaw = value;
            } else if (name.equals("v1")) {
                candidates.add(value);
            }
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(tRaw == null ? "" : tRaw);
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Malformed X-Signature header");
        }
        if (candidates.isEmpty()) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Malformed X-Signature header");
        }

        byte[] expected = hmac(tRaw, rawBody);
        boolean matches = false;
        for (String candidate : candidates) {
            try {
                byte[] given = HexFormat.of().parseHex(candidate);
                matches |= MessageDigest.isEqual(expected, given); // no early exit
            } catch (IllegalArgumentException ignored) {
                // not valid hex: cannot match
            }
        }
        if (!matches) {
            throw ApiException.unauthorized("INVALID_SIGNATURE", "Signature does not match");
        }
        if (Math.abs(nowEpochSeconds - timestamp) > toleranceSeconds) {
            throw ApiException.unauthorized("STALE_TIMESTAMP", "Webhook timestamp is outside the allowed window");
        }
    }

    private byte[] hmac(String t, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(t.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(body);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC not available", e);
        }
    }
}
