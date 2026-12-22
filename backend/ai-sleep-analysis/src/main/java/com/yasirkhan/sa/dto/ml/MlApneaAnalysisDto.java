package com.yasirkhan.sa.dto.ml;

public record MlApneaAnalysisDto(
    String riskLevel,
    Double estimatedAhi,
    Integer apneaEvents,
    Integer apneaEpochs,
    Double avgProbability
) {
}
