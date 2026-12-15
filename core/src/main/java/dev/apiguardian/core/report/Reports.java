package dev.apiguardian.core.report;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Severity;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Shared helpers for the renderers. */
final class Reports {
    private Reports() {}

    static List<Change> visible(AnalysisResult r, RenderOptions o, Severity severity) {
        return r.changes().stream()
                .filter(c -> c.severity() == severity)
                .filter(c -> o.includeDocs() || c.type() != ChangeType.DOC_CHANGED)
                .toList();
    }

    /** "GET /users/{id}" or just the path for path-level changes. */
    static String endpoint(Change c) {
        return c.method() == null ? String.valueOf(c.path()) : c.method() + " " + c.path();
    }

    /** Breaking and risky changes counted per affected consumer. */
    static Map<String, Integer> impactByConsumer(AnalysisResult r) {
        Map<String, Integer> counts = new TreeMap<>();
        r.changes().stream().filter(c -> c.severity() != Severity.SAFE)
                .forEach(c -> c.affectedConsumers().forEach(n -> counts.merge(n, 1, Integer::sum)));
        return counts;
    }

    /** Keeps one-line output safe: no newlines, and table pipes escaped. */
    static String oneLine(String s) {
        return s.replace("\r", " ").replace("\n", " ");
    }

    /** A name or address from outside: control (terminal escapes), bidi/invisible and line separator characters become ?. */
    static String safe(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            int type = Character.getType(cp);
            boolean bad = type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            sb.appendCodePoint(bad ? '?' : cp);
        });
        return sb.toString();
    }

    static String cell(String s) {
        return oneLine(s).replace("|", "\\|");
    }
}
