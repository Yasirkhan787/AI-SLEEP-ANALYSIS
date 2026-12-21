package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.EpochPrediction;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EpochPredictionRepository extends JpaRepository<EpochPrediction, Long> {

    List<EpochPrediction> findBySessionIdOrderByEpochIndexAsc(Long sessionId);

    void deleteBySessionId(Long sessionId);
}
