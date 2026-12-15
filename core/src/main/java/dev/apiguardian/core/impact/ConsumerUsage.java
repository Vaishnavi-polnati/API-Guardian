package dev.apiguardian.core.impact;

import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;

/**
 * One fact: a consumer uses an endpoint. {@code direction} null means both; {@code fieldPath} null means the
 * whole endpoint (the consumer is hit by any change on it).
 */
public record ConsumerUsage(String consumer, String owner, HttpMethod method, String path, Direction direction,
                            String fieldPath) {}
