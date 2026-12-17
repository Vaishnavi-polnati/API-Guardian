package dev.apiguardian.server.controller;

import dev.apiguardian.server.dto.AnalysisRequest;
import dev.apiguardian.server.dto.AnalysisResponse;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.github.GitHubPublisher;
import dev.apiguardian.server.security.Access;
import dev.apiguardian.server.service.AnalysisService;
import dev.apiguardian.server.service.ProjectService;
import dev.apiguardian.server.service.ReportService;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class AnalysisController {

    private final AnalysisService analyses;
    private final ReportService reports;
    private final ProjectService projects;
    private final Access access;
    private final GitHubPublisher github;

    public AnalysisController(AnalysisService analyses, ReportService reports, ProjectService projects,
                              Access access, GitHubPublisher github) {
        this.github = github;
        this.analyses = analyses;
        this.reports = reports;
        this.projects = projects;
        this.access = access;
    }

    @PostMapping("/projects/{id}/analyses")
    public ResponseEntity<AnalysisResponse> analyze(@PathVariable long id,
                                                    @Valid @RequestBody AnalysisRequest request) {
        access.requireProject(id);
        Project project = projects.require(id);
        github.requirePostable(project, request);
        AnalysisRun run = analyses.analyze(project, request);
        AnalysisResponse response = analyses.response(run);
        if (request.postToGitHub()) {
            // not persisted: only this response carries it
            Optional<String> warning = github.post(project, run, request.prNumber());
            if (warning.isPresent()) {
                List<String> warnings = new ArrayList<>(response.warnings());
                warnings.add(warning.get());
                response = new AnalysisResponse(response.runId(), response.status(), response.passed(),
                        response.suggestedBump(), response.suggestedVersion(), response.prNumber(),
                        response.createdAt(), response.summary(), warnings, response.baseSpecId(),
                        response.headSpecId(), response.changes());
            }
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/projects/{id}/analyses")
    public List<AnalysisResponse> history(@PathVariable long id) {
        access.requireProject(id);
        projects.require(id);
        return analyses.history(id);
    }

    @GetMapping("/analyses/{runId}")
    public AnalysisResponse get(@PathVariable long runId) {
        AnalysisRun run = visible(runId); // one read: a project deleted meanwhile must not turn this into a 500
        return AnalysisResponse.of(run, analyses.changes(run.getId()));
    }

    @GetMapping("/analyses/{runId}/report")
    public ResponseEntity<String> report(@PathVariable long runId,
                                         @RequestParam(defaultValue = "markdown") String format) {
        ReportService.Report report = reports.render(visible(runId), format);
        return ResponseEntity.ok().contentType(report.type()).body(report.body());
    }

    // another project's run looks exactly like a missing one, so run ids cannot be probed
    private AnalysisRun visible(long runId) {
        return analyses.find(runId)
                .filter(run -> access.canSee(run.getProjectId()))
                .orElseThrow(() -> ApiException.notFound("Analysis " + runId + " does not exist"));
    }
}
