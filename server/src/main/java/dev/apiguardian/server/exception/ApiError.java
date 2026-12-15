package dev.apiguardian.server.exception;

import java.time.Instant;

/** The body of every error response. */
public record ApiError(Instant timestamp, int status, String error, String message, String path) {

    public static ApiError of(int status, String error, String message, String path) {
        return new ApiError(Instant.now(), status, error, message, path);
    }

    /** Code for errors raised by the framework or the container rather than by us. */
    static String codeFor(int status) {
        if (status >= 500) {
            return "INTERNAL_ERROR";
        }
        return switch (status) {
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 413 -> "PAYLOAD_TOO_LARGE";
            case 429 -> "RATE_LIMITED";
            default -> "VALIDATION_ERROR";
        };
    }
}
