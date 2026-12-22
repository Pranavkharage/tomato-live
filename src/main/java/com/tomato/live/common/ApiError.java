package com.tomato.live.common;

import java.time.Instant;
import java.util.List;

/** The ONE error shape returned by every endpoint (validation, auth, not found, conflicts, 500s). */
public record ApiError(
        Instant timestamp,
        int status,
        String error,
        String code,
        String message,
        String path,
        List<FieldIssue> details) {

    public record FieldIssue(String field, String message) {
    }
}
