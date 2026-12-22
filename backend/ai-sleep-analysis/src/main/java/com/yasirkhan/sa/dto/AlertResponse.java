package com.yasirkhan.sa.dto;

import java.time.Instant;

public record AlertResponse(
    Long id,
    Long sessionId,
    String alertType,
    String riskLevel,
    String title,
    String message,
    Boolean isRead,
    Instant createdAt
) {
}
