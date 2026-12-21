package com.yasirkhan.sa.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank(message = "Name is required.")
    @Size(max = 120, message = "Name must be at most 120 characters.")
    String name,

    @NotBlank(message = "Email is required.")
    @Email(message = "Email must be valid.")
    @Size(max = 255, message = "Email must be at most 255 characters.")
    String email,

    @NotBlank(message = "Password is required.")
    @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters.")
    String password,

    @Min(value = 120, message = "Target sleep minutes must be at least 120.")
    @Max(value = 960, message = "Target sleep minutes must be at most 960.")
    Integer targetSleepMinutes,

    @Size(max = 64, message = "Timezone must be at most 64 characters.")
    String timezone
) {
}
