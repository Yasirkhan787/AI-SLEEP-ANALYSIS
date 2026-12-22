package com.yasirkhan.sa.dto;

import java.time.Instant;

public record HealthResponse(
    String status,
    String database,
    String ml,
    Instant timestamp
) {
}
