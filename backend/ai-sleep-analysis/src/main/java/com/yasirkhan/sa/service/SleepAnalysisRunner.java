package com.yasirkhan.sa.service;

import com.yasirkhan.sa.client.MlServiceClient;
import com.yasirkhan.sa.dto.ml.MlAlertDto;
import com.yasirkhan.sa.dto.ml.MlApneaAnalysisDto;
import com.yasirkhan.sa.dto.ml.MlEpochPredictionDto;
import com.yasirkhan.sa.dto.ml.MlPredictRequest;
import com.yasirkhan.sa.dto.ml.MlPredictResponse;
import com.yasirkhan.sa.dto.ml.MlRecommendationDto;
import com.yasirkhan.sa.entity.DisorderAlert;
import com.yasirkhan.sa.entity.EpochPrediction;
import com.yasirkhan.sa.entity.Recommendation;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepMetrics;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.repository.DisorderAlertRepository;
import com.yasirkhan.sa.repository.EpochPredictionRepository;
import com.yasirkhan.sa.repository.RecommendationRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepMetricsRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SleepAnalysisRunner {

    private static final Logger log = LoggerFactory.getLogger(SleepAnalysisRunner.class);

    public static final String DISCLAIMER =
        "For wellness awareness only; not intended for medical diagnosis or clinical treatment.";
    private static final String APNEA_ALERT_TYPE = "SLEEP_APNEA_RISK";
    private static final int ERROR_MESSAGE_MAX_LENGTH = 1000;

    private final SleepSessionRepository sessionRepository;
    private final SessionEpochRepository epochRepository;
    private final SleepMetricsRepository metricsRepository;
    private final EpochPredictionRepository predictionRepository;
    private final DisorderAlertRepository alertRepository;
    private final RecommendationRepository recommendationRepository;
    private final MlServiceClient mlServiceClient;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public SleepAnalysisRunner(
        SleepSessionRepository sessionRepository,
        SessionEpochRepository epochRepository,
        SleepMetricsRepository metricsRepository,
        EpochPredictionRepository predictionRepository,
        DisorderAlertRepository alertRepository,
        RecommendationRepository recommendationRepository,
        MlServiceClient mlServiceClient,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.sessionRepository = sessionRepository;
        this.epochRepository = epochRepository;
        this.metricsRepository = metricsRepository;
        this.predictionRepository = predictionRepository;
        this.alertRepository = alertRepository;
        this.recommendationRepository = recommendationRepository;
        this.mlServiceClient = mlServiceClient;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public void analyzeSession(Long sessionId) {
        SessionSnapshot snapshot;
        try {
            snapshot = loadSnapshot(sessionId);
        } catch (RuntimeException ex) {
            log.error("Failed to load session {} for analysis.", sessionId, ex);
            persistFailureSafely(sessionId, "Failed to load session data for analysis.");
            return;
        }
        if (snapshot == null || snapshot.status() != SessionStatus.ANALYZING) {
            return;
        }

        AnalysisPreparation preparation;
        try {
            preparation = prepare(snapshot.epochs());
        } catch (RuntimeException ex) {
            log.error("Failed to prepare analysis input for session {}.", sessionId, ex);
            persistFailureSafely(sessionId, "Failed to prepare analysis input: " + safeMessage(ex));
            return;
        }

        if (preparation.eligibleCount() < 2) {
            try {
                persistInsufficient(sessionId, preparation);
            } catch (RuntimeException ex) {
                log.error("Failed to persist INSUFFICIENT_DATA for session {}.", sessionId, ex);
                persistFailureSafely(sessionId, "Failed to persist insufficient-data result.");
            }
            return;
        }

        MlPredictResponse response;
        try {
            response = mlServiceClient.predict(new MlPredictRequest(sessionId, preparation.payloadEpochs()));
        } catch (RuntimeException ex) {
            log.warn("ML analysis failed for session {}: {}", sessionId, ex.getMessage());
            persistFailureSafely(sessionId, safeMessage(ex));
            return;
        }

        try {
            persistSuccess(sessionId, preparation, response);
        } catch (RuntimeException ex) {
            log.error("Failed to persist ML analysis result for session {}.", sessionId, ex);
            persistFailureSafely(sessionId, "Failed to persist analysis result: " + safeMessage(ex));
        }
    }

    private SessionSnapshot loadSnapshot(Long sessionId) {
        TransactionTemplate readTx = new TransactionTemplate(transactionTemplate.getTransactionManager());
        readTx.setReadOnly(true);
        return readTx.execute(status -> {
            SleepSession session = sessionRepository.findById(sessionId).orElse(null);
            if (session == null) {
                return null;
            }
            Long userId = session.getUser().getId();
            List<SessionEpoch> epochs = epochRepository.findBySessionIdOrderByEpochIndexAsc(sessionId);
            return new SessionSnapshot(session.getStatus(), userId, epochs);
        });
    }

    private AnalysisPreparation prepare(List<SessionEpoch> allEpochs) {
        TreeMap<Integer, SessionEpoch> sortedByIndex = new TreeMap<>();
        for (SessionEpoch epoch : allEpochs) {
            if (epoch.getHrMean() != null && epoch.getActivityMean() != null) {
                sortedByIndex.putIfAbsent(epoch.getEpochIndex(), epoch);
            }
        }
        List<SessionEpoch> eligible = new ArrayList<>(sortedByIndex.values());
        int analyzed = eligible.size();

        int expected = 0;
        boolean hasGaps = false;
        if (analyzed > 0) {
            expected = sortedByIndex.lastKey() - sortedByIndex.firstKey() + 1;
            hasGaps = analyzed < expected;
        }

        List<Double> hrMeanValues = new ArrayList<>();
        List<Double> hrMinValues = new ArrayList<>();
        List<Double> hrMaxValues = new ArrayList<>();
        List<Double> spo2MeanValues = new ArrayList<>();
        List<Double> spo2MinValues = new ArrayList<>();
        boolean skinTempAvailable = false;
        boolean hubAvailable = false;

        for (SessionEpoch epoch : eligible) {
            addIfPresent(hrMeanValues, epoch.getHrMean());
            addIfPresent(hrMinValues, epoch.getHrMin());
            addIfPresent(hrMaxValues, epoch.getHrMax());
            addIfPresent(spo2MeanValues, epoch.getSpo2Mean());
            addIfPresent(spo2MinValues, epoch.getSpo2Min());
            if (epoch.getSkinTemp() != null) {
                skinTempAvailable = true;
            }
            if (epoch.getRoomTemp() != null
                || epoch.getHumidity() != null
                || epoch.getNoiseDb() != null
                || epoch.getSnoreCount() != null
                || epoch.getLightLux() != null) {
                hubAvailable = true;
            }
        }

        boolean spo2Available = !spo2MeanValues.isEmpty();
        double coverageRaw = analyzed == 0 ? 0.0 : (spo2MeanValues.size() * 100.0) / analyzed;
        double coverage = round2(coverageRaw);
        boolean apneaAvailable = analyzed >= 2 && coverageRaw >= 50.0;

        List<String> warnings = new ArrayList<>();
        if (analyzed < 2) {
            warnings.add(
                "Insufficient usable data: " + analyzed
                    + " epoch(s) with non-null hrMean and activityMean found; at least 2 are required. "
                    + "No ML analysis was performed."
            );
        }
        if (coverageRaw < 50.0) {
            warnings.add(
                "SpO2 coverage was " + format1(coverage)
                    + "% (<50%). Apnea analysis is unavailable and results may be inaccurate."
            );
        }
        if (hasGaps) {
            warnings.add(
                "Epoch gaps detected: " + analyzed + " usable epochs analyzed across an expected "
                    + expected + "-epoch span. Results may be inaccurate; apnea results are omitted "
                    + "from report text and the report API."
            );
        }

        Double avgHeartRate = average(hrMeanValues);
        Double minHeartRate = minimum(hrMinValues);
        Double maxHeartRate = maximum(hrMaxValues);
        Double avgSpo2 = average(spo2MeanValues);
        Double minSpo2 = minimum(spo2MinValues);

        List<Map<String, Object>> payloadEpochs = buildPayload(
            eligible, spo2Available, skinTempAvailable
        );

        return new AnalysisPreparation(
            analyzed,
            eligible,
            payloadEpochs,
            expected,
            hasGaps,
            spo2Available,
            coverage,
            apneaAvailable,
            skinTempAvailable,
            hubAvailable,
            List.copyOf(warnings),
            avgHeartRate,
            minHeartRate,
            maxHeartRate,
            avgSpo2,
            minSpo2
        );
    }

    private List<Map<String, Object>> buildPayload(
        List<SessionEpoch> eligible,
        boolean includeSpo2,
        boolean includeSkinTemp
    ) {
        List<Map<String, Object>> payload = new ArrayList<>(eligible.size());
        for (SessionEpoch epoch : eligible) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("epochIndex", epoch.getEpochIndex());
            item.put("hrMean", epoch.getHrMean());
            item.put("hrMin", epoch.getHrMin());
            item.put("hrMax", epoch.getHrMax());
            item.put("hrStd", epoch.getHrStd());
            if (includeSpo2) {
                item.put("spo2Mean", epoch.getSpo2Mean());
            }
            item.put("spo2Min", epoch.getSpo2Min());
            item.put("spo2Max", epoch.getSpo2Max());
            item.put("spo2Std", epoch.getSpo2Std());
            item.put("activityMean", epoch.getActivityMean());
            item.put("activityStd", epoch.getActivityStd());
            item.put("activityMax", epoch.getActivityMax());
            if (includeSkinTemp) {
                item.put("skinTemp", epoch.getSkinTemp());
            }
            item.put("skinTempStd", epoch.getSkinTempStd());
            item.put("roomTemp", epoch.getRoomTemp());
            item.put("humidity", epoch.getHumidity());
            item.put("noiseDb", epoch.getNoiseDb());
            item.put("snoreCount", epoch.getSnoreCount());
            item.put("lightLux", epoch.getLightLux());
            payload.add(item);
        }
        return payload;
    }

    private void persistInsufficient(Long sessionId, AnalysisPreparation prep) {
        String errorMessage = truncate(
            "Insufficient usable epochs for analysis: " + prep.eligibleCount()
                + " found; at least 2 with non-null hrMean and activityMean are required."
        );
        String patternSummary = joinSummary(
            "No ML analysis was performed because fewer than 2 usable epochs were available.",
            prep.warnings()
        );
        transactionTemplate.executeWithoutResult(status -> {
            SleepSession session = sessionRepository.findById(sessionId).orElse(null);
            if (session == null || session.getStatus() != SessionStatus.ANALYZING) {
                return;
            }
            Instant now = clock.instant();
            deleteDerivedRows(sessionId);
            SleepMetrics metrics = baseMetrics(session, prep);
            metrics.setPatternSummary(patternSummary);
            metrics.setDisclaimer(DISCLAIMER);
            metrics.setDataQualityWarnings(prep.warnings());
            metrics.setApneaDataAvailable(false);
            metrics.setCreatedAt(now);
            metrics.setUpdatedAt(now);
            metricsRepository.save(metrics);

            session.setStatus(SessionStatus.INSUFFICIENT_DATA);
            session.setErrorMessage(errorMessage);
            session.setUpdatedAt(now);
            sessionRepository.save(session);
        });
    }

    private void persistSuccess(
        Long sessionId,
        AnalysisPreparation prep,
        MlPredictResponse response
    ) {
        String patternSummary = joinSummary(response.patternSummary(), prep.warnings());
        String disclaimer = (response.disclaimer() == null || response.disclaimer().isBlank())
            ? DISCLAIMER
            : response.disclaimer();

        transactionTemplate.executeWithoutResult(status -> {
            SleepSession session = sessionRepository.findById(sessionId).orElse(null);
            if (session == null || session.getStatus() != SessionStatus.ANALYZING) {
                log.info("Skipping analysis result for session {} because status changed.", sessionId);
                return;
            }
            User user = session.getUser();
            Instant now = clock.instant();
            deleteDerivedRows(sessionId);

            SleepMetrics metrics = baseMetrics(session, prep);
            metrics.setSleepScore(response.sleepScore());
            metrics.setQualityLabel(response.qualityLabel());
            metrics.setStarRating(response.starRating());
            metrics.setSleepEfficiency(response.sleepEfficiency());
            metrics.setTimeInBedMinutes(response.timeInBedMinutes());
            metrics.setTotalSleepMinutes(response.totalSleepMinutes());
            metrics.setAwakeMinutes(response.awakeMinutes());
            metrics.setSleepOnsetMinutes(response.sleepOnsetMinutes());
            metrics.setAwakenings(response.awakenings());

            metrics.setAvgHeartRate(prep.avgHeartRate());
            metrics.setMinHeartRate(prep.minHeartRate());
            metrics.setMaxHeartRate(prep.maxHeartRate());
            metrics.setAvgSpo2(prep.avgSpo2());
            metrics.setMinSpo2(prep.minSpo2());

            metrics.setWakeMinutes(stageValue(response.stageMinutes(), "Wake"));
            metrics.setLightMinutes(stageValue(response.stageMinutes(), "Light"));
            metrics.setDeepMinutes(stageValue(response.stageMinutes(), "Deep"));
            metrics.setRemMinutes(stageValue(response.stageMinutes(), "REM"));
            metrics.setWakePct(stageValue(response.stagePercentages(), "Wake"));
            metrics.setLightPct(stageValue(response.stagePercentages(), "Light"));
            metrics.setDeepPct(stageValue(response.stagePercentages(), "Deep"));
            metrics.setRemPct(stageValue(response.stagePercentages(), "REM"));

            metrics.setStressScore(response.stressScore());
            metrics.setStressLevel(response.stressLevel());
            metrics.setEmotionalState(response.emotionalState());
            metrics.setStressIsEstimated(
                response.stressIsEstimated() != null ? response.stressIsEstimated() : Boolean.TRUE
            );

            if (prep.apneaDataAvailable() && response.apneaAnalysis() != null) {
                MlApneaAnalysisDto apnea = response.apneaAnalysis();
                metrics.setApneaRiskLevel(apnea.riskLevel());
                metrics.setEstimatedAhi(apnea.estimatedAhi());
                metrics.setApneaEvents(apnea.apneaEvents());
                metrics.setApneaEpochs(apnea.apneaEpochs());
                metrics.setApneaAvgProbability(apnea.avgProbability());
            } else {
                metrics.setApneaRiskLevel(null);
                metrics.setEstimatedAhi(null);
                metrics.setApneaEvents(null);
                metrics.setApneaEpochs(null);
                metrics.setApneaAvgProbability(null);
            }

            metrics.setApneaDataAvailable(prep.apneaDataAvailable());
            metrics.setPatternSummary(patternSummary);
            metrics.setDisclaimer(disclaimer);
            metrics.setDataQualityWarnings(prep.warnings());
            metrics.setCreatedAt(now);
            metrics.setUpdatedAt(now);
            metricsRepository.save(metrics);

            savePredictions(session, response.epochPredictions(), prep.apneaDataAvailable());
            saveAlerts(user, session, response.alerts(), prep.apneaDataAvailable());
            saveRecommendations(user, session, response.recommendations());

            session.setStatus(SessionStatus.COMPLETED);
            session.setErrorMessage(null);
            session.setUpdatedAt(now);
            sessionRepository.save(session);
        });
    }

    private SleepMetrics baseMetrics(SleepSession session, AnalysisPreparation prep) {
        return SleepMetrics.builder()
            .session(session)
            .stressIsEstimated(Boolean.TRUE)
            .spo2DataAvailable(prep.spo2DataAvailable())
            .spo2CoveragePct(prep.spo2CoveragePct())
            .apneaDataAvailable(prep.apneaDataAvailable())
            .skinTempDataAvailable(prep.skinTempDataAvailable())
            .hubDataAvailable(prep.hubDataAvailable())
            .expectedEpochs(prep.expectedEpochs())
            .epochsAnalyzed(prep.eligibleCount())
            .hasEpochGaps(prep.hasEpochGaps())
            .dataQualityWarnings(prep.warnings())
            .build();
    }

    private void savePredictions(
        SleepSession session,
        List<MlEpochPredictionDto> predictions,
        boolean apneaDataAvailable
    ) {
        if (predictions == null || predictions.isEmpty()) {
            return;
        }
        Map<Integer, MlEpochPredictionDto> deduplicated = new LinkedHashMap<>();
        for (MlEpochPredictionDto prediction : predictions) {
            if (prediction == null || prediction.epochIndex() == null
                || prediction.stage() == null || prediction.confidence() == null) {
                throw new IllegalStateException("ML response contained an incomplete epoch prediction.");
            }
            deduplicated.put(prediction.epochIndex(), prediction);
        }
        List<EpochPrediction> entities = new ArrayList<>(deduplicated.size());
        for (MlEpochPredictionDto prediction : deduplicated.values()) {
            entities.add(EpochPrediction.builder()
                .session(session)
                .epochIndex(prediction.epochIndex())
                .stage(prediction.stage())
                .confidence(prediction.confidence())
                .apneaProbability(apneaDataAvailable ? prediction.apneaProbability() : null)
                .build());
        }
        predictionRepository.saveAll(entities);
    }

    private void saveAlerts(
        User user,
        SleepSession session,
        List<MlAlertDto> alerts,
        boolean apneaDataAvailable
    ) {
        if (alerts == null || alerts.isEmpty()) {
            return;
        }
        List<DisorderAlert> entities = new ArrayList<>();
        for (MlAlertDto alert : alerts) {
            if (alert == null || alert.alertType() == null || alert.riskLevel() == null
                || alert.title() == null || alert.message() == null) {
                continue;
            }
            if (!apneaDataAvailable && APNEA_ALERT_TYPE.equalsIgnoreCase(alert.alertType())) {
                continue;
            }
            entities.add(DisorderAlert.builder()
                .user(user)
                .session(session)
                .alertType(alert.alertType())
                .riskLevel(alert.riskLevel())
                .title(alert.title())
                .message(alert.message())
                .read(Boolean.FALSE)
                .build());
        }
        if (!entities.isEmpty()) {
            alertRepository.saveAll(entities);
        }
    }

    private void saveRecommendations(
        User user,
        SleepSession session,
        List<MlRecommendationDto> recommendations
    ) {
        if (recommendations == null || recommendations.isEmpty()) {
            return;
        }
        List<Recommendation> entities = new ArrayList<>();
        for (MlRecommendationDto recommendation : recommendations) {
            if (recommendation == null || recommendation.category() == null
                || recommendation.title() == null || recommendation.message() == null) {
                continue;
            }
            entities.add(Recommendation.builder()
                .user(user)
                .session(session)
                .category(recommendation.category())
                .title(recommendation.title())
                .message(recommendation.message())
                .build());
        }
        if (!entities.isEmpty()) {
            recommendationRepository.saveAll(entities);
        }
    }

    private void persistFailureSafely(Long sessionId, String rawMessage) {
        String errorMessage = truncate(
            "ML analysis failed: " + (rawMessage == null || rawMessage.isBlank()
                ? "Unexpected error."
                : rawMessage.trim())
        );
        try {
            transactionTemplate.executeWithoutResult(status -> {
                SleepSession session = sessionRepository.findById(sessionId).orElse(null);
                if (session == null || session.getStatus() != SessionStatus.ANALYZING) {
                    return;
                }
                deleteDerivedRows(sessionId);
                session.setStatus(SessionStatus.ANALYSIS_FAILED);
                session.setErrorMessage(errorMessage);
                session.setUpdatedAt(clock.instant());
                sessionRepository.save(session);
            });
        } catch (RuntimeException ex) {
            log.error("Unable to persist ANALYSIS_FAILED for session {}.", sessionId, ex);
        }
    }

    private void deleteDerivedRows(Long sessionId) {
        predictionRepository.deleteBySessionId(sessionId);
        alertRepository.deleteBySessionId(sessionId);
        recommendationRepository.deleteBySessionId(sessionId);
        metricsRepository.deleteBySessionId(sessionId);
    }

    private Double stageValue(Map<String, Double> values, String key) {
        return values == null ? null : values.get(key);
    }

    private void addIfPresent(List<Double> target, Double value) {
        if (value != null) {
            target.add(value);
        }
    }

    private Double average(List<Double> values) {
        if (values.isEmpty()) {
            return null;
        }
        double sum = 0.0;
        for (Double value : values) {
            sum += value;
        }
        return round1(sum / values.size());
    }

    private Double minimum(List<Double> values) {
        return values.stream().filter(Objects::nonNull).min(Double::compareTo).map(this::round1).orElse(null);
    }

    private Double maximum(List<Double> values) {
        return values.stream().filter(Objects::nonNull).max(Double::compareTo).map(this::round1).orElse(null);
    }

    private double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String format1(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private String joinSummary(String baseSummary, List<String> warnings) {
        String base = baseSummary == null ? "" : baseSummary.trim();
        if (warnings == null || warnings.isEmpty()) {
            return base;
        }
        String warningText = String.join(" ", warnings);
        return base.isEmpty() ? warningText : base + " " + warningText;
    }

    private String safeMessage(Throwable ex) {
        String message = ex == null ? null : ex.getMessage();
        return (message == null || message.isBlank()) ? "Unexpected error." : message.trim();
    }

    private String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= ERROR_MESSAGE_MAX_LENGTH
            ? message
            : message.substring(0, ERROR_MESSAGE_MAX_LENGTH);
    }

    private record SessionSnapshot(SessionStatus status, Long userId, List<SessionEpoch> epochs) {
    }

    private record AnalysisPreparation(
        int eligibleCount,
        List<SessionEpoch> eligibleEpochs,
        List<Map<String, Object>> payloadEpochs,
        int expectedEpochs,
        boolean hasEpochGaps,
        boolean spo2DataAvailable,
        double spo2CoveragePct,
        boolean apneaDataAvailable,
        boolean skinTempDataAvailable,
        boolean hubDataAvailable,
        List<String> warnings,
        Double avgHeartRate,
        Double minHeartRate,
        Double maxHeartRate,
        Double avgSpo2,
        Double minSpo2
    ) {
    }
}
