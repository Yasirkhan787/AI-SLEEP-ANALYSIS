package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.DisorderAlert;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DisorderAlertRepository extends JpaRepository<DisorderAlert, Long> {

    List<DisorderAlert> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<DisorderAlert> findByUserIdAndReadOrderByCreatedAtDesc(Long userId, Boolean read);

    Optional<DisorderAlert> findByIdAndUserId(Long id, Long userId);

    void deleteBySessionId(Long sessionId);
}
