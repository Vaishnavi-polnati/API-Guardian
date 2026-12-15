package dev.apiguardian.core.change;

import dev.apiguardian.core.model.ApiSpec.HttpMethod;

/** A neutral fact from the differ: what changed, not how bad it is. */
public record RawChange(ChangeType type, Direction direction, HttpMethod method, String path,
                        String location, String fieldPath, String oldValue, String newValue,
                        String subject) {}
