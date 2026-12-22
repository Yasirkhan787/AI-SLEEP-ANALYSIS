package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.EpochPrediction;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EpochPredictionRepository extends JpaRepository<EpochPrediction, Long> {

    List<EpochPrediction> findBySessionIdOrderByEpochIndexAsc(Long sessionId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM EpochPrediction p WHERE p.session.id = :sessionId")
    int deleteBySessionId(@Param("sessionId") Long sessionId);
}
