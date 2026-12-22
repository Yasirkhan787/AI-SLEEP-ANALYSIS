package com.yasirkhan.sa.dto.ml;

public record MlHealthResponse(
    String status,
    String model1Dataset,
    String model2Dataset,
    Integer model1Features,
    Integer model2Features
) {
}
