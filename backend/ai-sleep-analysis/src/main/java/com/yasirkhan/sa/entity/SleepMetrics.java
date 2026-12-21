package com.yasirkhan.sa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "sleep_metrics")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SleepMetrics {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false, unique = true)
    private SleepSession session;

    // Overall score and sleep timing
    @Column(name = "sleep_score")
    private Double sleepScore;

    @Column(name = "quality_label", length = 32)
    private String qualityLabel;

    @Column(name = "star_rating")
    private Double starRating;

    @Column(name = "sleep_efficiency")
    private Double sleepEfficiency;

    @Column(name = "time_in_bed_minutes")
    private Double timeInBedMinutes;

    @Column(name = "total_sleep_minutes")
    private Double totalSleepMinutes;

    @Column(name = "awake_minutes")
    private Double awakeMinutes;

    @Column(name = "sleep_onset_minutes")
    private Double sleepOnsetMinutes;

    @Column(name = "awakenings")
    private Integer awakenings;

    // Sensor-derived HR / SpO2 stats (strictly from real non-null epochs)
    @Column(name = "avg_heart_rate")
    private Double avgHeartRate;

    @Column(name = "min_heart_rate")
    private Double minHeartRate;

    @Column(name = "max_heart_rate")
    private Double maxHeartRate;

    @Column(name = "avg_spo2")
    private Double avgSpo2;

    @Column(name = "min_spo2")
    private Double minSpo2;

    // 4-stage durations and percentages
    @Column(name = "wake_minutes")
    private Double wakeMinutes;

    @Column(name = "light_minutes")
    private Double lightMinutes;

    @Column(name = "deep_minutes")
    private Double deepMinutes;

    @Column(name = "rem_minutes")
    private Double remMinutes;

    @Column(name = "wake_pct")
    private Double wakePct;

    @Column(name = "light_pct")
    private Double lightPct;

    @Column(name = "deep_pct")
    private Double deepPct;

    @Column(name = "rem_pct")
    private Double remPct;

    // Stress / emotional state estimate
    @Column(name = "stress_score")
    private Double stressScore;

    @Column(name = "stress_level", length = 32)
    private String stressLevel;

    @Column(name = "emotional_state", length = 32)
    private String emotionalState;

    @Builder.Default
    @Column(name = "stress_is_estimated", nullable = false)
    private Boolean stressIsEstimated = Boolean.TRUE;

    // Apnea analysis (all NULL when spo2_coverage_pct < 50.0)
    @Column(name = "apnea_risk_level", length = 16)
    private String apneaRiskLevel;

    @Column(name = "estimated_ahi")
    private Double estimatedAhi;

    @Column(name = "apnea_events")
    private Integer apneaEvents;

    @Column(name = "apnea_epochs")
    private Integer apneaEpochs;

    @Column(name = "apnea_avg_probability")
    private Double apneaAvgProbability;

    // Truthfulness and coverage metadata
    @Builder.Default
    @Column(name = "spo2_data_available", nullable = false)
    private Boolean spo2DataAvailable = Boolean.FALSE;

    @Builder.Default
    @Column(name = "spo2_coverage_pct", nullable = false)
    private Double spo2CoveragePct = 0.0;

    @Builder.Default
    @Column(name = "apnea_data_available", nullable = false)
    private Boolean apneaDataAvailable = Boolean.FALSE;

    @Builder.Default
    @Column(name = "skin_temp_data_available", nullable = false)
    private Boolean skinTempDataAvailable = Boolean.FALSE;

    @Builder.Default
    @Column(name = "hub_data_available", nullable = false)
    private Boolean hubDataAvailable = Boolean.FALSE;

    @Builder.Default
    @Column(name = "expected_epochs", nullable = false)
    private Integer expectedEpochs = 0;

    @Builder.Default
    @Column(name = "epochs_analyzed", nullable = false)
    private Integer epochsAnalyzed = 0;

    @Builder.Default
    @Column(name = "has_epoch_gaps", nullable = false)
    private Boolean hasEpochGaps = Boolean.FALSE;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "data_quality_warnings", columnDefinition = "json")
    private List<String> dataQualityWarnings;

    @Column(name = "pattern_summary", columnDefinition = "TEXT")
    private String patternSummary;

    @Column(name = "disclaimer", nullable = false, columnDefinition = "TEXT")
    private String disclaimer;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
