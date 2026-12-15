package dev.apiguardian.core.change;

import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import java.util.List;

/** A classified change. {@code method} is null for path-level changes. */
public record Change(ChangeType type, Severity severity, Direction direction, HttpMethod method,
                     String path, String location, String fieldPath, String oldValue, String newValue,
                     String message, List<String> affectedConsumers) {

    public Change withConsumers(List<String> consumers) {
        return new Change(type, severity, direction, method, path, location, fieldPath, oldValue,
                newValue, message, consumers);
    }
}
