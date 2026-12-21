-- AI Sleep Analysis Phase 2 - Initial Schema (MySQL 8.4, UTC)
-- All timestamps are stored in UTC as DATETIME(6).
-- Sensor-derived and ML apnea fields are nullable to preserve truthfulness.

CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    target_sleep_minutes INT NOT NULL DEFAULT 480,
    timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sleep_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    started_at DATETIME(6) NOT NULL,
    ended_at DATETIME(6) NULL,
    last_data_at DATETIME(6) NULL,
    wristband_last_sync_at DATETIME(6) NULL,
    hub_last_sync_at DATETIME(6) NULL,
    wristband_stop_ack_at DATETIME(6) NULL,
    hub_stop_ack_at DATETIME(6) NULL,
    epoch_count INT NOT NULL DEFAULT 0,
    error_message VARCHAR(1000) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_sessions_user_started (user_id, started_at DESC),
    KEY idx_sessions_user_status (user_id, status),
    CONSTRAINT fk_sleep_sessions_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE refresh_tokens (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    token_hash CHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_refresh_tokens_token_hash UNIQUE (token_hash),
    KEY idx_refresh_tokens_user (user_id),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE devices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    device_uid VARCHAR(100) NOT NULL,
    device_type VARCHAR(20) NOT NULL,
    label VARCHAR(100) NULL,
    key_hash CHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OFFLINE',
    pending_command VARCHAR(20) NULL,
    pending_session_id BIGINT NULL,
    firmware_version VARCHAR(50) NULL,
    battery_pct INT NULL,
    signal_rssi INT NULL,
    last_seen_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_devices_uid UNIQUE (device_uid),
    KEY idx_devices_user (user_id),
    KEY idx_devices_user_type (user_id, device_type),
    CONSTRAINT fk_devices_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_devices_pending_session FOREIGN KEY (pending_session_id) REFERENCES sleep_sessions (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE session_epochs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    session_id BIGINT NOT NULL,
    epoch_index INT NOT NULL,
    -- Wristband fields (all nullable)
    hr_mean DOUBLE NULL,
    hr_min DOUBLE NULL,
    hr_max DOUBLE NULL,
    hr_std DOUBLE NULL,
    spo2_mean DOUBLE NULL,
    spo2_min DOUBLE NULL,
    spo2_max DOUBLE NULL,
    spo2_std DOUBLE NULL,
    activity_mean DOUBLE NULL,
    activity_std DOUBLE NULL,
    activity_max DOUBLE NULL,
    skin_temp DOUBLE NULL,
    skin_temp_std DOUBLE NULL,
    -- Bedside hub fields (all nullable)
    room_temp DOUBLE NULL,
    humidity DOUBLE NULL,
    noise_db DOUBLE NULL,
    snore_count INT NULL,
    light_lux DOUBLE NULL,
    -- Per-unit received timestamps (UTC)
    wristband_received_at DATETIME(6) NULL,
    hub_received_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_session_epochs_session_epoch UNIQUE (session_id, epoch_index),
    CONSTRAINT chk_session_epochs_epoch_index CHECK (epoch_index >= 0),
    CONSTRAINT fk_session_epochs_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE invalid_reading_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    session_id BIGINT NULL,
    device_id BIGINT NULL,
    epoch_index INT NULL,
    reason VARCHAR(500) NOT NULL,
    raw_json JSON NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_invalid_reading_logs_session (session_id),
    KEY idx_invalid_reading_logs_device (device_id),
    CONSTRAINT fk_invalid_reading_logs_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE SET NULL,
    CONSTRAINT fk_invalid_reading_logs_device FOREIGN KEY (device_id) REFERENCES devices (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sleep_metrics (
    id BIGINT NOT NULL AUTO_INCREMENT,
    session_id BIGINT NOT NULL,
    -- Overall score and sleep timing (analysis.py)
    sleep_score DOUBLE NULL,
    quality_label VARCHAR(32) NULL,
    star_rating DOUBLE NULL,
    sleep_efficiency DOUBLE NULL,
    time_in_bed_minutes DOUBLE NULL,
    total_sleep_minutes DOUBLE NULL,
    awake_minutes DOUBLE NULL,
    sleep_onset_minutes DOUBLE NULL,
    awakenings INT NULL,
    -- Sensor-derived HR / SpO2 stats (strictly from real non-null epochs)
    avg_heart_rate DOUBLE NULL,
    min_heart_rate DOUBLE NULL,
    max_heart_rate DOUBLE NULL,
    avg_spo2 DOUBLE NULL,
    min_spo2 DOUBLE NULL,
    -- 4-stage durations and percentages (Wake, Light, Deep, REM)
    wake_minutes DOUBLE NULL,
    light_minutes DOUBLE NULL,
    deep_minutes DOUBLE NULL,
    rem_minutes DOUBLE NULL,
    wake_pct DOUBLE NULL,
    light_pct DOUBLE NULL,
    deep_pct DOUBLE NULL,
    rem_pct DOUBLE NULL,
    -- Stress / emotional state estimate
    stress_score DOUBLE NULL,
    stress_level VARCHAR(32) NULL,
    emotional_state VARCHAR(32) NULL,
    stress_is_estimated BOOLEAN NOT NULL DEFAULT TRUE,
    -- Apnea analysis (all NULL when spo2_coverage_pct < 50.0)
    apnea_risk_level VARCHAR(16) NULL,
    estimated_ahi DOUBLE NULL,
    apnea_events INT NULL,
    apnea_epochs INT NULL,
    apnea_avg_probability DOUBLE NULL,
    -- Truthfulness and coverage metadata (§7, §11)
    spo2_data_available BOOLEAN NOT NULL DEFAULT FALSE,
    spo2_coverage_pct DOUBLE NOT NULL DEFAULT 0.0,
    apnea_data_available BOOLEAN NOT NULL DEFAULT FALSE,
    skin_temp_data_available BOOLEAN NOT NULL DEFAULT FALSE,
    hub_data_available BOOLEAN NOT NULL DEFAULT FALSE,
    expected_epochs INT NOT NULL DEFAULT 0,
    epochs_analyzed INT NOT NULL DEFAULT 0,
    has_epoch_gaps BOOLEAN NOT NULL DEFAULT FALSE,
    data_quality_warnings JSON NULL,
    -- Summary and wellness disclaimer
    pattern_summary TEXT NULL,
    disclaimer TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sleep_metrics_session UNIQUE (session_id),
    CONSTRAINT fk_sleep_metrics_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE epoch_predictions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    session_id BIGINT NOT NULL,
    epoch_index INT NOT NULL,
    stage VARCHAR(16) NOT NULL,
    confidence DOUBLE NOT NULL,
    apnea_probability DOUBLE NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_epoch_predictions_session_epoch UNIQUE (session_id, epoch_index),
    CONSTRAINT fk_epoch_predictions_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE disorder_alerts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    alert_type VARCHAR(50) NOT NULL,
    risk_level VARCHAR(16) NOT NULL,
    title VARCHAR(200) NOT NULL,
    message TEXT NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_alerts_user_read (user_id, is_read, created_at DESC),
    KEY idx_alerts_session (session_id),
    CONSTRAINT fk_disorder_alerts_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_disorder_alerts_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE recommendations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    category VARCHAR(50) NOT NULL,
    title VARCHAR(200) NOT NULL,
    message TEXT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_recs_user_session (user_id, session_id),
    KEY idx_recs_session (session_id),
    CONSTRAINT fk_recommendations_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_recommendations_session FOREIGN KEY (session_id) REFERENCES sleep_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
