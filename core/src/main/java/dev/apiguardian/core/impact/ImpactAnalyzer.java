package dev.apiguardian.core.impact;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Annotates breaking and risky changes with the consumers they affect. */
public final class ImpactAnalyzer {

    /** One path's usages: all of them, the whole-endpoint ones, and the field ones sorted by normalised field. */
    private record Index(List<ConsumerUsage> all, List<ConsumerUsage> whole,
                         TreeMap<String, List<ConsumerUsage>> byField) {
    }

    public List<Change> analyze(List<Change> changes, List<ConsumerUsage> usages) {
        if (usages.isEmpty()) {
            return changes;
        }
        Map<String, Index> index = new HashMap<>();
        for (ConsumerUsage u : usages) {
            Index i = index.computeIfAbsent(u.path(), p -> new Index(new ArrayList<>(), new ArrayList<>(),
                    new TreeMap<>()));
            i.all().add(u);
            if (u.fieldPath() == null) {
                i.whole().add(u);
            } else {
                i.byField().computeIfAbsent(norm(u.fieldPath()), f -> new ArrayList<>()).add(u);
            }
        }
        // the answer depends only on path, method, direction and normalised field (all wide changes of a path and
        // method share one): many changes on one field are answered once
        Map<List<Object>, List<String>> answers = new HashMap<>();
        List<Change> out = new ArrayList<>();
        for (Change c : changes) {
            Index i = index.get(c.path());
            if (c.severity() == Severity.SAFE) {
                out.add(c);
            } else if (i == null) {
                out.add(c.withConsumers(List.of()));
            } else if (isWide(c)) {
                out.add(c.withConsumers(answers.computeIfAbsent(Arrays.asList(c.path(), c.method()),
                        k -> names(c, i.all().stream()))));
            } else {
                out.add(c.withConsumers(answers.computeIfAbsent(
                        Arrays.asList(c.path(), c.method(), c.direction(), norm(c.fieldPath())),
                        k -> names(c, candidates(c, i)))));
            }
        }
        return out;
    }

    /** Whole-endpoint usages plus the field usages equal to, an ancestor of or a descendant of the change's field. */
    private static java.util.stream.Stream<ConsumerUsage> candidates(Change c, Index i) {
        String f = norm(c.fieldPath());
        List<List<ConsumerUsage>> found = new ArrayList<>();
        found.add(i.whole());
        found.add(i.byField().get(f));
        for (int dot = f.indexOf('.'); dot >= 0; dot = f.indexOf('.', dot + 1)) {
            found.add(i.byField().get(f.substring(0, dot))); // ancestors
        }
        // '/' follows '.', so [f + ".", f + "/") is exactly the keys that start with f + "."
        i.byField().subMap(f + ".", f + "/").values().forEach(found::add);
        return found.stream().filter(l -> l != null).flatMap(List::stream);
    }

    private static List<String> names(Change c, java.util.stream.Stream<ConsumerUsage> candidates) {
        Set<String> names = new TreeSet<>();
        candidates.filter(u -> affects(c, u)).forEach(u -> names.add(u.consumer()));
        return List.copyOf(names);
    }

    private static boolean isWide(Change c) {
        return c.type().isEndpointWide() || c.fieldPath() == null || c.fieldPath().isEmpty();
    }

    /** The rule itself; the index above only narrows which usages are asked. */
    static boolean affects(Change c, ConsumerUsage u) {
        if (!u.path().equals(c.path()) || (c.method() != null && c.method() != u.method())) {
            return false;
        }
        if (isWide(c) || u.fieldPath() == null) {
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
