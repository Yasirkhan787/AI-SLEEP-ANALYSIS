package com.yasirkhan.sa.security;

import com.yasirkhan.sa.entity.DeviceType;

public record AuthenticatedDevice(
    Long id,
    Long userId,
    String deviceUid,
    DeviceType deviceType
) {
}
