package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.SleepMetrics;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SleepMetricsRepository extends JpaRepository<SleepMetrics, Long> {

    Optional<SleepMetrics> findBySessionId(Long sessionId);

    List<SleepMetrics> findBySessionIdIn(Collection<Long> sessionIds);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM SleepMetrics m WHERE m.session.id = :sessionId")
    int deleteBySessionId(@Param("sessionId") Long sessionId);
}
