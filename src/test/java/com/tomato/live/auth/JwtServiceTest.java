package com.tomato.live.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.jsonwebtoken.JwtException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String SECRET = "0123456789-0123456789-0123456789-abcd";

    @Test
    void issuedTokenParsesBackToSameUserAndRole() {
        JwtService jwt = new JwtService(SECRET, 60);
        UUID id = UUID.randomUUID();

        AuthUser user = jwt.parse(jwt.issue(id, Role.RIDER));

        assertEquals(id, user.id());
        assertEquals(Role.RIDER, user.role());
    }

    @Test
    void tamperedTokenIsRejected() {
        JwtService jwt = new JwtService(SECRET, 60);
        String token = jwt.issue(UUID.randomUUID(), Role.ADMIN);

        assertThrows(JwtException.class, () -> jwt.parse(token + "x"));
    }

    @Test
    void expiredTokenIsRejected() {
        JwtService jwt = new JwtService(SECRET, 60);
        String token = jwt.issue(UUID.randomUUID(), Role.CUSTOMER, Duration.ofSeconds(-5));

        assertThrows(JwtException.class, () -> jwt.parse(token));
    }

    @Test
    void shortSecretIsRefused() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", 60));
    }
}
