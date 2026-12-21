package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import java.time.Instant;

public record DeviceResponse(
    Long id,
    String deviceUid,
    DeviceType deviceType,
    String label,
    DeviceStatus status,
    String firmwareVersion,
    Integer batteryPct,
    Integer signalRssi,
    Instant lastSeenAt,
    Instant createdAt,
    Instant updatedAt
) {
}
