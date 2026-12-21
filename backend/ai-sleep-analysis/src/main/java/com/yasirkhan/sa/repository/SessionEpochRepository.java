package com.yasirkhan.sa.repository;

import com.yasirkhan.sa.entity.SessionEpoch;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionEpochRepository extends JpaRepository<SessionEpoch, Long> {

    Optional<SessionEpoch> findBySessionIdAndEpochIndex(Long sessionId, Integer epochIndex);

    List<SessionEpoch> findBySessionIdOrderByEpochIndexAsc(Long sessionId);

    Optional<SessionEpoch> findFirstBySessionIdOrderByEpochIndexDesc(Long sessionId);

    long countBySessionId(Long sessionId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        value = """
            INSERT INTO session_epochs (
                session_id, epoch_index,
                hr_mean, hr_min, hr_max, hr_std,
                spo2_mean, spo2_min, spo2_max, spo2_std,
                activity_mean, activity_std, activity_max,
                skin_temp, skin_temp_std,
                wristband_received_at
            ) VALUES (
                :sessionId, :epochIndex,
                :hrMean, :hrMin, :hrMax, :hrStd,
                :spo2Mean, :spo2Min, :spo2Max, :spo2Std,
                :activityMean, :activityStd, :activityMax,
                :skinTemp, :skinTempStd,
                :receivedAt
            ) AS new_row
            ON DUPLICATE KEY UPDATE
                hr_mean = new_row.hr_mean,
                hr_min = new_row.hr_min,
                hr_max = new_row.hr_max,
                hr_std = new_row.hr_std,
                spo2_mean = new_row.spo2_mean,
                spo2_min = new_row.spo2_min,
                spo2_max = new_row.spo2_max,
                spo2_std = new_row.spo2_std,
                activity_mean = new_row.activity_mean,
                activity_std = new_row.activity_std,
                activity_max = new_row.activity_max,
                skin_temp = new_row.skin_temp,
                skin_temp_std = new_row.skin_temp_std,
                wristband_received_at = new_row.wristband_received_at
            """,
        nativeQuery = true
    )
    int upsertWristbandEpoch(
        @Param("sessionId") Long sessionId,
        @Param("epochIndex") Integer epochIndex,
        @Param("hrMean") Double hrMean,
        @Param("hrMin") Double hrMin,
        @Param("hrMax") Double hrMax,
        @Param("hrStd") Double hrStd,
        @Param("spo2Mean") Double spo2Mean,
        @Param("spo2Min") Double spo2Min,
        @Param("spo2Max") Double spo2Max,
        @Param("spo2Std") Double spo2Std,
        @Param("activityMean") Double activityMean,
        @Param("activityStd") Double activityStd,
        @Param("activityMax") Double activityMax,
        @Param("skinTemp") Double skinTemp,
        @Param("skinTempStd") Double skinTempStd,
        @Param("receivedAt") Instant receivedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        value = """
            INSERT INTO session_epochs (
                session_id, epoch_index,
                room_temp, humidity, noise_db, snore_count, light_lux,
                hub_received_at
            ) VALUES (
                :sessionId, :epochIndex,
                :roomTemp, :humidity, :noiseDb, :snoreCount, :lightLux,
                :receivedAt
            ) AS new_row
            ON DUPLICATE KEY UPDATE
                room_temp = new_row.room_temp,
                humidity = new_row.humidity,
                noise_db = new_row.noise_db,
                snore_count = new_row.snore_count,
                light_lux = new_row.light_lux,
                hub_received_at = new_row.hub_received_at
            """,
        nativeQuery = true
    )
    int upsertHubEpoch(
        @Param("sessionId") Long sessionId,
        @Param("epochIndex") Integer epochIndex,
        @Param("roomTemp") Double roomTemp,
        @Param("humidity") Double humidity,
        @Param("noiseDb") Double noiseDb,
        @Param("snoreCount") Integer snoreCount,
        @Param("lightLux") Double lightLux,
        @Param("receivedAt") Instant receivedAt
    );
}
