package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record SessionReportResponse(
    Long sessionId,
    SessionStatus status,
    Instant startedAt,
    Instant endedAt,
    Double sleepScore,
    String qualityLabel,
    Double starRating,
    Double sleepEfficiency,
    Double timeInBedMinutes,
    Double totalSleepMinutes,
    Double awakeMinutes,
    Double sleepOnsetMinutes,
    Integer awakenings,
    Double avgHeartRate,
    Double minHeartRate,
    Double maxHeartRate,
    Double avgSpo2,
    Double minSpo2,
    Map<String, Double> stageMinutes,
    Map<String, Double> stagePercentages,
    Double stressScore,
    String stressLevel,
    String emotionalState,
    Boolean stressIsEstimated,
    ApneaAnalysisResponse apneaAnalysis,
    String patternSummary,
    String disclaimer,
    Boolean spo2DataAvailable,
    Double spo2CoveragePct,
    Boolean apneaDataAvailable,
    Boolean skinTempDataAvailable,
    Boolean hubDataAvailable,
    Integer expectedEpochs,
    Integer epochsAnalyzed,
    Boolean hasEpochGaps,
    List<String> dataQualityWarnings
) {
}
