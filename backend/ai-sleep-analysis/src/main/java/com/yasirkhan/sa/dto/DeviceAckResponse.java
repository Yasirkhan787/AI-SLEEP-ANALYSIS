package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceCommand;
import com.yasirkhan.sa.entity.SessionStatus;
import java.time.Instant;

public record DeviceAckResponse(
    String deviceUid,
    DeviceCommand acknowledgedCommand,
    Long sessionId,
    SessionStatus sessionStatus,
    Instant serverTime
) {
}
