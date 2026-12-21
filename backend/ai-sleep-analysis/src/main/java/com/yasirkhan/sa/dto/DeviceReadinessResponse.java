package com.yasirkhan.sa.dto;

import java.time.Instant;

public record DeviceReadinessResponse(
    boolean ready,
    boolean wristbandOnline,
    boolean bedsideHubOnline,
    int pairedWristbands,
    int pairedBedsideHubs,
    long thresholdSeconds,
    Instant serverTime
) {
}
