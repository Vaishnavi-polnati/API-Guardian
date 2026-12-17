package dev.apiguardian.server.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.apiguardian.core.AnalysisResult.Summary;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import dev.apiguardian.server.entity.AnalysisRun;
import java.time.Instant;
import java.util.List;

/** One run; {@code changes} is left out of the history list. */
public record AnalysisResponse(Long runId, AnalysisRun.Status status, Boolean passed, Bump suggestedBump,
                               String suggestedVersion, Integer prNumber, Instant createdAt, Summary summary,
                               List<String> warnings, Long baseSpecId, Long headSpecId,
                               @JsonInclude(JsonInclude.Include.NON_NULL) List<Change> changes) {

    public static AnalysisResponse of(AnalysisRun run, List<Change> changes) {
        return new AnalysisResponse(run.getId(), run.getStatus(), run.getPassed(), run.getSuggestedBump(),
                run.getSuggestedVersion(), run.getPrNumber(), run.getCreatedAt(), summaryOf(run), run.warningList(),
                run.getBaseVersionId(), run.getHeadVersionId(), changes);
    }

    public static Summary summaryOf(AnalysisRun run) {
        return new Summary(run.getBreakingCount(), run.getRiskyCount(), run.getSafeCount());
    }
}
