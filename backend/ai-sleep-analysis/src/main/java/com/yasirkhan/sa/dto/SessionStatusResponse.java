package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;

public record SessionStatusResponse(
    Long id,
    SessionStatus status,
    Instant startedAt,
    Instant endedAt,
    Instant lastDataAt,
    Instant wristbandLastSyncAt,
    Instant hubLastSyncAt,
    Instant wristbandStopAckAt,
    Instant hubStopAckAt,
    int epochCount,
    String errorMessage,
    int epochDurationSec,
    Instant serverTime
) {
}
