package dev.apiguardian.server.dto;

import dev.apiguardian.server.entity.SpecVersion;
import java.time.Instant;

/** A spec version without its content; also the projection that keeps the history query from loading it. */
public record SpecSummary(Long id, String versionLabel, String specHash, String branch, String gitSha,
                          Instant createdAt) {

    public static SpecSummary of(SpecVersion version) {
        return new SpecSummary(version.getId(), version.getVersionLabel(), version.getSpecHash(), version.getBranch(),
                version.getGitSha(), version.getCreatedAt());
    }
}
