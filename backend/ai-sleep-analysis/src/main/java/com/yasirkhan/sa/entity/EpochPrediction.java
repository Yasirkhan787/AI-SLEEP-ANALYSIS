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
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "epoch_predictions",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_epoch_predictions_session_epoch",
        columnNames = {"session_id", "epoch_index"}
    )
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EpochPrediction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    private SleepSession session;

    @Column(name = "epoch_index", nullable = false)
    private Integer epochIndex;

    @Column(name = "stage", nullable = false, length = 16)
    private String stage;

    @Column(name = "confidence", nullable = false)
    private Double confidence;

    @Column(name = "apnea_probability")
    private Double apneaProbability;
}
