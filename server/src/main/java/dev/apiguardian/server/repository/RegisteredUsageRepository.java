package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.RegisteredUsage;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RegisteredUsageRepository extends JpaRepository<RegisteredUsage, Long> {

    List<RegisteredUsage> findByConsumerIdInOrderByIdAsc(Collection<Long> consumerIds);

    List<RegisteredUsage> findByConsumerIdAndHttpMethodAndPath(Long consumerId, String httpMethod, String path);

    /** One query for a whole project: consumer name, owner, method, path, direction, field path. */
    @Query("select c.name, c.ownerEmail, u.httpMethod, u.path, u.direction, u.fieldPath "
            + "from RegisteredUsage u, Consumer c where c.id = u.consumerId and c.projectId = :projectId "
            + "order by c.name, u.id")
    List<Object[]> findForImpact(@Param("projectId") Long projectId);

    long deleteByIdAndConsumerId(Long id, Long consumerId);

    @Query("select count(u) from RegisteredUsage u where u.consumerId in "
            + "(select c.id from Consumer c where c.projectId = :projectId)")
    long countByProject(@Param("projectId") Long projectId);
}
