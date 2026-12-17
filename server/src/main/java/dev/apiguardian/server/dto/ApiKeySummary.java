package dev.apiguardian.server.dto;

import java.time.Instant;

/** A key as listed: never the key or its hash. */
public record ApiKeySummary(Long id, String label, Instant createdAt, boolean revoked) {
}
