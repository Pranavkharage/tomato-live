package com.tomato.live.auth;

import java.util.UUID;

/** The authenticated caller, rebuilt from the JWT on every request (no DB hit). */
public record AuthUser(UUID id, Role role) {
}
