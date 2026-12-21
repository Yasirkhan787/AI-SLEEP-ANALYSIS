package com.yasirkhan.sa.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record IotHeartbeatRequest(
    @Min(value = 0, message = "batteryPct must be between 0 and 100.")
    @Max(value = 100, message = "batteryPct must be between 0 and 100.")
    Integer batteryPct,
    Integer signalRssi,
    @Size(max = 50, message = "firmwareVersion must be at most 50 characters.")
    String firmwareVersion
) {
}
