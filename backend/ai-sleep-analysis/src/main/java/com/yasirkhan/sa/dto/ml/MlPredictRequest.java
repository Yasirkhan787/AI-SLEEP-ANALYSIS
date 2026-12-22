package com.yasirkhan.sa.dto.ml;

import java.util.List;
import java.util.Map;

public record MlPredictRequest(
    long sessionId,
    List<Map<String, Object>> epochs
) {
}
