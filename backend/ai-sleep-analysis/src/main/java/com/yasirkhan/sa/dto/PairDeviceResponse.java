package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import java.time.Instant;

public record PairDeviceResponse(
    Long id,
    String deviceUid,
    DeviceType deviceType,
    String label,
    String firmwareVersion,
    DeviceStatus status,
    String deviceKey,
    Instant createdAt
) {
}
