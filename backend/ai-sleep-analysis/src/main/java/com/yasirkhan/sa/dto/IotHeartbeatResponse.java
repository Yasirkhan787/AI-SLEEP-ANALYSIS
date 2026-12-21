package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceCommand;
import java.time.Instant;

public record IotHeartbeatResponse(
    Instant serverTime,
    DeviceCommand pendingCommand,
    Long pendingSessionId,
    Instant sessionStartedAt,
    int epochDurationSec
) {
}
