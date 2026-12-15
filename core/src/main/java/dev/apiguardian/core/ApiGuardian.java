package dev.apiguardian.core;

import dev.apiguardian.core.AnalysisResult.Summary;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.diff.DiffEngine;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.impact.ImpactAnalyzer;
import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.rules.RuleEngine;
import dev.apiguardian.core.semver.SemverSuggester;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The whole pipeline: diff, classify, impact, semver. No framework, no I/O. */
public final class ApiGuardian {
    private ApiGuardian() {}

    /** {@code failOnOverride} (e.g. from the CLI) beats the config, which beats the BREAKING default. */
    public static AnalysisResult analyze(ApiSpec base, ApiSpec head, GuardianConfig config,
                                         List<ConsumerUsage> usages, FailOn failOnOverride,
                                         List<String> parseWarnings) {
        List<RawChange> raw = new DiffEngine().diff(base, head).stream()
                .filter(c -> !config.isIgnoredPath(c.path()))
                .toList();
        List<Change> changes = new ImpactAnalyzer().analyze(new RuleEngine(config).classify(raw), usages);

        int breaking = 0;
        int risky = 0;
        int safe = 0;
        for (Change c : changes) {
            if (c.type() == ChangeType.DOC_CHANGED) {
                continue;
            }
            switch (c.severity()) {
                case BREAKING -> breaking++;
                case RISKY -> risky++;
                case SAFE -> safe++;
            }
        }
        FailOn failOn = failOnOverride != null ? failOnOverride
                : config.failOn() != null ? config.failOn() : FailOn.BREAKING;
        Bump bump = SemverSuggester.suggest(changes);

        List<String> warnings = new ArrayList<>(parseWarnings);
        String versionWarning = SemverSuggester.versionWarning(base.version(), head.version(), bump);
        if (versionWarning != null) {
            warnings.add(versionWarning);
        }
        Map<String, String> owners = new TreeMap<>();
        usages.stream().filter(u -> u.owner() != null).forEach(u -> owners.put(u.consumer(), u.owner()));

        return new AnalysisResult(base.version(), head.version(), failOn.passes(breaking, risky), failOn, bump,
                SemverSuggester.nextVersion(base.version(), bump), new Summary(breaking, risky, safe), warnings,
                owners, changes);
    }
}
