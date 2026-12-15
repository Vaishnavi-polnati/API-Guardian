package dev.apiguardian.server.dto;

import java.time.Instant;

/** The only time the key itself leaves the server. */
public record ApiKeyResponse(Long id, String key, String label, Instant createdAt) {

    // Spring MVC logs response bodies with toString() at DEBUG
    @Override
    public String toString() {
        return "ApiKeyResponse[id=" + id + ", key=<redacted>, label=" + label + ", createdAt=" + createdAt + "]";
    }
}
