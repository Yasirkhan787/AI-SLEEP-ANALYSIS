package com.yasirkhan.sa.config;

import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@ConfigurationProperties(prefix = "app.session")
@Validated
@Getter
@Setter
public class SessionTimingProperties {

    @Positive
    private int epochDurationSec = 30;

    @Positive
    private long deviceOfflineThresholdSec = 45L;

    @Positive
    private long noDataInterruptThresholdSec = 90L;

    @Positive
    private long stopDrainTimeoutSec = 60L;
}
