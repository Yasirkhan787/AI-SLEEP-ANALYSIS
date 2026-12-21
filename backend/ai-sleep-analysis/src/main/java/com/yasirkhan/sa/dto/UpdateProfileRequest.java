package com.yasirkhan.sa.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
    @NotBlank(message = "Name is required.")
    @Size(max = 120, message = "Name must be at most 120 characters.")
    String name,

    @NotNull(message = "Target sleep minutes is required.")
    @Min(value = 120, message = "Target sleep minutes must be at least 120.")
    @Max(value = 960, message = "Target sleep minutes must be at most 960.")
    Integer targetSleepMinutes,

    @NotBlank(message = "Timezone is required.")
    @Size(max = 64, message = "Timezone must be at most 64 characters.")
    String timezone
) {
}
