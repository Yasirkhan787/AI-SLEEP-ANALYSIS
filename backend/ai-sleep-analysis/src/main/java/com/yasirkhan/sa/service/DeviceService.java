package com.yasirkhan.sa.service;

import com.yasirkhan.sa.config.SessionTimingProperties;
import com.yasirkhan.sa.dto.DeviceReadinessResponse;
import com.yasirkhan.sa.dto.DeviceResponse;
import com.yasirkhan.sa.dto.PairDeviceRequest;
import com.yasirkhan.sa.dto.PairDeviceResponse;
import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import com.yasirkhan.sa.entity.User;
import com.yasirkhan.sa.exception.ConflictException;
import com.yasirkhan.sa.exception.ResourceNotFoundException;
import com.yasirkhan.sa.repository.DeviceRepository;
import com.yasirkhan.sa.repository.UserRepository;
import com.yasirkhan.sa.security.TokenHashingService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceService {

    public static final long ONLINE_THRESHOLD_SECONDS = 45L;

    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final TokenHashingService tokenHashingService;
    private final SessionTimingProperties timingProperties;
    private final Clock clock;

    public DeviceService(
        DeviceRepository deviceRepository,
        UserRepository userRepository,
        TokenHashingService tokenHashingService,
        SessionTimingProperties timingProperties,
        Clock clock
    ) {
        this.deviceRepository = deviceRepository;
        this.userRepository = userRepository;
        this.tokenHashingService = tokenHashingService;
        this.timingProperties = timingProperties;
        this.clock = clock;
    }

    @Transactional
    public PairDeviceResponse pairDevice(Long userId, PairDeviceRequest request) {
        String normalizedUid = request.deviceUid().trim();
        if (deviceRepository.existsByDeviceUid(normalizedUid)) {
            throw new ConflictException("A device with UID '" + normalizedUid + "' is already paired.");
        }

        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        String rawDeviceKey = tokenHashingService.generateOpaqueToken();
        String keyHash = tokenHashingService.sha256Hex(rawDeviceKey);

        Device device = Device.builder()
            .user(user)
            .deviceUid(normalizedUid)
            .deviceType(request.deviceType())
            .label(trimToNull(request.label()))
            .firmwareVersion(trimToNull(request.firmwareVersion()))
            .keyHash(keyHash)
            .status(DeviceStatus.OFFLINE)
            .build();

        Device saved = deviceRepository.saveAndFlush(device);
        return new PairDeviceResponse(
            saved.getId(),
            saved.getDeviceUid(),
            saved.getDeviceType(),
            saved.getLabel(),
            saved.getFirmwareVersion(),
            saved.getStatus(),
            rawDeviceKey,
            saved.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<DeviceResponse> listDevices(Long userId) {
        Instant now = clock.instant();
        return deviceRepository.findByUserId(userId).stream()
            .map(device -> toDeviceResponse(device, now))
            .toList();
    }

    @Transactional(readOnly = true)
    public DeviceReadinessResponse checkReadiness(Long userId) {
        Instant now = clock.instant();
        List<Device> devices = deviceRepository.findByUserId(userId);
        long thresholdSeconds = timingProperties.getDeviceOfflineThresholdSec();

        int pairedWristbands = 0;
        int pairedBedsideHubs = 0;
        boolean wristbandOnline = false;
        boolean bedsideHubOnline = false;

        for (Device device : devices) {
            boolean online = isEffectivelyOnline(device, now);
            if (device.getDeviceType() == DeviceType.WRISTBAND) {
                pairedWristbands++;
                if (online) {
                    wristbandOnline = true;
                }
            } else if (device.getDeviceType() == DeviceType.BEDSIDE_HUB) {
                pairedBedsideHubs++;
                if (online) {
                    bedsideHubOnline = true;
                }
            }
        }

        return new DeviceReadinessResponse(
            wristbandOnline && bedsideHubOnline,
            wristbandOnline,
            bedsideHubOnline,
            pairedWristbands,
            pairedBedsideHubs,
            thresholdSeconds,
            now
        );
    }

    @Transactional
    public void deleteDevice(Long userId, Long deviceId) {
        Device device = deviceRepository.findByIdAndUserId(deviceId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Device not found."));
        deviceRepository.delete(device);
        deviceRepository.flush();
    }

    private DeviceResponse toDeviceResponse(Device device, Instant now) {
        DeviceStatus effectiveStatus = isEffectivelyOnline(device, now)
            ? DeviceStatus.ONLINE
            : DeviceStatus.OFFLINE;

        return new DeviceResponse(
            device.getId(),
            device.getDeviceUid(),
            device.getDeviceType(),
            device.getLabel(),
            effectiveStatus,
            device.getFirmwareVersion(),
            device.getBatteryPct(),
            device.getSignalRssi(),
            device.getLastSeenAt(),
            device.getCreatedAt(),
            device.getUpdatedAt()
        );
    }

    public boolean isEffectivelyOnline(Device device, Instant now) {
        if (device.getStatus() != DeviceStatus.ONLINE || device.getLastSeenAt() == null) {
            return false;
        }
        Instant cutoff = now.minusSeconds(timingProperties.getDeviceOfflineThresholdSec());
        return !device.getLastSeenAt().isBefore(cutoff);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
