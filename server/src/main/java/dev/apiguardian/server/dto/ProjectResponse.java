package dev.apiguardian.server.dto;

import dev.apiguardian.core.FailOn;
import dev.apiguardian.server.entity.Project;
import java.time.Instant;

public record ProjectResponse(Long id, String name, String repoFullName, String specPath, String defaultBranch,
                              FailOn failOn, Instant createdAt) {

    public static ProjectResponse of(Project project) {
        return new ProjectResponse(project.getId(), project.getName(), project.getRepoFullName(),
                project.getSpecPath(), project.getDefaultBranch(), project.getFailOn(), project.getCreatedAt());
    }
}
