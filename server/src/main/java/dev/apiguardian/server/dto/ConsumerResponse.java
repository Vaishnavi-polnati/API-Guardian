package dev.apiguardian.server.dto;

import dev.apiguardian.server.entity.Consumer;
import dev.apiguardian.server.entity.RegisteredUsage;
import java.time.Instant;
import java.util.List;

public record ConsumerResponse(long id, long projectId, String name, String ownerEmail, String description,
                               Instant createdAt, List<UsageResponse> usages) {

    public static ConsumerResponse of(Consumer c, List<RegisteredUsage> usages) {
        return new ConsumerResponse(c.getId(), c.getProjectId(), c.getName(), c.getOwnerEmail(), c.getDescription(),
                c.getCreatedAt(), usages.stream().map(UsageResponse::of).toList());
    }
}
