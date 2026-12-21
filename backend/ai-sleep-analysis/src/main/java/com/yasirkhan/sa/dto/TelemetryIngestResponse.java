package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;

public record TelemetryIngestResponse(
    int acceptedCount,
    int invalidFieldCount,
    Long sessionId,
    SessionStatus sessionStatus,
    int epochCount,
    Instant serverTime
) {
}
