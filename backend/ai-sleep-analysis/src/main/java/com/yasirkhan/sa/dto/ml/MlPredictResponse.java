package com.yasirkhan.sa.dto.ml;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MlPredictResponse(
    Long sessionId,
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
    MlApneaAnalysisDto apneaAnalysis,
    String patternSummary,
    String disclaimer,
    List<MlAlertDto> alerts,
    List<MlRecommendationDto> recommendations,
    List<MlEpochPredictionDto> epochPredictions
) {
}
