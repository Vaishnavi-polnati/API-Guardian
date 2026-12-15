package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.Consumer;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsumerRepository extends JpaRepository<Consumer, Long> {

    Optional<Consumer> findByIdAndProjectId(Long id, Long projectId);

    List<Consumer> findByProjectIdOrderByNameAscIdAsc(Long projectId);

    boolean existsByProjectIdAndName(Long projectId, String name);

    boolean existsByProjectIdAndNameAndIdNot(Long projectId, String name, Long id);

    List<Consumer> findByProjectIdAndNameIn(Long projectId, Collection<String> names);

    long countByProjectId(Long projectId);
}
