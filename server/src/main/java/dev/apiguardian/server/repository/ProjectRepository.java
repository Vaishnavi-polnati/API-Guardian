package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.Project;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    /** Repository names are case-insensitive on GitHub; the caller bounds the page. */
    List<Project> findByRepoFullNameIgnoreCaseOrderById(String repoFullName, Pageable page);

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    /** Serialises writers of one project's registry, so its caps and duplicate checks cannot race. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Project p where p.id = :id")
    Optional<Project> lockById(@Param("id") long id);
}
