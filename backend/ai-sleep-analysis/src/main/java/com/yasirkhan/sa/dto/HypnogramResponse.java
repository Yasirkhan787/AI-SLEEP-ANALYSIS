package com.yasirkhan.sa.dto;

import com.yasirkhan.sa.entity.SessionStatus;
import java.util.List;

public record HypnogramResponse(
    Long sessionId,
    SessionStatus status,
    int epochCount,
    List<HypnogramEpochResponse> epochs
) {
}
