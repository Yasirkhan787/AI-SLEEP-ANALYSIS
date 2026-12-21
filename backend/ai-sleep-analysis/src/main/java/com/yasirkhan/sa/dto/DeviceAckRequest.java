package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceCommand;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record DeviceAckRequest(
    @NotNull(message = "command is required.")
    DeviceCommand command,
    @NotNull(message = "sessionId is required.")
    @Positive(message = "sessionId must be positive.")
    Long sessionId
) {
}
