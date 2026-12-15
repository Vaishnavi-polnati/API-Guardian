package dev.apiguardian.core.rules;

import dev.apiguardian.core.GuardianConfig;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.change.Severity;
import java.util.ArrayList;
import java.util.List;

/** Turns neutral facts into classified changes: first matching rule wins, then config overrides apply. */
public final class RuleEngine {
    private final List<Rule> rules = List.of(new FormatChangedRule(), new DefaultRule());
    private final GuardianConfig config;

    public RuleEngine(GuardianConfig config) {
        this.config = config;
    }

    public List<Change> classify(List<RawChange> raw) {
        List<Change> out = new ArrayList<>();
        for (RawChange c : raw) {
            if (config.ignoredTypes().contains(c.type())) {
                continue;
            }
            Rule rule = rules.stream().filter(r -> r.appliesTo(c)).findFirst().orElseThrow();
            Severity severity = config.severityOverrides().getOrDefault(c.type(), rule.classify(c));
            out.add(new Change(c.type(), severity, c.direction(), c.method(), c.path(), c.location(),
                    c.fieldPath(), c.oldValue(), c.newValue(), rule.explain(c), List.of()));
        }
        return out;
    }
}
