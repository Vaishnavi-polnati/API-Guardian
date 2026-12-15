package dev.apiguardian.server.repository;

import dev.apiguardian.server.entity.AnalysisRun;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRun, Long> {

    List<AnalysisRun> findTop100ByProjectIdOrderByCreatedAtDescIdDesc(Long projectId);
}
