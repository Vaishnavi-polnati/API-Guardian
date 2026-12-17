package dev.apiguardian.server.controller;

import dev.apiguardian.server.dto.ApiKeyRequest;
import dev.apiguardian.server.dto.ApiKeyResponse;
import dev.apiguardian.server.dto.ApiKeySummary;
import dev.apiguardian.server.dto.ProjectRequest;
import dev.apiguardian.server.dto.ProjectResponse;
import dev.apiguardian.server.security.Access;
import dev.apiguardian.server.service.ProjectService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {

    private final ProjectService projects;
    private final Access access;

    public ProjectController(ProjectService projects, Access access) {
        this.projects = projects;
        this.access = access;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectResponse create(@Valid @RequestBody ProjectRequest request) {
        access.requireAdmin();
        return ProjectResponse.of(projects.create(request));
    }

    @GetMapping
    public List<ProjectResponse> list() {
        access.requireAdmin();
        return projects.list().stream().map(ProjectResponse::of).toList();
    }

    @GetMapping("/{id}")
    public ProjectResponse get(@PathVariable long id) {
        access.requireProject(id);
        return ProjectResponse.of(projects.require(id));
    }

    @PutMapping("/{id}")
    public ProjectResponse update(@PathVariable long id, @Valid @RequestBody ProjectRequest request) {
        access.requireAdmin();
        return ProjectResponse.of(projects.update(id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        access.requireAdmin();
        projects.delete(id);
    }

    @PostMapping("/{id}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiKeyResponse createKey(@PathVariable long id,
                                    @Valid @RequestBody(required = false) ApiKeyRequest request) {
        access.requireAdmin();
        return projects.createKey(id, request == null ? null : request.label());
    }

    @GetMapping("/{id}/api-keys")
    public List<ApiKeySummary> listKeys(@PathVariable long id) {
        access.requireProject(id);
        return projects.listKeys(id);
    }

    @DeleteMapping("/{id}/api-keys/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeKey(@PathVariable long id, @PathVariable long keyId) {
        access.requireAdmin();
        projects.revokeKey(id, keyId);
    }
}
