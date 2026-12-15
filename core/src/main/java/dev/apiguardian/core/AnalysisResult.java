package dev.apiguardian.core;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import java.util.List;
import java.util.Map;

/** Everything a renderer needs. Summary counts exclude documentation-only changes. */
public record AnalysisResult(String baseVersion, String headVersion, boolean passed, FailOn failOn, Bump suggestedBump,
                             String suggestedVersion, Summary summary, List<String> warnings,
                             Map<String, String> consumerOwners, List<Change> changes) {

    public record Summary(int breaking, int risky, int safe) {}
}
