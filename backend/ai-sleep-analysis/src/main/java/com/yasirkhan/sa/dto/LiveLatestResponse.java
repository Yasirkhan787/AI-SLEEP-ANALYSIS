package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;

public record LiveLatestResponse(
    Long sessionId,
    SessionStatus status,
    int epochCount,
    Instant lastDataAt,
    EpochSnapshotResponse latestEpoch,
    Instant serverTime
) {
}
