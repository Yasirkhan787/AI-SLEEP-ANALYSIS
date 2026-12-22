package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SleepSessionRepository extends JpaRepository<SleepSession, Long> {

    Optional<SleepSession> findByIdAndUserId(Long id, Long userId);

    Optional<SleepSession> findFirstByUserIdAndStatusInOrderByStartedAtDesc(
        Long userId, Collection<SessionStatus> statuses
    );

    List<SleepSession> findByUserIdOrderByStartedAtDesc(Long userId);

    Page<SleepSession> findByUserId(Long userId, Pageable pageable);

    List<SleepSession> findByUserIdAndStatusOrderByStartedAtDescIdDesc(Long userId, SessionStatus status);

    List<SleepSession> findByUserIdAndStatusAndStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtAscIdAsc(
        Long userId,
        SessionStatus status,
        Instant from,
        Instant to
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE SleepSession s
        SET s.status = :interruptedStatus, s.updatedAt = :now
        WHERE s.status = :monitoringStatus
          AND COALESCE(s.lastDataAt, s.startedAt) < :cutoff
        """)
    int markStaleMonitoringSessionsInterrupted(
        @Param("monitoringStatus") SessionStatus monitoringStatus,
        @Param("interruptedStatus") SessionStatus interruptedStatus,
        @Param("cutoff") Instant cutoff,
        @Param("now") Instant now
    );

    @Query("""
        SELECT s FROM SleepSession s
        WHERE s.status = :analyzingStatus
          AND (
              (s.wristbandStopAckAt IS NOT NULL AND s.hubStopAckAt IS NOT NULL)
              OR (s.endedAt IS NOT NULL AND s.endedAt <= :drainCutoff)
          )
        """)
    List<SleepSession> findAnalyzingSessionsReadyForAnalysis(
        @Param("analyzingStatus") SessionStatus analyzingStatus,
        @Param("drainCutoff") Instant drainCutoff
    );
}
