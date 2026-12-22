package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;

public record SessionHistoryItemResponse(
    Long sessionId,
    SessionStatus status,
    Instant startedAt,
    Instant endedAt,
    int epochCount,
    String errorMessage,
    Double sleepScore,
    String qualityLabel,
    Double starRating,
    Double sleepEfficiency,
    Double totalSleepMinutes,
    Double sleepOnsetMinutes,
    Integer awakenings,
    Double avgHeartRate,
    Double avgSpo2,
    Boolean apneaDataAvailable,
    Boolean hasEpochGaps
) {
}
