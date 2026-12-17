package dev.apiguardian.server.service;

import dev.apiguardian.server.dto.ApiKeyResponse;
import dev.apiguardian.server.dto.ApiKeySummary;
import dev.apiguardian.server.dto.ProjectRequest;
import dev.apiguardian.server.entity.ApiKey;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.ApiKeyRepository;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.security.ApiKeys;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository projects;
    private final ApiKeyRepository apiKeys;

    public ProjectService(ProjectRepository projects, ApiKeyRepository apiKeys) {
        this.projects = projects;
        this.apiKeys = apiKeys;
    }

    public Project require(long id) {
        return projects.findById(id).orElseThrow(() -> ApiException.projectNotFound(id));
    }

    public List<Project> list() {
        return projects.findAll(Sort.by("id"));
    }

    // A concurrent duplicate that slips past the name check hits the unique index, which is also a 409
    @Transactional
    public Project create(ProjectRequest request) {
        if (projects.existsByName(request.name())) {
            throw nameTaken();
        }
        return save(new Project(request.name()), request);
    }

    @Transactional
    public Project update(long id, ProjectRequest request) {
        Project project = require(id);
        if (projects.existsByNameAndIdNot(request.name(), id)) {
            throw nameTaken();
        }
        return save(project, request);
    }

    @Transactional
    public void delete(long id) {
        projects.delete(require(id));
    }

    @Transactional
    public ApiKeyResponse createKey(long projectId, String label) {
        require(projectId);
        String key = ApiKeys.generate();
        ApiKey saved = apiKeys.save(new ApiKey(projectId, ApiKeys.hash(key), label));
        return new ApiKeyResponse(saved.getId(), key, saved.getLabel(), saved.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<ApiKeySummary> listKeys(long projectId) {
        require(projectId);
        return apiKeys.findTop200ByProjectIdOrderByCreatedAtDescIdDesc(projectId).stream()
                .map(k -> new ApiKeySummary(k.getId(), k.getLabel(), k.getCreatedAt(), k.isRevoked())).toList();
    }

    @Transactional
    public void revokeKey(long projectId, long keyId) {
        require(projectId);
        ApiKey key = apiKeys.findByIdAndProjectId(keyId, projectId)
                .orElseThrow(() -> ApiException.notFound("API key " + keyId + " does not exist in this project"));
        key.setRevoked(true);
        apiKeys.save(key);
    }

    private Project save(Project project, ProjectRequest request) {
        project.setName(request.name());
        project.setRepoFullName(request.repoFullName());
        project.setSpecPath(request.specPath());
        project.setDefaultBranch(request.defaultBranch());
        project.setFailOn(request.failOn());
        return projects.save(project);
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("A project with that name already exists");
    }
}
