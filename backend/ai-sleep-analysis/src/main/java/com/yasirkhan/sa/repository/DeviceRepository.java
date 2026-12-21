package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceStatus;
import com.yasirkhan.sa.entity.DeviceType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<Device, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<Device> findByDeviceUid(String deviceUid);

    Optional<Device> findByIdAndUserId(Long id, Long userId);

    List<Device> findByUserId(Long userId);

    List<Device> findByUserIdAndDeviceType(Long userId, DeviceType deviceType);

    List<Device> findByPendingSessionId(Long sessionId);

    @EntityGraph(attributePaths = "pendingSession")
    Optional<Device> findWithPendingSessionById(Long id);

    @EntityGraph(attributePaths = "pendingSession")
    Optional<Device> findWithPendingSessionByDeviceUid(String deviceUid);

    boolean existsByDeviceUid(String deviceUid);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Device d
        SET d.status = :offlineStatus, d.updatedAt = :now
        WHERE d.status = :onlineStatus
          AND (d.lastSeenAt IS NULL OR d.lastSeenAt < :cutoff)
        """)
    int markStaleDevicesOffline(
        @Param("onlineStatus") DeviceStatus onlineStatus,
        @Param("offlineStatus") DeviceStatus offlineStatus,
        @Param("cutoff") Instant cutoff,
        @Param("now") Instant now
    );
}
