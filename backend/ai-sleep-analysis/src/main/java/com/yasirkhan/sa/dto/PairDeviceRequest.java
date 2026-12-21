package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.DeviceType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PairDeviceRequest(
    @NotBlank(message = "Device UID is required.")
    @Size(max = 100, message = "Device UID must be at most 100 characters.")
    String deviceUid,

    @NotNull(message = "Device type is required.")
    DeviceType deviceType,

    @Size(max = 100, message = "Label must be at most 100 characters.")
    String label,

    @Size(max = 50, message = "Firmware version must be at most 50 characters.")
    String firmwareVersion
) {
}
