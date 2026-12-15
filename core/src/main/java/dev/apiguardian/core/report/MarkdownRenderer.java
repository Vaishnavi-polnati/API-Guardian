package dev.apiguardian.core.report;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Severity;
import java.util.List;

/** PR-comment markdown. Starts with a hidden marker so a re-run can update the same comment. */
public final class MarkdownRenderer {
    public static final String MARKER = "<!-- api-guardian -->";
    private static final int MAX_ROWS = 50;

    public String render(AnalysisResult r, RenderOptions o) {
        var s = r.summary();
        StringBuilder sb = new StringBuilder(MARKER).append("\n## 🛡️ API Guardian Report\n\n");
        sb.append("**Result:** ").append(r.passed() ? "✅ Passed" : "❌ Failed").append(" — ")
                .append(s.breaking()).append(" breaking, ").append(s.risky()).append(" risky, ")
                .append(s.safe()).append(" safe  \n");
        sb.append("**Suggested version bump:** ").append(r.suggestedBump());
        if (r.suggestedVersion() != null) {
            sb.append(" (").append(Reports.oneLine(String.valueOf(r.baseVersion()))).append(" → ")
                    .append(r.suggestedVersion()).append(')');
        }
        sb.append("\n\n| Severity | Count |\n|---|---|\n");
        sb.append("| 🔴 Breaking | ").append(s.breaking()).append(" |\n");
        sb.append("| 🟡 Risky | ").append(s.risky()).append(" |\n");
        sb.append("| 🟢 Safe | ").append(s.safe()).append(" |\n");
        r.warnings().forEach(w -> sb.append("\n> ⚠️ ").append(Reports.oneLine(w)).append('\n'));

        table(sb, "🔴 Breaking changes", Reports.visible(r, o, Severity.BREAKING));
        table(sb, "🟡 Risky changes", Reports.visible(r, o, Severity.RISKY));

        List<Change> safe = Reports.visible(r, o, Severity.SAFE);
        if (!safe.isEmpty()) {
            sb.append("\n<details><summary>🟢 Safe changes (").append(safe.size()).append(")</summary>\n\n");
            safe.subList(0, Math.min(safe.size(), MAX_ROWS)).forEach(c -> sb.append("- `")
                    .append(code(Reports.endpoint(c))).append("`: ").append(clip(Reports.oneLine(c.message())))
                    .append('\n'));
            more(sb, safe.size());
            sb.append("</details>\n");
        }
        if (s.breaking() > 0) {
            sb.append("\n**How to fix:** keep the old fields and mark them `deprecated: true`, ")
                    .append("or publish a new API version.\n");
        }
        return sb.toString();
    }

    private void table(StringBuilder sb, String title, List<Change> list) {
        if (list.isEmpty()) {
            return;
        }
        sb.append("\n### ").append(title).append("\n| Endpoint | Change | Affected consumers |\n|---|---|---|\n");
        for (Change c : list.subList(0, Math.min(list.size(), MAX_ROWS))) {
            sb.append("| `").append(code(Reports.endpoint(c))).append("` | ").append(clip(Reports.cell(c.message())))
                    .append(" | ").append(clip(Reports.cell(String.join(", ", c.affectedConsumers())))).append(" |\n");
        }
        more(sb, list.size());
    }

    /** GitHub rejects comments over 65,536 characters, so long lists are cut. */
    private static void more(StringBuilder sb, int total) {
        if (total > MAX_ROWS) {
            sb.append("\n_… and ").append(total - MAX_ROWS).append(" more. Run the CLI for the full report._\n");
        }
    }

    private static String clip(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300) + "…";
    }

    /** Spec values go into code spans; backticks inside would end the span, so they are swapped out. */
    private static String code(String s) {
        return Reports.cell(s).replace('`', '\'');
    }
}
