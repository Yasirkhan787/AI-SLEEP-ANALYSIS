package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceCommand;
import java.time.Instant;

public record DeviceCommandResponse(
    String deviceUid,
    DeviceCommand pendingCommand,
    Long pendingSessionId,
    Instant sessionStartedAt,
    int epochDurationSec,
    Instant serverTime
) {
}
