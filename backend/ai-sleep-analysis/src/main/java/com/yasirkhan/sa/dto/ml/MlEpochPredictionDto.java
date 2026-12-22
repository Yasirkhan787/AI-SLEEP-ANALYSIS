package com.yasirkhan.sa.dto.ml;

public record MlEpochPredictionDto(
    Integer epochIndex,
    String stage,
    Double confidence,
    Double apneaProbability
) {
}
