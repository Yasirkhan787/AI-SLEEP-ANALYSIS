package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.User;
import java.time.Instant;

public record UserResponse(
    Long id,
    String name,
    String email,
    Integer targetSleepMinutes,
    String timezone,
    Instant createdAt,
    Instant updatedAt
) {
    public static UserResponse from(User user) {
        return new UserResponse(
            user.getId(),
            user.getName(),
            user.getEmail(),
            user.getTargetSleepMinutes(),
            user.getTimezone(),
            user.getCreatedAt(),
            user.getUpdatedAt()
        );
    }
}
