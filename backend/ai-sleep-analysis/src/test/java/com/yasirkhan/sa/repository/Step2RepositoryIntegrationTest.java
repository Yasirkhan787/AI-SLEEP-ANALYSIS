package com.yasirkhan.sa.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.entity.EpochPrediction;
import com.yasirkhan.sa.entity.InvalidReadingLog;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepMetrics;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.entity.User;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class Step2RepositoryIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DeviceRepository deviceRepository;

    @Autowired
    private SleepSessionRepository sleepSessionRepository;

    @Autowired
    private SessionEpochRepository sessionEpochRepository;

    @Autowired
    private InvalidReadingLogRepository invalidReadingLogRepository;

    @Autowired
    private SleepMetricsRepository sleepMetricsRepository;

    @Autowired
    private EpochPredictionRepository epochPredictionRepository;

    @Autowired
    private EntityManager entityManager;

    private User createTestUser() {
        return userRepository.saveAndFlush(User.builder()
            .name("Test User")
            .email("step2-" + UUID.randomUUID() + "@example.com")
            .passwordHash("$2a$10$placeholderHashForStep2TestOnly000000000000000000000")
            .targetSleepMinutes(480)
            .timezone("UTC")
            .build());
    }

    private SleepSession createTestSession(User user) {
        return sleepSessionRepository.saveAndFlush(SleepSession.builder()
            .user(user)
            .status(SessionStatus.MONITORING)
            .startedAt(Instant.parse("2026-12-21T00:00:00Z"))
            .epochCount(0)
            .build());
    }

    @Test
    void upsertMergesWristbandAndHubWithoutOverwritingOrDuplicating() {
        User user = createTestUser();
        Long sessionId = createTestSession(user).getId();

        Instant t1 = Instant.parse("2026-12-21T00:00:30Z");
        Instant t2 = Instant.parse("2026-12-21T00:00:35Z");
        Instant t3 = Instant.parse("2026-12-21T00:00:40Z");

        // 1. Wristband inserts epoch 0 (SpO2 null, skinTemp present)
        sessionEpochRepository.upsertWristbandEpoch(
            sessionId, 0,
            62.5, 58.0, 67.0, 2.1,
            null, null, null, null,
            0.01, 0.005, 0.03,
            33.4, 0.1,
            t1
        );

        // 2. Hub merges into same epoch 0 without overwriting wristband columns
        sessionEpochRepository.upsertHubEpoch(
            sessionId, 0,
            21.5, 50.0, 32.0, 0, 2.0,
            t2
        );

        // 3. Wristband retries epoch 0 with updated HR; hub columns must stay intact
        sessionEpochRepository.upsertWristbandEpoch(
            sessionId, 0,
            61.0, 57.0, 66.0, 1.9,
            null, null, null, null,
            0.02, 0.004, 0.04,
            33.5, 0.1,
            t3
        );

        assertThat(sessionEpochRepository.countBySessionId(sessionId)).isEqualTo(1L);

        SessionEpoch merged = sessionEpochRepository
            .findBySessionIdAndEpochIndex(sessionId, 0)
            .orElseThrow();

        // Updated wristband values
        assertThat(merged.getHrMean()).isEqualTo(61.0);
        assertThat(merged.getActivityMean()).isEqualTo(0.02);
        assertThat(merged.getSkinTemp()).isEqualTo(33.5);
        assertThat(merged.getSpo2Mean()).isNull();
        assertThat(merged.getWristbandReceivedAt()).isEqualTo(t3);

        // Preserved hub values
        assertThat(merged.getRoomTemp()).isEqualTo(21.5);
        assertThat(merged.getHumidity()).isEqualTo(50.0);
        assertThat(merged.getNoiseDb()).isEqualTo(32.0);
        assertThat(merged.getSnoreCount()).isEqualTo(0);
        assertThat(merged.getLightLux()).isEqualTo(2.0);
        assertThat(merged.getHubReceivedAt()).isEqualTo(t2);
    }

    @Test
    void jsonColumnsAndNullableMetricsRoundTripCleanly() {
        User user = createTestUser();
        SleepSession session = createTestSession(user);
        Device device = deviceRepository.saveAndFlush(Device.builder()
            .user(user)
            .deviceUid("WB-" + UUID.randomUUID())
            .deviceType(DeviceType.WRISTBAND)
            .keyHash("a".repeat(64))
            .status(DeviceStatus.ONLINE)
            .build());

        Map<String, Object> rawPayload = new LinkedHashMap<>();
        rawPayload.put("epochIndex", 0);
        rawPayload.put("hrMean", 999);
        rawPayload.put("spo2Mean", null);

        InvalidReadingLog savedLog = invalidReadingLogRepository.saveAndFlush(InvalidReadingLog.builder()
            .session(session)
            .device(device)
            .epochIndex(0)
            .reason("hrMean out of range [30, 200]")
            .rawJson(rawPayload)
            .build());

        List<String> warnings = List.of(
            "SpO2 coverage is 0.0% (< 50%); apnea analysis is unavailable.",
            "Epoch gaps detected; results may be inaccurate."
        );

        SleepMetrics savedMetrics = sleepMetricsRepository.saveAndFlush(SleepMetrics.builder()
            .session(session)
            .sleepScore(78.5)
            .qualityLabel("Good")
            .starRating(3.9)
            .avgHeartRate(62.0)
            .minHeartRate(55.0)
            .maxHeartRate(74.0)
            .avgSpo2(null)
            .minSpo2(null)
            .apneaRiskLevel(null)
            .estimatedAhi(null)
            .apneaEvents(null)
            .apneaEpochs(null)
            .apneaAvgProbability(null)
            .spo2DataAvailable(false)
            .spo2CoveragePct(0.0)
            .apneaDataAvailable(false)
            .skinTempDataAvailable(true)
            .hubDataAvailable(false)
            .expectedEpochs(10)
            .epochsAnalyzed(8)
            .hasEpochGaps(true)
            .dataQualityWarnings(warnings)
            .patternSummary("Sleep summary without apnea result; results may be inaccurate.")
            .disclaimer("For wellness awareness only; not intended for medical diagnosis or clinical treatment.")
            .build());

        EpochPrediction savedPrediction = epochPredictionRepository.saveAndFlush(EpochPrediction.builder()
            .session(session)
            .epochIndex(0)
            .stage("Light")
            .confidence(0.84)
            .apneaProbability(null)
            .build());

        // Clear L1 cache to guarantee real MySQL round-trip
        entityManager.clear();

        InvalidReadingLog loadedLog = invalidReadingLogRepository.findById(savedLog.getId()).orElseThrow();
        assertThat(loadedLog.getRawJson()).containsEntry("epochIndex", 0);
        assertThat(loadedLog.getRawJson()).containsEntry("hrMean", 999);
        assertThat(loadedLog.getRawJson()).containsKey("spo2Mean");
        assertThat(loadedLog.getRawJson().get("spo2Mean")).isNull();

        SleepMetrics loadedMetrics = sleepMetricsRepository.findById(savedMetrics.getId()).orElseThrow();
        assertThat(loadedMetrics.getAvgSpo2()).isNull();
        assertThat(loadedMetrics.getMinSpo2()).isNull();
        assertThat(loadedMetrics.getApneaRiskLevel()).isNull();
        assertThat(loadedMetrics.getEstimatedAhi()).isNull();
        assertThat(loadedMetrics.getApneaEvents()).isNull();
        assertThat(loadedMetrics.getApneaEpochs()).isNull();
        assertThat(loadedMetrics.getApneaAvgProbability()).isNull();
        assertThat(loadedMetrics.getSpo2DataAvailable()).isFalse();
        assertThat(loadedMetrics.getApneaDataAvailable()).isFalse();
        assertThat(loadedMetrics.getHasEpochGaps()).isTrue();
        assertThat(loadedMetrics.getDataQualityWarnings()).containsExactlyElementsOf(warnings);

        EpochPrediction loadedPrediction = epochPredictionRepository.findById(savedPrediction.getId()).orElseThrow();
        assertThat(loadedPrediction.getStage()).isEqualTo("Light");
        assertThat(loadedPrediction.getApneaProbability()).isNull();
    }
}
