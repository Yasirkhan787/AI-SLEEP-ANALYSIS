package com.yasirkhan.sa.scheduler;

import com.yasirkhan.sa.config.SessionTimingProperties;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import com.yasirkhan.sa.service.SessionAnalysisDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class WatchdogScheduler {

    private static final Logger log = LoggerFactory.getLogger(WatchdogScheduler.class);

    private final DeviceRepository deviceRepository;
    private final SleepSessionRepository sessionRepository;
    private final SessionTimingProperties timingProperties;
    private final SessionAnalysisDispatcher analysisDispatcher;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public WatchdogScheduler(
        DeviceRepository deviceRepository,
        SleepSessionRepository sessionRepository,
        SessionTimingProperties timingProperties,
        SessionAnalysisDispatcher analysisDispatcher,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.deviceRepository = deviceRepository;
        this.sessionRepository = sessionRepository;
        this.timingProperties = timingProperties;
        this.analysisDispatcher = analysisDispatcher;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${app.scheduler.watchdog-delay-ms:15000}")
    @Transactional
    public int markOfflineDevices() {
        Instant now = clock.instant();
        Instant cutoff = now.minusSeconds(timingProperties.getDeviceOfflineThresholdSec());
        int updated = deviceRepository.markStaleDevicesOffline(
            DeviceStatus.ONLINE, DeviceStatus.OFFLINE, cutoff, now
        );
        if (updated > 0) {
            log.info("Marked {} stale device(s) OFFLINE (cutoff={}).", updated, cutoff);
        }
        return updated;
    }

    @Scheduled(fixedDelayString = "${app.scheduler.watchdog-delay-ms:15000}")
    @Transactional
    public int markInterruptedSessions() {
        Instant now = clock.instant();
        Instant cutoff = now.minusSeconds(timingProperties.getNoDataInterruptThresholdSec());
        int updated = sessionRepository.markStaleMonitoringSessionsInterrupted(
            SessionStatus.MONITORING, SessionStatus.INTERRUPTED, cutoff, now
        );
        if (updated > 0) {
            log.info("Marked {} stale session(s) INTERRUPTED (cutoff={}).", updated, cutoff);
        }
        return updated;
    }

    @Scheduled(fixedDelayString = "${app.scheduler.watchdog-delay-ms:15000}")
    public int checkExpiredStopDrainWindows() {
        Instant now = clock.instant();
        Instant drainCutoff = now.minusSeconds(timingProperties.getStopDrainTimeoutSec());
        List<Long> readySessionIds = transactionTemplate.execute(status ->
            sessionRepository.findAnalyzingSessionsReadyForAnalysis(
                    SessionStatus.ANALYZING, drainCutoff
                ).stream()
                .map(SleepSession::getId)
                .toList()
        );
        if (readySessionIds == null) {
            throw new IllegalStateException("Stop-drain query transaction returned no result.");
        }
        int triggered = 0;
        for (Long sessionId : readySessionIds) {
            if (analysisDispatcher.dispatchOnce(sessionId)) {
                triggered++;
            }
        }
        return triggered;
    }
}
