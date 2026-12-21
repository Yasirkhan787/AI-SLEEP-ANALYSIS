package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.Device;
import com.yasirkhan.sa.entity.DeviceType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceRepository extends JpaRepository<Device, Long> {

    Optional<Device> findByDeviceUid(String deviceUid);

    Optional<Device> findByIdAndUserId(Long id, Long userId);

    List<Device> findByUserId(Long userId);

    List<Device> findByUserIdAndDeviceType(Long userId, DeviceType deviceType);

    boolean existsByDeviceUid(String deviceUid);
}
