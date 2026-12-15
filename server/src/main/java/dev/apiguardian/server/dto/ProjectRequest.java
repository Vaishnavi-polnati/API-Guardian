package dev.apiguardian.server.dto;

import dev.apiguardian.core.FailOn;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Create and full replace: an omitted optional field means its default. */
public record ProjectRequest(
        @NotBlank @Size(max = 120) @Pattern(regexp = Text.NO_NUL, message = Text.NUL_MESSAGE) String name,
        @Size(max = 200) @Pattern(regexp = "(?!\\.{1,2}/)[\\w.-]+/(?!\\.{1,2}$)[\\w.-]+", message = "must look like owner/repo")
        String repoFullName,
        @NotBlank @Size(max = 300) @Pattern(regexp = Text.NO_NUL, message = Text.NUL_MESSAGE) String specPath,
        @NotBlank @Size(max = 100) @Pattern(regexp = Text.NO_NUL, message = Text.NUL_MESSAGE) String defaultBranch,
        FailOn failOn) {

    public ProjectRequest {
        specPath = specPath == null ? "openapi.yaml" : specPath;
        defaultBranch = defaultBranch == null ? "main" : defaultBranch;
        failOn = failOn == null ? FailOn.BREAKING : failOn;
    }
}
