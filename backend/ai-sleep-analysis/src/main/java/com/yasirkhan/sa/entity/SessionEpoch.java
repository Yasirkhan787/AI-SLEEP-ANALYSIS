package com.yasirkhan.sa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "session_epochs",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_session_epochs_session_epoch",
        columnNames = {"session_id", "epoch_index"}
    )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SessionEpoch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    private SleepSession session;

    @Column(name = "epoch_index", nullable = false)
    private Integer epochIndex;

    // Wristband fields (nullable)
    @Column(name = "hr_mean")
    private Double hrMean;

    @Column(name = "hr_min")
    private Double hrMin;

    @Column(name = "hr_max")
    private Double hrMax;

    @Column(name = "hr_std")
    private Double hrStd;

    @Column(name = "spo2_mean")
    private Double spo2Mean;

    @Column(name = "spo2_min")
    private Double spo2Min;

    @Column(name = "spo2_max")
    private Double spo2Max;

    @Column(name = "spo2_std")
    private Double spo2Std;

    @Column(name = "activity_mean")
    private Double activityMean;

    @Column(name = "activity_std")
    private Double activityStd;

    @Column(name = "activity_max")
    private Double activityMax;

    @Column(name = "skin_temp")
    private Double skinTemp;

    @Column(name = "skin_temp_std")
    private Double skinTempStd;

    // Bedside hub fields (nullable)
    @Column(name = "room_temp")
    private Double roomTemp;

    @Column(name = "humidity")
    private Double humidity;

    @Column(name = "noise_db")
    private Double noiseDb;

    @Column(name = "snore_count")
    private Integer snoreCount;

    @Column(name = "light_lux")
    private Double lightLux;

    // Per-unit received timestamps (UTC)
    @Column(name = "wristband_received_at")
    private Instant wristbandReceivedAt;

    @Column(name = "hub_received_at")
    private Instant hubReceivedAt;
}
