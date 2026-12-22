package com.yasirkhan.sa.controller;

import com.yasirkhan.sa.dto.RecommendationResponse;
import com.yasirkhan.sa.security.AuthenticatedUser;
import com.yasirkhan.sa.service.RecommendationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/recommendations")
@Tag(name = "Recommendations", description = "Personalized sleep recommendations")
public class RecommendationController {

    private final RecommendationService recommendationService;

    public RecommendationController(RecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    @GetMapping
    @Operation(summary = "List the current user's recommendations, optionally filtered by session")
    public ResponseEntity<List<RecommendationResponse>> listRecommendations(
        @AuthenticationPrincipal AuthenticatedUser currentUser,
        @RequestParam(required = false) Long sessionId
    ) {
        return ResponseEntity.ok(
            recommendationService.listRecommendations(currentUser.id(), sessionId)
        );
    }
}
