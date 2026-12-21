package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SleepSessionRepository extends JpaRepository<SleepSession, Long> {

    Optional<SleepSession> findByIdAndUserId(Long id, Long userId);

    Optional<SleepSession> findFirstByUserIdAndStatusInOrderByStartedAtDesc(
        Long userId, Collection<SessionStatus> statuses
    );

    List<SleepSession> findByUserIdOrderByStartedAtDesc(Long userId);
}
