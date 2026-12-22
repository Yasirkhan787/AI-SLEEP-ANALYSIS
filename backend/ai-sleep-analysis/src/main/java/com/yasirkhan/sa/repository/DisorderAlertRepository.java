package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.DisorderAlert;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DisorderAlertRepository extends JpaRepository<DisorderAlert, Long> {

    List<DisorderAlert> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<DisorderAlert> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<DisorderAlert> findByUserIdAndReadOrderByCreatedAtDesc(Long userId, Boolean read);

    List<DisorderAlert> findByUserIdAndReadFalseOrderByCreatedAtDescIdDesc(Long userId);

    Optional<DisorderAlert> findByIdAndUserId(Long id, Long userId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM DisorderAlert a WHERE a.session.id = :sessionId")
    int deleteBySessionId(@Param("sessionId") Long sessionId);
}
