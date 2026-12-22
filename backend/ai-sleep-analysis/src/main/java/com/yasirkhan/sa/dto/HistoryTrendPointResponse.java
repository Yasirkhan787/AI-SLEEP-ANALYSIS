package com.yasirkhan.sa.dto;

import java.time.Instant;

public record HistoryTrendPointResponse(
    Long sessionId,
    Instant startedAt,
    Double sleepScore,
    Double sleepEfficiency,
    Double totalSleepMinutes,
    Double timeInBedMinutes,
    String qualityLabel
) {
}
