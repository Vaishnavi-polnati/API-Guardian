package dev.apiguardian.core.report;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Severity;
import java.util.List;
import java.util.Map;

/** PR-comment markdown. Starts with a hidden marker so a re-run can update the same comment. */
public final class MarkdownRenderer {
    public static final String MARKER = "<!-- api-guardian -->";
    private static final int MAX_ROWS = 50;
    /** GitHub rejects comments over 65,536 characters; whatever the input, the output stays below this. */
    private static final int BUDGET = 60_000;
    private static final String TRUNCATED = "\n_… report truncated. Run the CLI for the full report._\n";

    public String render(AnalysisResult r, RenderOptions o) {
        var s = r.summary();
        StringBuilder sb = new StringBuilder(MARKER).append("\n## 🛡️ API Guardian Report\n\n");
        sb.append("**Result:** ").append(r.passed() ? "✅ Passed" : "❌ Failed").append(" — ")
                .append(s.breaking()).append(" breaking, ").append(s.risky()).append(" risky, ")
                .append(s.safe()).append(" safe  \n");
        sb.append("**Suggested version bump:** ").append(r.suggestedBump());
        if (r.suggestedVersion() != null) {
            sb.append(" (").append(clip(Reports.oneLine(String.valueOf(r.baseVersion())), 100)).append(" → ")
                    .append(clip(Reports.oneLine(r.suggestedVersion()), 100)).append(')');
        }
        sb.append("\n\n| Severity | Count |\n|---|---|\n");
        sb.append("| 🔴 Breaking | ").append(s.breaking()).append(" |\n");
        sb.append("| 🟡 Risky | ").append(s.risky()).append(" |\n");
        sb.append("| 🟢 Safe | ").append(s.safe()).append(" |\n");
        impact(sb, r);
        r.warnings().forEach(w -> sb.append("\n> ⚠️ ").append(clip(Reports.oneLine(w), 500)).append('\n'));

        table(sb, "🔴 Breaking changes", Reports.visible(r, o, Severity.BREAKING));
        table(sb, "🟡 Risky changes", Reports.visible(r, o, Severity.RISKY));

        List<Change> safe = Reports.visible(r, o, Severity.SAFE);
        int opened = -1; // where the details block starts and ends, so a cut can tell whether it is open
        int closed = -1;
        if (!safe.isEmpty()) {
            opened = sb.length();
            sb.append("\n<details><summary>🟢 Safe changes (").append(safe.size()).append(")</summary>\n\n");
            safe.subList(0, Math.min(safe.size(), MAX_ROWS)).forEach(c -> sb.append("- `")
                    .append(clip(code(Reports.endpoint(c)), 200)).append("`: ").append(clip(Reports.oneLine(c.message())))
                    .append('\n'));
            more(sb, safe.size());
            closed = sb.length();
            sb.append("</details>\n");
        }
        if (s.breaking() > 0) {
            sb.append("\n**How to fix:** keep the old fields and mark them `deprecated: true`, ")
                    .append("or publish a new API version.\n");
        }
        return guard(sb.toString(), opened, closed);
    }

    /** Cuts at the last complete line that fits and says so; every line is bounded, so a line always exists. */
    private static String guard(String md, int opened, int closed) {
        if (md.length() <= BUDGET) {
            return md;
        }
        int end = md.lastIndexOf('\n', BUDGET) + 1;
        // positions, not a search of the text: spec content may contain "</details>"
        boolean open = opened >= 0 && opened < end && (closed < 0 || closed >= end);
        return md.substring(0, end) + (open ? "</details>\n" : "") + TRUNCATED;
    }

    /** Names and owners come from the registry or a consumers file: code spans keep pipes, @mentions and links inert. */
    private static void impact(StringBuilder sb, AnalysisResult r) {
        Map<String, Integer> impact = Reports.impactByConsumer(r);
        if (impact.isEmpty()) {
            return;
        }
        sb.append("\n### 👥 Impact by consumer\n| Consumer | Changes | Owner |\n|---|---|---|\n");
        impact.entrySet().stream().limit(MAX_ROWS).forEach(e -> {
            String owner = r.consumerOwners().get(e.getKey());
            sb.append("| `").append(clip(code(e.getKey()), 120)).append("` | ").append(e.getValue()).append(" | ")
                    .append(owner == null ? "" : "`" + clip(code(owner), 200) + "`").append(" |\n");
        });
        more(sb, impact.size());
    }

    private void table(StringBuilder sb, String title, List<Change> list) {
        if (list.isEmpty()) {
            return;
        }
        sb.append("\n### ").append(title).append("\n| Endpoint | Change | Affected consumers |\n|---|---|---|\n");
        for (Change c : list.subList(0, Math.min(list.size(), MAX_ROWS))) {
            sb.append("| `").append(clip(code(Reports.endpoint(c)), 200)).append("` | ").append(clip(Reports.cell(c.message())))
                    .append(" | ").append(consumers(c)).append(" |\n");
        }
        more(sb, list.size());
    }

    /** GitHub rejects comments over 65,536 characters, so long lists are cut. */
    private static void more(StringBuilder sb, int total) {
        if (total > MAX_ROWS) {
            sb.append("\n_… and ").append(total - MAX_ROWS).append(" more. Run the CLI for the full report._\n");
        }
    }

    /** At most 100 characters of names; when more consumers follow, their number says so. */
    private static String consumers(Change c) {
        List<String> names = c.affectedConsumers();
        if (names.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (String name : names) {
            String escaped = code(name);
            if (shown > 0 && sb.length() + 2 + escaped.length() > 100) {
                break;
            }
            sb.append(shown == 0 ? "" : ", ").append(shown == 0 ? clip(escaped, 100) : escaped);
            shown++;
        }
        String cell = "`" + sb + "`";
        return shown < names.size() ? cell + " +" + (names.size() - shown) + " more" : cell;
    }

    private static String clip(String s) {
        return clip(s, 300);
    }

    private static String clip(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        // never split a surrogate pair
        return s.substring(0, Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max) + "…";
    }

    /** Spec values go into code spans; backticks inside would end the span, so they are swapped out. */
    private static String code(String s) {
        return Reports.cell(s).replace('`', '\'');
    }
}
