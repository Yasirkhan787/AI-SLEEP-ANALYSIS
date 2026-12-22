package com.yasirkhan.sa.dto;

public record ApneaAnalysisResponse(
    String riskLevel,
    Double estimatedAhi,
    Integer apneaEvents,
    Integer apneaEpochs,
    Double avgProbability
) {
}
