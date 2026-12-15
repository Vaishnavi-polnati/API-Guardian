package dev.apiguardian.core.rules;

import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.change.Severity;
import java.util.Set;

/**
 * A format change depends on whether the value range widens. Widening (int32 to int64) is safe for what a
 * server accepts but risky for what clients read; narrowing or unknown changes are breaking.
 */
public final class FormatChangedRule implements Rule {
    private static final Set<String> WIDENING = Set.of("int32>int64", "float>double");
    private final DefaultRule defaults = new DefaultRule();

    @Override
    public boolean appliesTo(RawChange c) {
        return c.type() == ChangeType.FORMAT_CHANGED;
    }

    @Override
    public Severity classify(RawChange c) {
        boolean widening = c.newValue() == null || WIDENING.contains(c.oldValue() + ">" + c.newValue());
        if (!widening) {
            return Severity.BREAKING;
        }
        return c.direction() == Direction.REQUEST ? Severity.SAFE : Severity.RISKY;
    }

    @Override
    public String explain(RawChange c) {
        return defaults.explain(c);
    }
}
