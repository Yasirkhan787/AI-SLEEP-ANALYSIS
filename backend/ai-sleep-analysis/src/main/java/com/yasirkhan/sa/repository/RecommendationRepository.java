package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.Recommendation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecommendationRepository extends JpaRepository<Recommendation, Long> {

    List<Recommendation> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<Recommendation> findByUserIdAndSessionIdOrderByIdAsc(Long userId, Long sessionId);

    void deleteBySessionId(Long sessionId);
}
