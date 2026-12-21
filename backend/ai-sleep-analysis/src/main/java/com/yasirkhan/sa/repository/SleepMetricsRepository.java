package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.SleepMetrics;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SleepMetricsRepository extends JpaRepository<SleepMetrics, Long> {

    Optional<SleepMetrics> findBySessionId(Long sessionId);

    void deleteBySessionId(Long sessionId);
}
