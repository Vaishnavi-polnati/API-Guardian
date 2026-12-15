package dev.apiguardian.server.dto;

import jakarta.validation.constraints.Positive;

/** Each side is given as content or as the id of a stored spec; the service checks the rest. */
public record AnalysisRequest(String baseSpec, Long baseSpecId, String headSpec, Long headSpecId,
                              @Positive Integer prNumber, String headSha, String branch, boolean postToGitHub) {

    // Spring MVC logs request bodies with toString() at DEBUG; spec content is never logged
    @Override
    public String toString() {
        return "AnalysisRequest[baseSpecId=" + baseSpecId + ", headSpecId=" + headSpecId + ", prNumber=" + prNumber
                + "]";
    }
}
