package dev.apiguardian.server.service;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.report.ConsoleRenderer;
import dev.apiguardian.core.report.JsonRenderer;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.core.report.RenderOptions;
import dev.apiguardian.server.dto.AnalysisResponse;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

@Service
public class ReportService {

    /** No color; safe changes shown, which only the console renderer makes optional. */
    private static final RenderOptions OPTIONS = new RenderOptions(false, true, false, "base", "head");

    public record Report(MediaType type, String body) {
    }

    private final AnalysisService analyses;
    private final ConsumerService consumers;

    public ReportService(AnalysisService analyses, ConsumerService consumers) {
        this.analyses = analyses;
        this.consumers = consumers;
    }

    public Report render(AnalysisRun run, String format) {
        List<Change> changes = analyses.changes(run.getId());
        // owners are looked up now, by the names stored with the run: a consumer deleted since shows without one
        Set<String> named = changes.stream().flatMap(c -> c.affectedConsumers().stream())
                .collect(Collectors.toSet());
        AnalysisResult result = new AnalysisResult(run.getBaseVersion(), run.getHeadVersion(), run.getPassed(),
                run.getFailOn(), run.getSuggestedBump(), run.getSuggestedVersion(), AnalysisResponse.summaryOf(run),
                run.warningList(), consumers.owners(run.getProjectId(), named), changes);
        return switch (format) {
            case "markdown" -> report("text", "markdown", new MarkdownRenderer().render(result, OPTIONS));
            case "json" -> report("application", "json", new JsonRenderer().render(result, OPTIONS));
            case "console" -> report("text", "plain", new ConsoleRenderer().render(result, OPTIONS));
            default -> throw ApiException.validation("format must be markdown, json or console");
        };
    }

    private static Report report(String type, String subtype, String body) {
        return new Report(new MediaType(type, subtype, StandardCharsets.UTF_8), body);
    }
}
