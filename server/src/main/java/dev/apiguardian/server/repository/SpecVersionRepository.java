package dev.apiguardian.server.repository;

import dev.apiguardian.server.dto.SpecSummary;
import dev.apiguardian.server.entity.SpecVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SpecVersionRepository extends JpaRepository<SpecVersion, Long> {

    Optional<SpecVersion> findByProjectIdAndSpecHash(Long projectId, String specHash);

    Optional<SpecVersion> findByIdAndProjectId(Long id, Long projectId);

    List<SpecSummary> findTop100ByProjectIdOrderByCreatedAtDescIdDesc(Long projectId);
}
