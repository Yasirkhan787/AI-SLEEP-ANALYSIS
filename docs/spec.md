# AI Sleep Analysis: Phase 2 Specification

This file is the single source of truth for Phase 2. For ML request and response
fields, the code in `sleep-ml-service/` wins over this file.

## 1. Scope

**Build:** REST API, MySQL schema, remote start/stop for two ESP32-C3 units,
telemetry ingestion, FastAPI ML integration, recommendations, report and history APIs.

**Do not build:** app screens, forgot-password, data export, account deletion,
soundscapes, biometrics, SSE/WebSocket, push notifications, production hosting.

## 2. Stack and layout

- Java 21, Spring Boot version from `pom.xml` (use Boot 4 APIs), Maven
- MySQL 8.4, Flyway (`spring-boot-starter-flyway` and `flyway-mysql`)
- Backend: `backend/ai-sleep-analysis/`, package `com.yasirkhan.sa`, port 8080
- ML: `sleep-ml-service/` (FastAPI, port 8000). Do not change model logic.
- Packages: config, security, controller, service, repository, entity, dto, client,
  scheduler, exception

Devices and the app talk only to Spring Boot. Only Spring Boot talks to MySQL and ML.

**Devices**
- `WRISTBAND`: heart rate, SpO2, activity, skin temperature
- `BEDSIDE_HUB`: room temperature, humidity, noise, snore count, light

## 3. Rules

1. Never invent sensor values. Missing values stay null. If the ML code cannot
   handle nulls or gaps in epoch numbers, stop and report it.
2. All times are stored and returned in UTC.
3. No default passwords or JWT secrets. Read them from environment variables.
4. Users see only their own data (return 404 for anything else).
5. Retries from devices must never create duplicate rows.
6. Errors use Spring `ProblemDetail`.
7. No HTTP calls inside a database transaction.

## 4. Session flow

States: `CREATED`, `MONITORING`, `INTERRUPTED`, `ANALYZING`, `COMPLETED`,
`INSUFFICIENT_DATA`, `ANALYSIS_FAILED`, `CANCELLED`.

1. Start: one active session per user (else 409). Both units must be online.
   Queue `START` for both.
2. Units poll for commands every 3 to 5 s and send an ack. First ack moves the
   session to `MONITORING`.
3. Each unit computes `epochIndex = floor((serverNow - startedAt) / 30s)`.
4. No data for 90 s: `INTERRUPTED`. Back to `MONITORING` when data returns.
   Never auto-analyze.
5. A device with no heartbeat for 45 s is `OFFLINE`.
6. Stop: set `ANALYZING`, queue `STOP`, return 202. Each unit uploads its buffered
   epochs and then acks. Keep accepting uploads until both ack or 60 s pass.
7. Then analyze in the background. Fewer than 2 epochs with wristband data:
   `INSUFFICIENT_DATA`. ML error or timeout: `ANALYSIS_FAILED` (can be retried).
8. A missing hub does not block analysis.

## 5. API (base `/api/v1`)

**Public:** `POST /auth/register`, `/auth/login`, `/auth/refresh`; `GET /system/health`

**User (JWT)**
- `POST /auth/logout`
- `GET, PUT /users/me`; `PUT /users/me/password`
- `POST /devices/pair` (returns the device key once); `GET /devices`;
  `GET /devices/readiness`; `DELETE /devices/{id}`
- `POST /sessions/start`; `GET /sessions/active` (204 if none)
- `GET /sessions/{id}/status`; `GET /sessions/{id}/live-latest`
- `POST /sessions/{id}/stop`, `/cancel`, `/reanalyze`
- `GET /reports/latest`; `GET /reports/sessions/{id}`;
  `GET /reports/sessions/{id}/hypnogram`
- `GET /history/sessions`; `GET /history/summary?range=day|week|month`
- `GET /alerts`; `PATCH /alerts/{id}/read`; `GET /recommendations`

**Device (`X-Device-Uid` and `X-Device-Key` headers)**
- `POST /iot/heartbeat` (battery, signal; returns server time and pending command)
- `GET /iot/devices/{uid}/command`
- `POST /iot/devices/{uid}/ack`
- `POST /iot/telemetry/wristband`, `/hub`, `/batch`

A device may write only to its own user's session and only its own sensor fields.

## 6. Telemetry fields

Wristband: `sessionId, epochIndex, hrMean, hrMin, hrMax, hrStd, spo2Mean,
spo2Min, spo2Max, spo2Std, activityMean, activityStd, activityMax, skinTemp,
skinTempStd`

Hub: `sessionId, epochIndex, roomTemp, humidity, noiseDb, snoreCount, lightLux`

Valid ranges: heart rate 30 to 200, SpO2 50 to 100, skin temperature 20 to 42.
An out-of-range value is saved as null and logged. Keep the rest of the epoch.
Confirm these ranges match `features.py`.

## 7. Database

