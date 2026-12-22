package com.yasirkhan.sa.dto;

import java.time.Instant;

public record RecommendationResponse(
    Long id,
    Long sessionId,
    String category,
    String title,
    String message,
    Instant createdAt
) {
}
