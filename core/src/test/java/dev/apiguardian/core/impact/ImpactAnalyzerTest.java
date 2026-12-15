package dev.apiguardian.core.impact;

import static org.assertj.core.api.Assertions.assertThat;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ImpactAnalyzerTest {

    private static final HttpMethod[] METHODS = {HttpMethod.GET, HttpMethod.POST, null};
    private static final Direction[] DIRECTIONS = {Direction.REQUEST, Direction.RESPONSE, Direction.NONE};
    private static final String[] FIELDS = {null, "", "id", "user", "user.address", "user.address.city", "items[]",
            "items[].sku", "items.sku", "email", "emailVerified", "email.verified", "Email", "User.address", "user.",
            ".user", "a.b.c", "a.b", "a", "a[].b[].c"};

    /** The index must return exactly what a scan of every usage returns. */
    @Test
    void indexedResultEqualsFullScan() {
        for (long seed = 1; seed <= 5; seed++) {
            compare(new Random(seed));
        }
    }

    private static void compare(Random random) {
        List<ConsumerUsage> usages = usages(random, 300, 12);
        List<Change> changes = changes(random, 2000, 12);

        List<Change> out = new ImpactAnalyzer().analyze(changes, usages);

        for (int i = 0; i < changes.size(); i++) {
            Change c = changes.get(i);
            List<String> expected = c.severity() == Severity.SAFE ? c.affectedConsumers()
                    : new ArrayList<>(new TreeSet<>(usages.stream().filter(u -> ImpactAnalyzer.affects(c, u))
                            .map(ConsumerUsage::consumer).toList()));
            assertThat(out.get(i).affectedConsumers()).as("change %d", i).isEqualTo(expected);
        }
    }

    /**
     * The worst case for an index by path only: every usage and every change is on ONE endpoint. A scan of all
     * 5,000 usages per change (50 million checks) takes about 9 s; the field index answers each change in
     * microseconds.
     */
    @Test
    @Timeout(60)
    void oneEndpointWithFiveThousandUsagesAndTenThousandChanges() {
        List<ConsumerUsage> usages = new ArrayList<>();
        List<Change> changes = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            usages.add(new ConsumerUsage("c" + i % 50, null, HttpMethod.GET, "/users/{id}", Direction.RESPONSE,
                    "data.items[].field" + i));
        }
        for (int i = 0; i < 10000; i++) {
            changes.add(new Change(ChangeType.PROPERTY_REMOVED, Severity.BREAKING, Direction.RESPONSE,
                    HttpMethod.GET, "/users/{id}", "200", "data.items[].field" + i % 5000, null, null, "m",
                    List.of()));
        }

        long start = System.nanoTime();
        List<Change> out = new ImpactAnalyzer().analyze(changes, usages);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(out.get(7).affectedConsumers()).containsExactly("c7");
        assertThat(out.get(5007).affectedConsumers()).containsExactly("c7");
    }

    /** A change without a method (path-level) and one for POST on the same path must not share a cached answer. */
    @Test
    void cachedAnswersAreNotSharedBetweenMethods() {
        List<ConsumerUsage> usages = List.of(
                new ConsumerUsage("a", null, HttpMethod.GET, "/x", null, null),
                new ConsumerUsage("b", null, HttpMethod.POST, "/x", null, null));
        Change anyMethod = new Change(ChangeType.PATH_REMOVED, Severity.BREAKING, Direction.NONE, null, "/x", "l",
                null, null, null, "m", List.of());
        Change post = new Change(ChangeType.OPERATION_REMOVED, Severity.BREAKING, Direction.NONE, HttpMethod.POST,
                "/x", "l", null, null, null, "m", List.of());

        List<Change> out = new ImpactAnalyzer().analyze(List.of(anyMethod, post), usages);

        assertThat(out.get(0).affectedConsumers()).containsExactly("a", "b");
        assertThat(out.get(1).affectedConsumers()).containsExactly("b");
    }

    /** Many changes on one short field with thousands of descendant usages: answered once, not per change. */
    @Test
    @Timeout(60)
    void manyChangesOnOneFieldWithManyDescendantUsages() {
        List<ConsumerUsage> usages = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            usages.add(new ConsumerUsage("c" + i % 50, null, HttpMethod.GET, "/x", Direction.RESPONSE, "a.b" + i));
        }
        List<Change> changes = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            changes.add(new Change(ChangeType.PROPERTY_REMOVED, Severity.BREAKING, Direction.RESPONSE,
                    HttpMethod.GET, "/x", "200", "a", null, null, "m" + i, List.of()));
        }

        long start = System.nanoTime();
        List<Change> out = new ImpactAnalyzer().analyze(changes, usages);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(out.get(1999).affectedConsumers()).hasSize(50);
    }

    private static List<ConsumerUsage> usages(Random r, int n, int paths) {
        List<ConsumerUsage> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            HttpMethod method = r.nextBoolean() ? HttpMethod.GET : HttpMethod.POST;
            Direction direction = r.nextInt(3) == 0 ? null : DIRECTIONS[r.nextInt(2)];
            String field = FIELDS[r.nextInt(FIELDS.length)];
            out.add(new ConsumerUsage("c" + r.nextInt(40), null, method, "/p" + r.nextInt(paths), direction,
                    field));
        }
        return out;
    }

    private static List<Change> changes(Random r, int n, int paths) {
        ChangeType[] types = ChangeType.values();
        List<Change> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Severity severity = Severity.values()[r.nextInt(Severity.values().length)];
            out.add(new Change(types[r.nextInt(types.length)], severity, DIRECTIONS[r.nextInt(3)],
                    METHODS[r.nextInt(3)], "/p" + r.nextInt(paths), "loc", FIELDS[r.nextInt(FIELDS.length)], null,
                    null, "m", List.of()));
        }
        return out;
    }
}
