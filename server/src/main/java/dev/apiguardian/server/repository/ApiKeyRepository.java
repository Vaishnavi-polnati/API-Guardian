package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.ApiKey;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {

    Optional<ApiKey> findByKeyHashAndRevokedFalse(String keyHash);

    Optional<ApiKey> findByIdAndProjectId(Long id, Long projectId);
}
