package com.tomato.live.payment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tomato.live.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class SignatureVerifierTest {

    private static final String SECRET = "whsec_aiopen_r2_test";
    private static final long NOW = 1_800_000_000L;
    private static final byte[] BODY =
            "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"x\",\"amount\":10}}"
                    .getBytes(StandardCharsets.UTF_8);

    private final SignatureVerifier verifier = new SignatureVerifier(SECRET, 300);

    private static String sign(String secret, long t, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
        mac.update(body);
        return HexFormat.of().formatHex(mac.doFinal());
    }

    private static String header(long t, String sig) {
        return "t=" + t + ",v1=" + sig;
    }

    @Test
    void validSignatureIsAccepted() throws Exception {
        String h = header(NOW, sign(SECRET, NOW, BODY));
        assertDoesNotThrow(() -> verifier.verify(h, BODY, NOW));
    }

    @Test
    void signatureMadeWithWrongSecretIsRejected() throws Exception {
        String h = header(NOW, sign("some-other-secret", NOW, BODY));
        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(h, BODY, NOW));
        assertEquals("INVALID_SIGNATURE", ex.getCode());
    }

    @Test
    void tamperedBodyIsRejected() throws Exception {
        String h = header(NOW, sign(SECRET, NOW, BODY));
        byte[] tampered = new String(BODY, StandardCharsets.UTF_8).replace("10", "99").getBytes(StandardCharsets.UTF_8);
        assertThrows(ApiException.class, () -> verifier.verify(h, tampered, NOW));
    }

    @Test
    void oldButCorrectlySignedRequestIsRejectedAsReplay() throws Exception {
        long old = NOW - 3600;
        String h = header(old, sign(SECRET, old, BODY));
        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(h, BODY, NOW));
        assertEquals("STALE_TIMESTAMP", ex.getCode());
    }

    @Test
    void missingOrMalformedHeaderIsRejected() {
        assertThrows(ApiException.class, () -> verifier.verify(null, BODY, NOW));
        assertThrows(ApiException.class, () -> verifier.verify("garbage", BODY, NOW));
        assertThrows(ApiException.class, () -> verifier.verify("t=abc,v1=00", BODY, NOW));
        assertThrows(ApiException.class, () -> verifier.verify("t=" + NOW + ",v1=not-hex", BODY, NOW));
    }
}
