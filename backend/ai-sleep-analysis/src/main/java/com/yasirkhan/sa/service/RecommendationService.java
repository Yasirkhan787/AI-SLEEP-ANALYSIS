package com.yasirkhan.sa.service;

import com.yasirkhan.sa.dto.RecommendationResponse;
import com.yasirkhan.sa.entity.Recommendation;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.RecommendationRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecommendationService {

    private final RecommendationRepository recommendationRepository;
    private final SleepSessionRepository sessionRepository;

    public RecommendationService(
        RecommendationRepository recommendationRepository,
        SleepSessionRepository sessionRepository
    ) {
        this.recommendationRepository = recommendationRepository;
        this.sessionRepository = sessionRepository;
    }

    @Transactional(readOnly = true)
    public List<RecommendationResponse> listRecommendations(Long userId, Long sessionId) {
        List<Recommendation> recommendations;
        if (sessionId != null) {
            sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));
            recommendations = recommendationRepository
                .findByUserIdAndSessionIdOrderByIdAsc(userId, sessionId);
        } else {
            recommendations = recommendationRepository
                .findByUserIdOrderByCreatedAtDescIdDesc(userId);
        }
        return recommendations.stream()
            .map(recommendation -> new RecommendationResponse(
                recommendation.getId(),
                recommendation.getSession().getId(),
                recommendation.getCategory(),
                recommendation.getTitle(),
                recommendation.getMessage(),
                recommendation.getCreatedAt()
            ))
            .toList();
    }
}
