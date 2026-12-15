package dev.apiguardian.core.impact;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Annotates breaking and risky changes with the consumers they affect. */
public final class ImpactAnalyzer {

    public List<Change> analyze(List<Change> changes, List<ConsumerUsage> usages) {
        if (usages.isEmpty()) {
            return changes;
        }
        List<Change> out = new ArrayList<>();
        for (Change c : changes) {
            if (c.severity() == Severity.SAFE) {
                out.add(c);
                continue;
            }
            Set<String> names = new TreeSet<>();
            usages.stream().filter(u -> affects(c, u)).forEach(u -> names.add(u.consumer()));
            out.add(c.withConsumers(new ArrayList<>(names)));
        }
        return out;
    }

    static boolean affects(Change c, ConsumerUsage u) {
        if (!u.path().equals(c.path()) || (c.method() != null && c.method() != u.method())) {
            return false;
        }
        boolean wide = c.type().isEndpointWide() || c.fieldPath() == null || c.fieldPath().isEmpty();
        if (wide || u.fieldPath() == null) {
            return true; // endpoint-wide change, or consumer registered the whole endpoint
        }
        if (u.direction() != null && c.direction() != Direction.NONE && u.direction() != c.direction()) {
            return false;
        }
        return related(norm(c.fieldPath()), norm(u.fieldPath()));
    }

    /** Equal, or one is an ancestor of the other ("user" and "user.address.city"). */
    private static boolean related(String a, String b) {
        return a.equals(b) || a.startsWith(b + ".") || b.startsWith(a + ".");
    }

    private static String norm(String fieldPath) {
        return fieldPath.replace("[]", "");
    }
}
