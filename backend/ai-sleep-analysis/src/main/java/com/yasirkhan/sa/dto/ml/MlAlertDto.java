package com.yasirkhan.sa.dto.ml;

public record MlAlertDto(
    String alertType,
    String riskLevel,
    String title,
    String message
) {
}
