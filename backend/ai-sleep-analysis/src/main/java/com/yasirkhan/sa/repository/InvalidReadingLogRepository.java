package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.InvalidReadingLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvalidReadingLogRepository extends JpaRepository<InvalidReadingLog, Long> {

    List<InvalidReadingLog> findBySessionIdOrderByCreatedAtAsc(Long sessionId);
}
