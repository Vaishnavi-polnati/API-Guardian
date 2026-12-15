package dev.apiguardian.core.rules;

import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.change.Severity;

/** Decides how bad one kind of difference is, and explains it. The first matching rule wins. */
public interface Rule {
    boolean appliesTo(RawChange change);

    Severity classify(RawChange change);

    String explain(RawChange change);
}