- `users`: name, unique email, BCrypt password hash, target sleep minutes, timezone
- `refresh_tokens`: user, token hash, expiry, revoked time
- `devices`: user, unique uid, type, label, key hash (SHA-256), status, pending
  command and session, firmware, battery, signal, last seen
- `sleep_sessions`: user, status, started, ended, last data, sync and stop-ack
  times per unit, epoch count, error message
- `session_epochs`: unique (session, epoch index), all telemetry fields, nullable
- `invalid_reading_logs`: session, device, epoch, reason, raw JSON
- `sleep_metrics`: one per session, matching the ML response; sensor-derived
  columns nullable
- `epoch_predictions`: unique (session, epoch index), stage, confidence,
  apnea probability
- `disorder_alerts`: user, session, type, risk level, title, message, read flag
- `recommendations`: user, session, category, title, message

Merge the two units with `INSERT ... ON DUPLICATE KEY UPDATE` using row aliases.
Each unit updates only its own columns.

## 8. ML integration

- `GET /health`, `POST /predict`. Read `main.py`, `features.py` and `analysis.py`
  before writing DTOs or tables.
- URL from `ML_SERVICE_URL`. Connect timeout 5 s, read timeout 60 s.
- Save the report, predictions, alerts and recommendations in one transaction.
  Reanalysis replaces old results.
- Recommendations must cover room temperature, noise or snoring, and light.
  Report any rule the ML code does not provide.
- Every report includes the wellness-only, not-medical disclaimer.

## 9. Build steps

1. Run the ML service and test `/health` and `/predict`.
2. Flyway migration, entities, repositories.
3. Auth, profile, device pairing, Swagger.
4. Sessions, IoT endpoints, merge, validation, ESP32 simulator script.
5. ML client, analysis, reports, history, alerts, recommendations.
6. Full test and README.

## 10. Done when

- Flyway runs on an empty database and `/system/health` is UP.
- A wrong device key gets 401; another user's data gets 404.
- Start, ack, stop and ack move through the right states.
- Out-of-range readings are logged; batch re-uploads create no duplicates.
- A simulated 8-hour night (960 epochs) with one unit dropping out produces a report.
- All report, history, alert and recommendation APIs return correct data.

## 11. Settled ML & Environment Decisions

- **ML code stays untouched:** Do not edit `sleep-ml-service/`. Known ML quirks
  (internal imputation of optional fields, no gap reindexing, unused `humidity`,
  no snoring tip, silent `16–18°C` / `22–24°C` temp band, `min_length=1` vs runtime
  `< 2` check) are handled in Spring Boot or documented as Phase 2 limitations.
- **`sessionId` placement:** Inside ESP32 → Spring Boot telemetry payloads;
  top-level only on Spring Boot → FastAPI `SleepSessionRequest`.
- **Eligible ML epochs:** MySQL stores nulls truthfully. Spring Boot sends only
  epochs with non-null `hrMean` AND `activityMean` (sorted ascending, deduplicated),
  passing explicit `null` for missing optional fields. Fewer than 2 eligible epochs
  → `INSUFFICIENT_DATA`.
- **Truthful `sleep_metrics`:** Compute `avg/min/max` HR and `avg/min` SpO2 from raw
  non-null `session_epochs` (never from ML-imputed values). If zero real SpO2 rows
  exist, leave SpO2 and apnea fields `NULL`, set `spo2_data_available = false`, and
  suppress `SLEEP_APNEA_RISK` alerts. Track `hub_data_available`, `expected_epochs`,
  `epochs_analyzed`, and `has_epoch_gaps`.
- **Validation:** Enforce HR `30–200`, SpO2 `50–100`, skin temp `20–42` across all
  sub-fields (`hrMean/Min/Max`, `spo2Mean/Min/Max`, `skinTemp`), plus `epochIndex >= 0`,
  `humidity 0–100`, and non-negative `snoreCount`, std, and activity fields.
- **Response schema:** `sleep_metrics` stores all fields returned by `analysis.py`
  (`sleepScore`, `qualityLabel`, `starRating`, `sleepEfficiency`, `timeInBedMinutes`,
  `totalSleepMinutes`, `awakeMinutes`, `sleepOnsetMinutes`, `awakenings`, HR/SpO2 stats,
  4-stage min/pct, `stressScore`, `stressLevel`, `emotionalState`, `stressIsEstimated`,
  `apneaAnalysis`, `patternSummary`, `disclaimer`).
- **Build tooling & package:** Use `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1`
  and `.\mvnw.cmd`. Refactor package `com.yasirkhan.ai_sleep_analysis` to
  `com.yasirkhan.sa` at the start of Build Step 2.
- Also treat apnea as UNAVAILABLE if real SpO2 covers under 50% of sent epochs.
- When apnea is unavailable or epochs have gaps, the report text must not state
  an apnea result, and must warn that results may be inaccurate.
