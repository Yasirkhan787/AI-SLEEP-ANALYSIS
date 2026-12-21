package com.yasirkhan.sa.service;

import com.yasirkhan.sa.config.SessionTimingProperties;
import com.yasirkhan.sa.dto.DeviceAckRequest;
import com.yasirkhan.sa.dto.DeviceAckResponse;
import com.yasirkhan.sa.dto.DeviceCommandResponse;
import com.yasirkhan.sa.dto.IotHeartbeatRequest;
import com.yasirkhan.sa.dto.IotHeartbeatResponse;
import com.yasirkhan.sa.dto.TelemetryIngestResponse;
import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceCommand;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.entity.InvalidReadingLog;
import com.yasirkhan.sa.entity.SessionStatus;
import com.yasirkhan.sa.entity.SleepSession;
import com.yasirkhan.sa.exception.BadRequestException;
import com.yasirkhan.sa.exception.ConflictException;
import com.yasirkhan.sa.exception.ForbiddenException;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.InvalidReadingLogRepository;
import com.yasirkhan.sa.repository.SessionEpochRepository;
import com.yasirkhan.sa.repository.SleepSessionRepository;
import com.yasirkhan.sa.security.AuthenticatedDevice;
import com.yasirkhan.sa.service.TelemetryValidationService.InvalidField;
import com.yasirkhan.sa.service.TelemetryValidationService.ValidatedHubEpoch;
import com.yasirkhan.sa.service.TelemetryValidationService.ValidatedWristbandEpoch;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class IotService {

    private final DeviceRepository deviceRepository;
    private final SleepSessionRepository sessionRepository;
    private final SessionEpochRepository epochRepository;
    private final InvalidReadingLogRepository invalidReadingLogRepository;
    private final TelemetryValidationService validationService;
    private final SessionAnalysisDispatcher analysisDispatcher;
    private final SessionTimingProperties timingProperties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public IotService(
        DeviceRepository deviceRepository,
        SleepSessionRepository sessionRepository,
        SessionEpochRepository epochRepository,
        InvalidReadingLogRepository invalidReadingLogRepository,
        TelemetryValidationService validationService,
        SessionAnalysisDispatcher analysisDispatcher,
        SessionTimingProperties timingProperties,
        PlatformTransactionManager transactionManager,
        Clock clock
    ) {
        this.deviceRepository = deviceRepository;
        this.sessionRepository = sessionRepository;
        this.epochRepository = epochRepository;
        this.invalidReadingLogRepository = invalidReadingLogRepository;
        this.validationService = validationService;
        this.analysisDispatcher = analysisDispatcher;
        this.timingProperties = timingProperties;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public IotHeartbeatResponse heartbeat(AuthenticatedDevice authDevice, IotHeartbeatRequest request) {
        Instant now = clock.instant();
        Device device = deviceRepository.findWithPendingSessionById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        if (request != null) {
            if (request.batteryPct() != null) {
                device.setBatteryPct(request.batteryPct());
            }
            if (request.signalRssi() != null) {
                device.setSignalRssi(request.signalRssi());
            }
            if (request.firmwareVersion() != null && !request.firmwareVersion().isBlank()) {
                device.setFirmwareVersion(request.firmwareVersion().trim());
            }
        }
        device.setStatus(DeviceStatus.ONLINE);
        device.setLastSeenAt(now);
        device.setUpdatedAt(now);
        deviceRepository.saveAndFlush(device);

        SleepSession pendingSession = device.getPendingSession();
        return new IotHeartbeatResponse(
            now,
            device.getPendingCommand(),
            pendingSession != null ? pendingSession.getId() : null,
            pendingSession != null ? pendingSession.getStartedAt() : null,
            timingProperties.getEpochDurationSec()
        );
    }

    @Transactional(readOnly = true)
    public DeviceCommandResponse getCommand(AuthenticatedDevice authDevice, String pathUid) {
        verifyPathUid(authDevice, pathUid);
        Device device = deviceRepository.findWithPendingSessionById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        SleepSession pendingSession = device.getPendingSession();
        return new DeviceCommandResponse(
            device.getDeviceUid(),
            device.getPendingCommand(),
            pendingSession != null ? pendingSession.getId() : null,
            pendingSession != null ? pendingSession.getStartedAt() : null,
            timingProperties.getEpochDurationSec(),
            clock.instant()
        );
    }

    public DeviceAckResponse ackCommand(AuthenticatedDevice authDevice, String pathUid, DeviceAckRequest request) {
        AckCommandResult result = transactionTemplate.execute(status ->
            ackCommandInTransaction(authDevice, pathUid, request)
        );
        if (result == null) {
            throw new IllegalStateException("Acknowledgement transaction returned no result.");
        }
        if (result.dispatchAnalysis()) {
            analysisDispatcher.dispatchOnce(result.response().sessionId());
        }
        return result.response();
    }

    private AckCommandResult ackCommandInTransaction(
        AuthenticatedDevice authDevice,
        String pathUid,
        DeviceAckRequest request
    ) {
        verifyPathUid(authDevice, pathUid);
        Instant now = clock.instant();

        Device device = deviceRepository.findWithPendingSessionById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        SleepSession session = sessionRepository.findByIdAndUserId(request.sessionId(), authDevice.userId())
            .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));

        // Clear matching pending command/session (idempotent if already cleared).
        Long pendingSessionId = device.getPendingSession() != null ? device.getPendingSession().getId() : null;
        if (device.getPendingCommand() == request.command()
            && (pendingSessionId == null || pendingSessionId.equals(session.getId()))) {
            device.setPendingCommand(null);
            device.setPendingSession(null);
        }
        device.setStatus(DeviceStatus.ONLINE);
        device.setLastSeenAt(now);
        device.setUpdatedAt(now);
        deviceRepository.saveAndFlush(device);

        boolean dispatchAnalysis = false;
        if (request.command() == DeviceCommand.START) {
            if (session.getStatus() == SessionStatus.CREATED) {
                session.setStatus(SessionStatus.MONITORING);
            }
            stampUnitSync(session, authDevice.deviceType(), now);
            session.setUpdatedAt(now);
            sessionRepository.saveAndFlush(session);
        } else if (request.command() == DeviceCommand.STOP) {
            // Stamp per-unit stop-ack time idempotently (keep original timestamp on retry).
            if (authDevice.deviceType() == DeviceType.WRISTBAND && session.getWristbandStopAckAt() == null) {
                session.setWristbandStopAckAt(now);
            } else if (authDevice.deviceType() == DeviceType.BEDSIDE_HUB && session.getHubStopAckAt() == null) {
                session.setHubStopAckAt(now);
            }
            session.setUpdatedAt(now);
            sessionRepository.saveAndFlush(session);

            if (session.getStatus() == SessionStatus.ANALYZING
                && session.getWristbandStopAckAt() != null
                && session.getHubStopAckAt() != null) {
                dispatchAnalysis = true;
            }
        }

        return new AckCommandResult(
            new DeviceAckResponse(
                device.getDeviceUid(),
                request.command(),
                session.getId(),
                session.getStatus(),
                now
            ),
            dispatchAnalysis
        );
    }

    private record AckCommandResult(DeviceAckResponse response, boolean dispatchAnalysis) {}

    @Transactional
    public TelemetryIngestResponse ingestWristband(AuthenticatedDevice authDevice, JsonNode payload) {
        ValidatedWristbandEpoch validated = validationService.validateWristbandEpoch(payload, authDevice.deviceType());
        return persistWristbandEpochs(authDevice, List.of(validated));
    }

    @Transactional
    public TelemetryIngestResponse ingestHub(AuthenticatedDevice authDevice, JsonNode payload) {
        ValidatedHubEpoch validated = validationService.validateHubEpoch(payload, authDevice.deviceType());
        return persistHubEpochs(authDevice, List.of(validated));
    }

    @Transactional
    public TelemetryIngestResponse ingestBatch(AuthenticatedDevice authDevice, JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw new BadRequestException("Batch telemetry payload must be a JSON object.");
        }

        JsonNode wristbandNode = payload.get("wristband");
        JsonNode hubNode = payload.get("hub");

        boolean hasWristband = wristbandNode != null && !wristbandNode.isNull()
            && (!wristbandNode.isArray() || !wristbandNode.isEmpty());
        boolean hasHub = hubNode != null && !hubNode.isNull()
            && (!hubNode.isArray() || !hubNode.isEmpty());

        if (authDevice.deviceType() == DeviceType.WRISTBAND && hasHub) {
            throw new ForbiddenException("WRISTBAND device cannot submit hub batch telemetry.");
        }
        if (authDevice.deviceType() == DeviceType.BEDSIDE_HUB && hasWristband) {
            throw new ForbiddenException("BEDSIDE_HUB device cannot submit wristband batch telemetry.");
        }

        if (!hasWristband && !hasHub) {
            throw new BadRequestException("Batch telemetry must contain at least one epoch.");
        }

        if (authDevice.deviceType() == DeviceType.WRISTBAND) {
            if (!wristbandNode.isArray()) {
                throw new BadRequestException("'wristband' must be a JSON array.");
            }
            List<ValidatedWristbandEpoch> epochs = new ArrayList<>();
            for (JsonNode item : wristbandNode) {
                epochs.add(validationService.validateWristbandEpoch(item, authDevice.deviceType()));
            }
            return persistWristbandEpochs(authDevice, epochs);
        } else {
            if (!hubNode.isArray()) {
                throw new BadRequestException("'hub' must be a JSON array.");
            }
            List<ValidatedHubEpoch> epochs = new ArrayList<>();
            for (JsonNode item : hubNode) {
                epochs.add(validationService.validateHubEpoch(item, authDevice.deviceType()));
            }
            return persistHubEpochs(authDevice, epochs);
        }
    }

    private TelemetryIngestResponse persistWristbandEpochs(
        AuthenticatedDevice authDevice,
        List<ValidatedWristbandEpoch> epochs
    ) {
        Instant now = clock.instant();
        Long sessionId = requireSingleSessionId(epochs.stream().map(ValidatedWristbandEpoch::sessionId).toList());
        SleepSession session = requireOwnedAcceptableSession(authDevice.userId(), sessionId, now);
        Device device = deviceRepository.findById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        int invalidFieldCount = 0;
        for (ValidatedWristbandEpoch epoch : epochs) {
            for (InvalidField bad : epoch.invalidFields()) {
                invalidReadingLogRepository.save(InvalidReadingLog.builder()
                    .session(session)
                    .device(device)
                    .epochIndex(epoch.epochIndex())
                    .reason(bad.reason())
                    .rawJson(epoch.rawJson())
                    .createdAt(now)
                    .build());
                invalidFieldCount++;
            }
        }
        invalidReadingLogRepository.flush();

        // Native MySQL 8.4 row-alias UPSERT (clears Hibernate persistence context).
        for (ValidatedWristbandEpoch epoch : epochs) {
            epochRepository.upsertWristbandEpoch(
                sessionId,
                epoch.epochIndex(),
                epoch.hrMean(), epoch.hrMin(), epoch.hrMax(), epoch.hrStd(),
                epoch.spo2Mean(), epoch.spo2Min(), epoch.spo2Max(), epoch.spo2Std(),
                epoch.activityMean(), epoch.activityStd(), epoch.activityMax(),
                epoch.skinTemp(), epoch.skinTempStd(),
                now
            );
        }

        return refreshSessionAndDeviceAfterUpsert(
            authDevice, sessionId, epochs.size(), invalidFieldCount, now
        );
    }

    private TelemetryIngestResponse persistHubEpochs(
        AuthenticatedDevice authDevice,
        List<ValidatedHubEpoch> epochs
    ) {
        Instant now = clock.instant();
        Long sessionId = requireSingleSessionId(epochs.stream().map(ValidatedHubEpoch::sessionId).toList());
        SleepSession session = requireOwnedAcceptableSession(authDevice.userId(), sessionId, now);
        Device device = deviceRepository.findById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        int invalidFieldCount = 0;
        for (ValidatedHubEpoch epoch : epochs) {
            for (InvalidField bad : epoch.invalidFields()) {
                invalidReadingLogRepository.save(InvalidReadingLog.builder()
                    .session(session)
                    .device(device)
                    .epochIndex(epoch.epochIndex())
                    .reason(bad.reason())
                    .rawJson(epoch.rawJson())
                    .createdAt(now)
                    .build());
                invalidFieldCount++;
            }
        }
        invalidReadingLogRepository.flush();

        // Native MySQL 8.4 row-alias UPSERT (clears Hibernate persistence context).
        for (ValidatedHubEpoch epoch : epochs) {
            epochRepository.upsertHubEpoch(
                sessionId,
                epoch.epochIndex(),
                epoch.roomTemp(),
                epoch.humidity(),
                epoch.noiseDb(),
                epoch.snoreCount(),
                epoch.lightLux(),
                now
            );
        }

        return refreshSessionAndDeviceAfterUpsert(
            authDevice, sessionId, epochs.size(), invalidFieldCount, now
        );
    }

    /**
     * Re-fetches managed entities because {@code SessionEpochRepository.upsert*} uses
     * {@code @Modifying(clearAutomatically = true, flushAutomatically = true)}.
     */
    private TelemetryIngestResponse refreshSessionAndDeviceAfterUpsert(
        AuthenticatedDevice authDevice,
        Long sessionId,
        int acceptedCount,
        int invalidFieldCount,
        Instant now
    ) {
        SleepSession session = sessionRepository.findById(sessionId)
            .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));
        Device device = deviceRepository.findById(authDevice.id())
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));

        int exactEpochCount = (int) epochRepository.countBySessionId(sessionId);
        session.setEpochCount(exactEpochCount);
        session.setLastDataAt(now);
        stampUnitSync(session, authDevice.deviceType(), now);
        if (session.getStatus() == SessionStatus.INTERRUPTED) {
            session.setStatus(SessionStatus.MONITORING);
        }
        session.setUpdatedAt(now);
        sessionRepository.saveAndFlush(session);

        device.setStatus(DeviceStatus.ONLINE);
        device.setLastSeenAt(now);
        device.setUpdatedAt(now);
        deviceRepository.saveAndFlush(device);

        return new TelemetryIngestResponse(
            acceptedCount,
            invalidFieldCount,
            session.getId(),
            session.getStatus(),
            exactEpochCount,
            now
        );
    }

    private Long requireSingleSessionId(List<Long> sessionIds) {
        Long first = sessionIds.get(0);
        for (Long id : sessionIds) {
            if (!first.equals(id)) {
                throw new BadRequestException("All epochs in a batch must belong to the same sessionId.");
            }
        }
        return first;
    }

    private SleepSession requireOwnedAcceptableSession(Long userId, Long sessionId, Instant now) {
        SleepSession session = sessionRepository.findByIdAndUserId(sessionId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Sleep session not found."));

        SessionStatus status = session.getStatus();
        if (status == SessionStatus.CREATED
            || status == SessionStatus.MONITORING
            || status == SessionStatus.INTERRUPTED) {
            return session;
        }
        if (status == SessionStatus.ANALYZING) {
            boolean bothAcked = session.getWristbandStopAckAt() != null && session.getHubStopAckAt() != null;
            boolean drainExpired = session.getEndedAt() != null
                && now.isAfter(session.getEndedAt().plusSeconds(timingProperties.getStopDrainTimeoutSec()));
            if (!bothAcked && !drainExpired) {
                return session;
            }
            throw new ConflictException(
                "Session stop drain window has closed and no longer accepts telemetry."
            );
        }
        throw new ConflictException(
            "Session in status " + status + " does not accept telemetry."
        );
    }

    private void stampUnitSync(SleepSession session, DeviceType deviceType, Instant now) {
        if (deviceType == DeviceType.WRISTBAND) {
            session.setWristbandLastSyncAt(now);
        } else if (deviceType == DeviceType.BEDSIDE_HUB) {
            session.setHubLastSyncAt(now);
        }
    }

    private void verifyPathUid(AuthenticatedDevice authDevice, String pathUid) {
        if (pathUid == null || !authDevice.deviceUid().equals(pathUid.trim())) {
            throw new ForbiddenException("Device UID in path does not match authenticated device.");
        }
    }
}
