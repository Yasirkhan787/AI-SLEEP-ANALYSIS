package com.yasirkhan.sa.dto;

import java.time.Instant;
import java.util.List;

public record HistorySummaryResponse(
    String range,
    Instant from,
    Instant to,
    int sessionCount,
    Double averageSleepScore,
    Double averageSleepEfficiency,
    Double averageTotalSleepMinutes,
    Double averageTimeInBedMinutes,
    Double averageSleepOnsetMinutes,
    Double averageAwakenings,
    Double averageStressScore,
    Double averageHeartRate,
    Double averageSpo2,
    List<HistoryTrendPointResponse> trend
) {
}
