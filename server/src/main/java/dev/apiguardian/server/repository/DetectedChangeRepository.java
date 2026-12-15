package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.DetectedChange;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DetectedChangeRepository extends JpaRepository<DetectedChange, Long> {

    List<DetectedChange> findByRunIdOrderById(Long runId);
}
