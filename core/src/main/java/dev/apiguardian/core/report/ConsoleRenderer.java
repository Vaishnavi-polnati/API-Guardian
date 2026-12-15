package dev.apiguardian.core.report;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Severity;
import java.util.List;
import java.util.Map;

public final class ConsoleRenderer {
    private static final String RED = "\u001B[31m";
    private static final String YELLOW = "\u001B[33m";
    private static final String GREEN = "\u001B[32m";
    private static final String BOLD = "\u001B[1m";
    private static final String RESET = "\u001B[0m";

    public String render(AnalysisResult r, RenderOptions o) {
        StringBuilder sb = new StringBuilder();
        sb.append(paint(o, BOLD, "API Guardian")).append(" - comparing ").append(o.baseLabel()).append(" -> ")
                .append(o.headLabel()).append('\n');
        sb.append("Suggested version bump: ").append(r.suggestedBump());
        if (r.suggestedVersion() != null) {
            sb.append(" (").append(r.baseVersion()).append(" -> ").append(r.suggestedVersion()).append(')');
        }
        sb.append('\n');
        r.warnings().forEach(w -> sb.append("warning: ").append(Reports.oneLine(w)).append('\n'));

        section(sb, o, r, Severity.BREAKING, RED, "✗");
        section(sb, o, r, Severity.RISKY, YELLOW, "!");
        if (o.includeSafe()) {
            section(sb, o, r, Severity.SAFE, GREEN, "✓");
        }
        Map<String, Integer> impact = Reports.impactByConsumer(r);
        if (!impact.isEmpty()) {
            sb.append("\nImpact by consumer\n");
            impact.forEach((name, n) -> {
                sb.append("  ").append(Reports.safe(name)).append(" -> ").append(n).append(n == 1 ? " change" : " changes");
                String owner = r.consumerOwners().get(name);
                sb.append(owner == null ? "" : "  (owner: " + Reports.safe(owner) + ")").append('\n');
            });
        }
        var s = r.summary();
        String counts = s.breaking() + " breaking, " + s.risky() + " risky, " + s.safe() + " safe";
        sb.append("\nResult: ").append(r.passed() ? paint(o, GREEN, "PASSED") : paint(o, RED, "FAILED"))
                .append(" (").append(counts).append(")\n");
        return sb.toString();
    }

    private void section(StringBuilder sb, RenderOptions o, AnalysisResult r, Severity sev, String color, String mark) {
        List<Change> list = Reports.visible(r, o, sev);
        if (list.isEmpty()) {
            return;
        }
        sb.append('\n').append(paint(o, color, sev + " (" + list.size() + ")")).append('\n');
        for (Change c : list) {
            sb.append("  ").append(paint(o, color, mark)).append(' ').append(Reports.endpoint(c)).append("  ")
                    .append(c.location() == null ? "" : c.location() + "  ")
                    .append(Reports.oneLine(c.message()).replace('`', '"')).append('\n');
            if (!c.affectedConsumers().isEmpty()) {
                sb.append("      affects: ").append(Reports.safe(String.join(", ", c.affectedConsumers()))).append('\n');
            }
        }
    }

    private static String paint(RenderOptions o, String code, String text) {
        return o.color() ? code + text + RESET : text;
    }
}
