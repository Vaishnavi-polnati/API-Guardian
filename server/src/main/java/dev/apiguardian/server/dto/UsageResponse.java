package dev.apiguardian.server.dto;

import dev.apiguardian.server.entity.RegisteredUsage;

public record UsageResponse(long id, String method, String path, String direction, String fieldPath) {

    public static UsageResponse of(RegisteredUsage u) {
        return new UsageResponse(u.getId(), u.getHttpMethod(), u.getPath(), u.getDirection(), u.getFieldPath());
    }
}
