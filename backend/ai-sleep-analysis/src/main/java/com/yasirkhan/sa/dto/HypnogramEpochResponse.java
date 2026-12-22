package com.yasirkhan.sa.dto;

import java.time.Instant;

public record HypnogramEpochResponse(
    int epochIndex,
    Double hrMean,
    Double hrMin,
    Double hrMax,
    Double hrStd,
    Double spo2Mean,
    Double spo2Min,
    Double spo2Max,
    Double spo2Std,
    Double activityMean,
    Double activityStd,
    Double activityMax,
    Double skinTemp,
    Double skinTempStd,
    Double roomTemp,
    Double humidity,
    Double noiseDb,
    Integer snoreCount,
    Double lightLux,
    Instant wristbandReceivedAt,
    Instant hubReceivedAt,
    String stage,
    Double confidence,
    Double apneaProbability
) {
}
