package com.yasirkhan.sa.service;

import com.yasirkhan.sa.config.SessionTimingProperties;
import com.yasirkhan.sa.dto.EpochSnapshotResponse;
import com.yasirkhan.sa.dto.LiveLatestResponse;
import com.yasirkhan.sa.dto.SessionResponse;
import com.yasirkhan.sa.dto.SessionStatusResponse;
import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceCommand;
import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.entity.SessionEpoch;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.exception.ConflictException;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import com.yasirkhan.sa.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SessionService {

    public static final Set<SessionStatus> ACTIVE_STATUSES = EnumSet.of(
        SessionStatus.CREATED,
        SessionStatus.MONITORING,
        SessionStatus.INTERRUPTED,
        SessionStatus.ANALYZING
    );

    private static final Set<SessionStatus> STOPPABLE_STATUSES = EnumSet.of(
        SessionStatus.CREATED,
        SessionStatus.MONITORING,
        SessionStatus.INTERRUPTED
    );

    private final SleepSessionRepository sessionRepository;
    private final SessionEpochRepository epochRepository;
    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final DeviceService deviceService;
    private final SessionAnalysisDispatcher analysisDispatcher;
    private final SessionTimingProperties timingProperties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public SessionService(
        SleepSessionRepository sessionRepository,
        SessionEpochRepository epochRepository,
        DeviceRepository deviceRepository,
        UserRepository userRepository,
        DeviceService deviceService,
        SessionAnalysisDispatcher analysisDispatcher,
        SessionTimingProperties timingProperties,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.sessionRepository = sessionRepository;
        this.epochRepository = epochRepository;
        this.deviceRepository = deviceRepository;
        this.userRepository = userRepository;
        this.deviceService = deviceService;
        this.analysisDispatcher = analysisDispatcher;
        this.timingProperties = timingProperties;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public SessionResponse startSession(Long userId) {
        Instant now = clock.instant();

        Optional<SleepSession> existingActive = sessionRepository
            .findFirstByUserIdAndStatusInOrderByStartedAtDesc(userId, ACTIVE_STATUSES);
        if (existingActive.isPresent()) {
            throw new ConflictException(
                "An active sleep session (id=" + existingActive.get().getId()
                    + ", status=" + existingActive.get().getStatus() + ") already exists."
            );
        }

        List<Device> devices = deviceRepository.findByUserId(userId);
        Optional<Device> wristbandOpt = findMostRecentOnlineByType(devices, DeviceType.WRISTBAND, now);
        Optional<Device> hubOpt = findMostRecentOnlineByType(devices, DeviceType.BEDSIDE_HUB, now);

        if (wristbandOpt.isEmpty() || hubOpt.isEmpty()) {
            String missing;
            if (wristbandOpt.isEmpty() && hubOpt.isEmpty()) {
                missing = "Both WRISTBAND and BEDSIDE_HUB";
            } else if (wristbandOpt.isEmpty()) {
                missing = "WRISTBAND";
            } else {
                missing = "BEDSIDE_HUB";
            }
            throw new ConflictException(
                missing + " must be online (heartbeat within "
                    + timingProperties.getDeviceOfflineThresholdSec() + " seconds) to start a session."
            );
        }

        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        SleepSession session = sessionRepository.saveAndFlush(SleepSession.builder()
            .user(user)
            .status(SessionStatus.CREATED)
            .startedAt(now)
            .epochCount(0)
            .createdAt(now)
            .updatedAt(now)
            .build());

        Device wristband = wristbandOpt.get();
        wristband.setPendingCommand(DeviceCommand.START);
        wristband.setPendingSession(session);
        wristband.setUpdatedAt(now);

        Device hub = hubOpt.get();
        hub.setPendingCommand(DeviceCommand.START);
        hub.setPendingSession(session);
        hub.setUpdatedAt(now);

        deviceRepository.saveAllAndFlush(List.of(wristband, hub));
        return toSessionResponse(session);
    }

    @Transactional(readOnly = true)
    public Optional<SessionResponse> getActiveSession(Long userId) {
        return sessionRepository
            .findFirstByUserIdAndStatusInOrderByStartedAtDesc(userId, ACTIVE_STATUSES)
            .map(this::toSessionResponse);
    }

    @Transactional(readOnly = true)
    public SessionStatusResponse getSessionStatus(Long userId, Long sessionId) {
        SleepSession session = findOwnedSession(userId, sessionId);
        return new SessionStatusResponse(
            session.getId(),
            session.getStatus(),
            session.getStartedAt(),
            session.getEndedAt(),
            session.getLastDataAt(),
            session.getWristbandLastSyncAt(),
            session.getHubLastSyncAt(),
            session.getWristbandStopAckAt(),
            session.getHubStopAckAt(),
            session.getEpochCount() != null ? session.getEpochCount() : 0,
            session.getErrorMessage(),
            timingProperties.getEpochDurationSec(),
            clock.instant()
        );
    }

    @Transactional(readOnly = true)
    public LiveLatestResponse getLiveLatest(Long userId, Long sessionId) {
        SleepSession session = findOwnedSession(userId, sessionId);
        EpochSnapshotResponse latest = epochRepository
            .findFirstBySessionIdOrderByEpochIndexDesc(sessionId)
            .map(this::toEpochSnapshot)
            .orElse(null);

        return new LiveLatestResponse(
            session.getId(),
            session.getStatus(),
            session.getEpochCount() != null ? session.getEpochCount() : 0,
            session.getLastDataAt(),
            latest,
            clock.instant()
        );
    }

    @Transactional
    public SessionResponse stopSession(Long userId, Long sessionId) {
        Instant now = clock.instant();
        SleepSession session = findOwnedSession(userId, sessionId);

        if (!STOPPABLE_STATUSES.contains(session.getStatus())) {
            throw new ConflictException(
                "Session cannot be stopped from status " + session.getStatus() + "."
            );
        }

        session.setStatus(SessionStatus.ANALYZING);
        session.setEndedAt(now);
        session.setUpdatedAt(now);
        SleepSession saved = sessionRepository.saveAndFlush(session);

        queueStopForSessionDevices(userId, saved, now);
        return toSessionResponse(saved);
    }

    @Transactional
    public SessionResponse cancelSession(Long userId, Long sessionId) {
        Instant now = clock.instant();
        SleepSession session = findOwnedSession(userId, sessionId);

        if (!ACTIVE_STATUSES.contains(session.getStatus())) {
            throw new ConflictException(
                "Session cannot be cancelled from status " + session.getStatus() + "."
            );
        }

        SessionStatus previousStatus = session.getStatus();
        session.setStatus(SessionStatus.CANCELLED);
        if (session.getEndedAt() == null) {
            session.setEndedAt(now);
        }
        session.setUpdatedAt(now);
        SleepSession saved = sessionRepository.saveAndFlush(session);

        if (previousStatus == SessionStatus.CREATED) {
            List<Device> assigned = deviceRepository.findByPendingSessionId(sessionId);
            for (Device device : assigned) {
                if (device.getUser().getId().equals(userId)) {
                    device.setPendingCommand(null);
                    device.setPendingSession(null);
                    device.setUpdatedAt(now);
                }
            }
            if (!assigned.isEmpty()) {
                deviceRepository.saveAllAndFlush(assigned);
            }
        } else {
            queueStopForSessionDevices(userId, saved, now);
        }

        return toSessionResponse(saved);
    }

    public SessionResponse reanalyzeSession(Long userId, Long sessionId) {
        SessionResponse response = transactionTemplate.execute(status -> {
            Instant now = clock.instant();
            SleepSession session = findOwnedSession(userId, sessionId);
            SessionStatus currentStatus = session.getStatus();
            if (currentStatus == SessionStatus.CANCELLED || ACTIVE_STATUSES.contains(currentStatus)) {
                throw new ConflictException(
                    "Session cannot be reanalyzed from status " + currentStatus + "."
                );
            }

            analysisDispatcher.reset(sessionId);
            session.setStatus(SessionStatus.ANALYZING);
            session.setErrorMessage(null);
            session.setUpdatedAt(now);
            SleepSession saved = sessionRepository.saveAndFlush(session);
            return toSessionResponse(saved);
        });
        if (response == null) {
            throw new IllegalStateException("Reanalyze transaction returned no result.");
        }
        analysisDispatcher.dispatchOnce(sessionId);
        return response;
    }

    private void queueStopForSessionDevices(Long userId, SleepSession session, Instant now) {
        Map<Long, Device> targets = new LinkedHashMap<>();

        for (Device device : deviceRepository.findByPendingSessionId(session.getId())) {
            if (device.getUser().getId().equals(userId)) {
                targets.put(device.getId(), device);
            }
        }

        List<Device> userDevices = deviceRepository.findByUserId(userId);
        boolean hasWristband = targets.values().stream()
            .anyMatch(d -> d.getDeviceType() == DeviceType.WRISTBAND);
        boolean hasHub = targets.values().stream()
            .anyMatch(d -> d.getDeviceType() == DeviceType.BEDSIDE_HUB);

        if (!hasWristband) {
            findBestUnitForCommand(userDevices, DeviceType.WRISTBAND, now)
                .ifPresent(d -> targets.put(d.getId(), d));
        }
        if (!hasHub) {
            findBestUnitForCommand(userDevices, DeviceType.BEDSIDE_HUB, now)
                .ifPresent(d -> targets.put(d.getId(), d));
        }

        for (Device device : targets.values()) {
            device.setPendingCommand(DeviceCommand.STOP);
            device.setPendingSession(session);
            device.setUpdatedAt(now);
        }
        if (!targets.isEmpty()) {
            deviceRepository.saveAllAndFlush(List.copyOf(targets.values()));
        }
    }

    private Optional<Device> findMostRecentOnlineByType(List<Device> devices, DeviceType type, Instant now) {
        return devices.stream()
            .filter(d -> d.getDeviceType() == type && deviceService.isEffectivelyOnline(d, now))
            .max(Comparator.comparing(Device::getLastSeenAt, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private Optional<Device> findBestUnitForCommand(List<Device> devices, DeviceType type, Instant now) {
        Optional<Device> online = findMostRecentOnlineByType(devices, type, now);
        if (online.isPresent()) {
            return online;
        }
        return devices.stream()
            .filter(d -> d.getDeviceType() == type)
            .max(Comparator.comparing(Device::getLastSeenAt, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private SleepSession findOwnedSession(Long userId, Long sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));
    }

    private SessionResponse toSessionResponse(SleepSession session) {
        return new SessionResponse(
            session.getId(),
            session.getStatus(),
            session.getStartedAt(),
            session.getEndedAt(),
            session.getLastDataAt(),
            session.getWristbandLastSyncAt(),
            session.getHubLastSyncAt(),
            session.getWristbandStopAckAt(),
            session.getHubStopAckAt(),
            session.getEpochCount() != null ? session.getEpochCount() : 0,
            session.getErrorMessage(),
            session.getCreatedAt(),
            session.getUpdatedAt()
        );
    }

    private EpochSnapshotResponse toEpochSnapshot(SessionEpoch epoch) {
        return new EpochSnapshotResponse(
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
            epoch.getHubReceivedAt()
        );
    }
}
