package dev.apiguardian.server.security;

/** Who sent the request; projectId is null for the admin. */
public record Caller(boolean admin, Long projectId) {
}
