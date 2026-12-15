package dev.apiguardian.server.controller;

import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.server.dto.SpecRequest;
import dev.apiguardian.server.dto.SpecResponse;
import dev.apiguardian.server.dto.SpecSummary;
import dev.apiguardian.server.dto.ValidateRequest;
import dev.apiguardian.server.dto.ValidateResponse;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.entity.SpecVersion;
import dev.apiguardian.server.security.Access;
import dev.apiguardian.server.service.ProjectService;
import dev.apiguardian.server.service.SpecVersionService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SpecController {

    private final SpecVersionService specs;
    private final ProjectService projects;
    private final Access access;

    public SpecController(SpecVersionService specs, ProjectService projects, Access access) {
        this.specs = specs;
        this.projects = projects;
        this.access = access;
    }

    @PostMapping("/projects/{id}/specs")
    public ResponseEntity<SpecResponse> store(@PathVariable long id, @Valid @RequestBody SpecRequest request) {
        access.requireProject(id);
        Project project = projects.require(id);
        var stored = specs.store(project, request.content(), request.branch(), request.sha());
        return ResponseEntity.status(stored.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new SpecResponse(SpecSummary.of(stored.version()), null, stored.warnings()));
    }

    @GetMapping("/projects/{id}/specs")
    public List<SpecSummary> list(@PathVariable long id) {
        access.requireProject(id);
        projects.require(id);
        return specs.history(id);
    }

    @GetMapping("/projects/{id}/specs/{specId}")
    public SpecResponse get(@PathVariable long id, @PathVariable long specId) {
        access.requireProject(id);
        projects.require(id);
        SpecVersion version = specs.require(id, specId);
        return new SpecResponse(SpecSummary.of(version), version.getContent(), null);
    }

    @PostMapping("/validate")
    public ValidateResponse validate(@Valid @RequestBody ValidateRequest request) {
        SpecVersionService.check("content", request.content(), Integer.MAX_VALUE);
        SpecParser.ParseResult result = specs.parse(request.content());
        return new ValidateResponse(result.ok(), result.errors(), result.warnings());
    }
}
