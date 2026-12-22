package com.yasirkhan.sa.service;

import com.yasirkhan.sa.dto.HistorySummaryResponse;
import com.yasirkhan.sa.dto.HistoryTrendPointResponse;
import com.yasirkhan.sa.dto.PagedResponse;
import com.yasirkhan.sa.dto.SessionHistoryItemResponse;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepMetrics;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.exception.BadRequestException;
import com.yasirkhan.sa.repository.SleepMetricsRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HistoryService {

    private final SleepSessionRepository sessionRepository;
    private final SleepMetricsRepository metricsRepository;
    private final Clock clock;

    public HistoryService(
        SleepSessionRepository sessionRepository,
        SleepMetricsRepository metricsRepository,
        Clock clock
    ) {
        this.sessionRepository = sessionRepository;
        this.metricsRepository = metricsRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PagedResponse<SessionHistoryItemResponse> getSessions(Long userId, int page, int size) {
        if (page < 0) {
            throw new BadRequestException("page must be >= 0.");
        }
        if (size < 1 || size > 100) {
            throw new BadRequestException("size must be between 1 and 100.");
        }
        PageRequest pageable = PageRequest.of(
            page,
            size,
            Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"))
        );
        Page<SleepSession> result = sessionRepository.findByUserId(userId, pageable);
        Map<Long, SleepMetrics> metricsBySession = loadMetrics(
            result.getContent().stream().map(SleepSession::getId).toList()
        );
        List<SessionHistoryItemResponse> items = result.getContent().stream()
            .map(session -> toItem(session, metricsBySession.get(session.getId())))
            .toList();
        return new PagedResponse<>(
            items,
            result.getNumber(),
            result.getSize(),
            result.getTotalElements(),
            result.getTotalPages(),
            result.hasNext()
        );
    }

    @Transactional(readOnly = true)
    public HistorySummaryResponse getSummary(Long userId, String range) {
        String normalizedRange = range == null ? "" : range.trim().toLowerCase(Locale.ROOT);
        int days = switch (normalizedRange) {
            case "day" -> 1;
            case "week" -> 7;
            case "month" -> 30;
            default -> throw new BadRequestException("range must be one of: day, week, month.");
        };
        Instant to = clock.instant();
        Instant from = to.minus(days, ChronoUnit.DAYS);

        List<SleepSession> sessions = sessionRepository
            .findByUserIdAndStatusAndStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtAscIdAsc(
                userId,
                SessionStatus.COMPLETED,
                from,
                to
            );
        Map<Long, SleepMetrics> metricsBySession = loadMetrics(
            sessions.stream().map(SleepSession::getId).toList()
        );
        List<SleepMetrics> metrics = sessions.stream()
            .map(session -> metricsBySession.get(session.getId()))
            .filter(java.util.Objects::nonNull)
            .toList();

        List<HistoryTrendPointResponse> trend = sessions.stream()
            .map(session -> {
                SleepMetrics metric = metricsBySession.get(session.getId());
                return new HistoryTrendPointResponse(
                    session.getId(),
                    session.getStartedAt(),
                    metric != null ? metric.getSleepScore() : null,
                    metric != null ? metric.getSleepEfficiency() : null,
                    metric != null ? metric.getTotalSleepMinutes() : null,
                    metric != null ? metric.getTimeInBedMinutes() : null,
                    metric != null ? metric.getQualityLabel() : null
                );
            })
            .toList();

        return new HistorySummaryResponse(
            normalizedRange,
            from,
            to,
            sessions.size(),
            average(metrics, SleepMetrics::getSleepScore),
            average(metrics, SleepMetrics::getSleepEfficiency),
            average(metrics, SleepMetrics::getTotalSleepMinutes),
            average(metrics, SleepMetrics::getTimeInBedMinutes),
            average(metrics, SleepMetrics::getSleepOnsetMinutes),
            average(metrics, metric -> metric.getAwakenings() == null ? null : metric.getAwakenings().doubleValue()),
            average(metrics, SleepMetrics::getStressScore),
            average(metrics, SleepMetrics::getAvgHeartRate),
            average(metrics, SleepMetrics::getAvgSpo2),
            trend
        );
    }

    private Map<Long, SleepMetrics> loadMetrics(List<Long> sessionIds) {
        if (sessionIds.isEmpty()) {
            return Map.of();
        }
        return metricsRepository.findBySessionIdIn(sessionIds).stream()
            .collect(Collectors.toMap(
                metrics -> metrics.getSession().getId(),
                Function.identity(),
                (first, second) -> second
            ));
    }

    private SessionHistoryItemResponse toItem(SleepSession session, SleepMetrics metrics) {
        return new SessionHistoryItemResponse(
            session.getId(),
            session.getStatus(),
            session.getStartedAt(),
            session.getEndedAt(),
            session.getEpochCount() != null ? session.getEpochCount() : 0,
            session.getErrorMessage(),
            metrics != null ? metrics.getSleepScore() : null,
            metrics != null ? metrics.getQualityLabel() : null,
            metrics != null ? metrics.getStarRating() : null,
            metrics != null ? metrics.getSleepEfficiency() : null,
            metrics != null ? metrics.getTotalSleepMinutes() : null,
            metrics != null ? metrics.getSleepOnsetMinutes() : null,
            metrics != null ? metrics.getAwakenings() : null,
            metrics != null ? metrics.getAvgHeartRate() : null,
            metrics != null ? metrics.getAvgSpo2() : null,
            metrics != null ? metrics.getApneaDataAvailable() : null,
            metrics != null ? metrics.getHasEpochGaps() : null
        );
    }

    private Double average(List<SleepMetrics> metrics, Function<SleepMetrics, Double> extractor) {
        double sum = 0.0;
        int count = 0;
        for (SleepMetrics metric : metrics) {
            Double value = extractor.apply(metric);
            if (value != null) {
                sum += value;
                count++;
            }
        }
        if (count == 0) {
            return null;
        }
        return Math.round((sum / count) * 10.0) / 10.0;
    }
}
