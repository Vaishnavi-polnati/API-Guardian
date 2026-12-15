package dev.apiguardian.core.report;

import static org.assertj.core.api.Assertions.assertThat;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.AnalysisResult.Summary;
import dev.apiguardian.core.FailOn;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class ImpactReportTest {

    private static final RenderOptions OPTIONS = RenderOptions.defaults();

    @Test
    void markdownHasTheImpactSectionWithOwnersAndIsCapped() {
        List<String> names = new ArrayList<>();
        Map<String, String> owners = new TreeMap<>();
        for (int i = 0; i < 60; i++) {
            String name = String.format("app-%02d", i);
            names.add(name);
            owners.put(name, name + "@example.com");
        }
        String md = new MarkdownRenderer().render(result(owners, names), OPTIONS);

        assertThat(md).contains("### 👥 Impact by consumer", "| Consumer | Changes | Owner |",
                "| `app-00` | 1 | `app-00@example.com` |", "| `app-49` | 1 | `app-49@example.com` |",
                "and 10 more");
        assertThat(md).doesNotContain("| `app-50` | 1 |");
    }

    @Test
    void markdownKeepsHostileNamesAndOwnersInert() {
        String md = new MarkdownRenderer().render(result(Map.of("a|b`c@x", "@everyone <b>[x](http://e)|`y`"),
                List.of("a|b`c@x")), OPTIONS);

        assertThat(md).contains("| `a\\|b'c@x` | 1 | `@everyone <b>[x](http://e)\\|'y'` |");
        // the affected-consumers column is a code span too, not just pipe-escaped text
        assertThat(md).contains("| `a\\|b'c@x` |\n");
        assertThat(md).doesNotContain("a|b`");
    }

    @Test
    void noImpactSectionWithoutConsumers() {
        assertThat(new MarkdownRenderer().render(result(Map.of(), List.of()), OPTIONS))
                .doesNotContain("Impact by consumer");
    }

    @Test
    void consoleNeutralisesControlAndBidiCharacters() {
        String console = new ConsoleRenderer().render(
                result(Map.of("bad\u001b[31m", "a@b\u202emoc.evil\u009b31m"), List.of("bad\u001b[31m")), OPTIONS);

        assertThat(console).doesNotContain("\u001b").doesNotContain("\u202e").doesNotContain("\u009b")
                .contains("bad?[31m -> 1 change  (owner: a@b?moc.evil?31m)");
    }

    private static final RenderOptions WITH_SAFE = new RenderOptions(false, true, false, "base", "head");

    @Test
    void reportsStayUnderTheGithubLimitForTheReviewersInputs() {
        for (String pipe : List.of("", "|")) { // with "|" every character doubles when escaped
            String name = pipe.isEmpty() ? "n".repeat(120) : "|".repeat(120);
            String owner = pipe.isEmpty() ? "o".repeat(200) : "|".repeat(200);
            AnalysisResult r = big(200, name, owner, 300, 40, 80, 0);

            String md = new MarkdownRenderer().render(r, WITH_SAFE);

            assertThat(md.length()).as("pipes: '%s'", pipe).isLessThan(65_536);
            assertThat(md).contains("Impact by consumer");
        }
    }

    @Test
    void extremeInputIsCutAtALineAndSaysSo() {
        AnalysisResult r = big(200, "n".repeat(120), "o".repeat(200), 3400, 300, 300, 1000);

        String md = new MarkdownRenderer().render(r, WITH_SAFE);

        assertThat(md.length()).isLessThan(65_536);
        assertThat(md).startsWith(MarkdownRenderer.MARKER).contains("report truncated").endsWith("full report._\n");
        assertThat(md.substring(0, md.indexOf("\n_… report truncated"))).endsWith("\n"); // cut at a line end
    }

    /** A safe-change path containing "</details>" must not make a cut inside the block look closed. */
    @Test
    void cutInsideTheSafeBlockWithAHostilePathStillClosesIt() {
        List<Change> changes = new ArrayList<>();
        // enough breaking rows to fill the budget up to the safe block's first rows
        for (int i = 0; i < 100; i++) {
            changes.add(new Change(ChangeType.PROPERTY_REMOVED, Severity.BREAKING, Direction.RESPONSE,
                    HttpMethod.GET, "/b" + "x".repeat(150), "200", "f" + i, null, null, "m".repeat(299), List.of()));
        }
        for (int i = 0; i < 50; i++) {
            changes.add(new Change(ChangeType.PROPERTY_ADDED_OPTIONAL, Severity.SAFE, Direction.RESPONSE,
                    HttpMethod.GET, "/s</details>" + "y".repeat(150), "200", "g" + i, null, null,
                    "z".repeat(300), List.of()));
        }
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            warnings.add("w".repeat(500));
        }
        // sized so that the cut falls among the safe rows
        AnalysisResult r = new AnalysisResult("1", "2", false, FailOn.BREAKING, Bump.MAJOR, "2.0.0",
                new Summary(100, 0, 50), warnings, Map.of(), changes);

        String md = new MarkdownRenderer().render(r, WITH_SAFE);

        assertThat(md.length()).isLessThan(65_536);
        int details = md.indexOf("<details>");
        assertThat(details).as("cut must land inside the safe block").isPositive();
        assertThat(md).endsWith("</details>\n\n_… report truncated. Run the CLI for the full report._\n");
    }

    @Test
    void aCutAffectedConsumersCellCountsTheRest() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            names.add(String.format("%02d", i) + "n".repeat(28)); // 30 characters each
        }

        String md = new MarkdownRenderer().render(result(Map.of(), names), OPTIONS);

        assertThat(md).contains(" | `00" + "n".repeat(28) + ", 01" + "n".repeat(28) + ", 02" + "n".repeat(28)
                + "` +7 more |");
        assertThat(new MarkdownRenderer().render(result(Map.of(), List.of("a", "b")), OPTIONS))
                .contains(" | `a, b` |");
    }

    @Test
    void smallReportsAreNotTruncated() {
        assertThat(new MarkdownRenderer().render(result(Map.of(), List.of("a")), OPTIONS))
                .doesNotContain("truncated");
    }

    @Test
    void clippingNeverSplitsASurrogatePair() {
        String name = "a".repeat(119) + "😀" + "tail";

        String md = new MarkdownRenderer().render(result(Map.of(), List.of(name)), OPTIONS);

        assertThat(md).contains("`" + "a".repeat(119) + "…`");
        for (int i = 0; i < md.length(); i++) {
            char c = md.charAt(i);
            boolean paired = Character.isHighSurrogate(c) ? Character.isLowSurrogate(md.charAt(i + 1))
                    : !Character.isLowSurrogate(c) || Character.isHighSurrogate(md.charAt(i - 1));
            assertThat(paired)
                    .as("char %d", i).isTrue();
        }
    }

    /** {@code each} breaking, risky and safe changes, all affecting every consumer. */
    private static AnalysisResult big(int consumers, String name, String owner, int each, int pathLength,
                                      int messageLength, int warnings) {
        List<String> names = new ArrayList<>();
        Map<String, String> owners = new TreeMap<>();
        for (int i = 0; i < consumers; i++) {
            String n = String.format("%03d", i) + name.substring(3);
            names.add(n);
            owners.put(n, owner);
        }
        List<Change> changes = new ArrayList<>();
        for (Severity severity : Severity.values()) {
            for (int i = 0; i < each; i++) {
                changes.add(new Change(ChangeType.PROPERTY_REMOVED, severity, Direction.RESPONSE, HttpMethod.GET,
                        "/" + "p".repeat(pathLength - 1), "200", "f" + i, null, null, "m".repeat(messageLength),
                        severity == Severity.SAFE ? List.of() : names));
            }
        }
        List<String> warn = new ArrayList<>();
        for (int i = 0; i < warnings; i++) {
            warn.add("w".repeat(400));
        }
        return new AnalysisResult("1", "2", false, FailOn.BREAKING, Bump.MAJOR, "2.0.0",
                new Summary(each, each, each), warn, owners, changes);
    }

    private static AnalysisResult result(Map<String, String> owners, List<String> consumers) {
        Change change = new Change(ChangeType.PROPERTY_REMOVED, Severity.BREAKING, Direction.RESPONSE,
                HttpMethod.GET, "/x", "200", "id", null, null, "removed id", consumers);
        return new AnalysisResult("1", "2", false, FailOn.BREAKING, Bump.MAJOR, "2.0.0", new Summary(1, 0, 0),
                List.of(), owners, List.of(change));
    }
}
