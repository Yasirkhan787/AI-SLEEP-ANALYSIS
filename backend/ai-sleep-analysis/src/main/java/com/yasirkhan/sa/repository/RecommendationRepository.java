package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.Recommendation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RecommendationRepository extends JpaRepository<Recommendation, Long> {

    List<Recommendation> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<Recommendation> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<Recommendation> findByUserIdAndSessionIdOrderByIdAsc(Long userId, Long sessionId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Recommendation r WHERE r.session.id = :sessionId")
    int deleteBySessionId(@Param("sessionId") Long sessionId);
}
