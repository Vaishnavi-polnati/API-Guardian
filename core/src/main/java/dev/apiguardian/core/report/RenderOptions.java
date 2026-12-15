package dev.apiguardian.core.report;

/** Presentation switches shared by all renderers. Labels are shown in headers (usually file names). */
public record RenderOptions(boolean color, boolean includeSafe, boolean includeDocs, String baseLabel,
                            String headLabel) {
    public static RenderOptions defaults() {
        return new RenderOptions(false, false, false, "base", "head");
    }
}
