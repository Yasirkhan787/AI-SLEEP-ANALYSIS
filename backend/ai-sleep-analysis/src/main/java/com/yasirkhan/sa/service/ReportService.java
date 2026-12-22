package com.yasirkhan.sa.service;

import com.yasirkhan.sa.dto.ApneaAnalysisResponse;
import com.yasirkhan.sa.dto.HypnogramEpochResponse;
import com.yasirkhan.sa.dto.HypnogramResponse;
import com.yasirkhan.sa.dto.SessionReportResponse;
import com.yasirkhan.sa.entity.EpochPrediction;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepMetrics;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.EpochPredictionRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepMetricsRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportService {

    private final SleepSessionRepository sessionRepository;
    private final SleepMetricsRepository metricsRepository;
    private final SessionEpochRepository epochRepository;
    private final EpochPredictionRepository predictionRepository;

    public ReportService(
        SleepSessionRepository sessionRepository,
        SleepMetricsRepository metricsRepository,
        SessionEpochRepository epochRepository,
        EpochPredictionRepository predictionRepository
    ) {
        this.sessionRepository = sessionRepository;
        this.metricsRepository = metricsRepository;
        this.epochRepository = epochRepository;
        this.predictionRepository = predictionRepository;
    }

    @Transactional(readOnly = true)
    public SessionReportResponse getLatestReport(Long userId) {
        List<SleepSession> completedSessions = sessionRepository
            .findByUserIdAndStatusOrderByStartedAtDescIdDesc(userId, SessionStatus.COMPLETED);
        for (SleepSession session : completedSessions) {
            SleepMetrics metrics = metricsRepository.findBySessionId(session.getId()).orElse(null);
            if (metrics != null) {
                return toReportResponse(session, metrics);
            }
        }
        throw new ResourceNotFoundException("No completed sleep report found.");
    }

    @Transactional(readOnly = true)
    public SessionReportResponse getSessionReport(Long userId, Long sessionId) {
        SleepSession session = findOwnedSession(userId, sessionId);
        SleepMetrics metrics = metricsRepository.findBySessionId(sessionId)
            .orElseThrow(() -> new ResourceNotFoundException(
                "Report is not available for this sleep session."
            ));
        return toReportResponse(session, metrics);
    }

    @Transactional(readOnly = true)
    public HypnogramResponse getHypnogram(Long userId, Long sessionId) {
        SleepSession session = findOwnedSession(userId, sessionId);
        List<SessionEpoch> epochs = epochRepository.findBySessionIdOrderByEpochIndexAsc(sessionId);
        Map<Integer, EpochPrediction> predictions = predictionRepository
            .findBySessionIdOrderByEpochIndexAsc(sessionId)
            .stream()
            .collect(Collectors.toMap(
                EpochPrediction::getEpochIndex,
                Function.identity(),
                (first, second) -> second
            ));

        List<HypnogramEpochResponse> items = new ArrayList<>(epochs.size());
        for (SessionEpoch epoch : epochs) {
            EpochPrediction prediction = predictions.get(epoch.getEpochIndex());
            items.add(new HypnogramEpochResponse(
                epoch.getEpochIndex(),
                epoch.getHrMean(),
                epoch.getHrMin(),
                epoch.getHrMax(),
                epoch.getHrStd(),
                epoch.getSpo2Mean(),
                epoch.getSpo2Min(),
                epoch.getSpo2Max(),
                epoch.getSpo2Std(),
                epoch.getActivityMean(),
                epoch.getActivityStd(),
                epoch.getActivityMax(),
                epoch.getSkinTemp(),
                epoch.getSkinTempStd(),
                epoch.getRoomTemp(),
                epoch.getHumidity(),
                epoch.getNoiseDb(),
                epoch.getSnoreCount(),
                epoch.getLightLux(),
                epoch.getWristbandReceivedAt(),
                epoch.getHubReceivedAt(),
                prediction != null ? prediction.getStage() : null,
                prediction != null ? prediction.getConfidence() : null,
                prediction != null ? prediction.getApneaProbability() : null
            ));
        }
        return new HypnogramResponse(
            session.getId(),
            session.getStatus(),
            items.size(),
            items
        );
    }

    private SleepSession findOwnedSession(Long userId, Long sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));
    }

    private SessionReportResponse toReportResponse(SleepSession session, SleepMetrics metrics) {
        Map<String, Double> stageMinutes = new LinkedHashMap<>();
        stageMinutes.put("Wake", metrics.getWakeMinutes());
        stageMinutes.put("Light", metrics.getLightMinutes());
        stageMinutes.put("Deep", metrics.getDeepMinutes());
        stageMinutes.put("REM", metrics.getRemMinutes());

        Map<String, Double> stagePercentages = new LinkedHashMap<>();
        stagePercentages.put("Wake", metrics.getWakePct());
        stagePercentages.put("Light", metrics.getLightPct());
        stagePercentages.put("Deep", metrics.getDeepPct());
        stagePercentages.put("REM", metrics.getRemPct());

        boolean apneaDataAvailable = Boolean.TRUE.equals(metrics.getApneaDataAvailable());
        boolean hasEpochGaps = Boolean.TRUE.equals(metrics.getHasEpochGaps());
        ApneaAnalysisResponse apneaAnalysis = null;
        if (apneaDataAvailable && !hasEpochGaps) {
            apneaAnalysis = new ApneaAnalysisResponse(
                metrics.getApneaRiskLevel(),
                metrics.getEstimatedAhi(),
                metrics.getApneaEvents(),
                metrics.getApneaEpochs(),
                metrics.getApneaAvgProbability()
            );
        }

        List<String> warnings = metrics.getDataQualityWarnings() == null
            ? List.of()
            : metrics.getDataQualityWarnings();

        return new SessionReportResponse(
            session.getId(),
            session.getStatus(),
            session.getStartedAt(),
            session.getEndedAt(),
            metrics.getSleepScore(),
            metrics.getQualityLabel(),
            metrics.getStarRating(),
            metrics.getSleepEfficiency(),
            metrics.getTimeInBedMinutes(),
            metrics.getTotalSleepMinutes(),
            metrics.getAwakeMinutes(),
            metrics.getSleepOnsetMinutes(),
            metrics.getAwakenings(),
            metrics.getAvgHeartRate(),
            metrics.getMinHeartRate(),
            metrics.getMaxHeartRate(),
            metrics.getAvgSpo2(),
            metrics.getMinSpo2(),
            stageMinutes,
            stagePercentages,
            metrics.getStressScore(),
            metrics.getStressLevel(),
            metrics.getEmotionalState(),
            metrics.getStressIsEstimated(),
            apneaAnalysis,
            metrics.getPatternSummary(),
            metrics.getDisclaimer(),
            metrics.getSpo2DataAvailable(),
            metrics.getSpo2CoveragePct(),
            metrics.getApneaDataAvailable(),
            metrics.getSkinTempDataAvailable(),
            metrics.getHubDataAvailable(),
            metrics.getExpectedEpochs(),
            metrics.getEpochsAnalyzed(),
            metrics.getHasEpochGaps(),
            warnings
        );
    }
}
