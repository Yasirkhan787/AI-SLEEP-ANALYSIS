# AI Sleep Analysis: Phase 2 Specification

This file is the single source of truth for Phase 2. For ML request and response
fields, the code in `sleep-ml-service/` wins over this file.

## 1. Scope

**Build:** REST API, MySQL schema, remote start/stop for two ESP32-C3 units,
telemetry ingestion, FastAPI ML integration, recommendations, report and history APIs.

**Do not build:** app screens, forgot-password, data export, account deletion,
soundscapes, biometrics, SSE/WebSocket, push notifications, production hosting.

## 2. Stack and layout

- Java 21 (`JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1`), Spring Boot version
  from `pom.xml` (use Boot 4 APIs), Maven wrapper (`.\mvnw.cmd`)
- MySQL 8.4 (local via Docker Compose), Flyway (`spring-boot-starter-flyway` and
  `flyway-mysql`)
- Backend: `backend/ai-sleep-analysis/`, package `com.yasirkhan.sa`, port 8080
- ML: `sleep-ml-service/` (FastAPI, port 8000, existing venv Python 3.14.5).
  Do not change model logic.
- Packages: config, security, controller, service, repository, entity, dto, client,
  scheduler, exception

Devices and the app talk only to Spring Boot. Only Spring Boot talks to MySQL and ML.

**Devices**
- `WRISTBAND`: heart rate, SpO2, activity, skin temperature
- `BEDSIDE_HUB`: room temperature, humidity, noise, snore count, light

## 3. Rules

1. Never invent sensor values. Missing values stay null. (ML null/gap quirks
   discovered in Step 1 are settled in §11 — do not re-stop for those.)
2. All times are stored and returned in UTC.
3. No default passwords or JWT secrets. Read them from environment variables
   (`.env` gitignored for Docker Compose).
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
7. Then analyze in the background. Fewer than 2 eligible epochs (non-null
   `hrMean` AND non-null `activityMean`): `INSUFFICIENT_DATA`. ML error or
   timeout: `ANALYSIS_FAILED` (can be retried via `/reanalyze`).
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

Valid ranges (inclusive, matching `features.py` plus sub-field checks):
- Heart rate (`hrMean`, `hrMin`, `hrMax`): `30` to `200`
- SpO2 (`spo2Mean`, `spo2Min`, `spo2Max`): `50` to `100`
- Skin temperature (`skinTemp`): `20` to `42`
- Humidity (`humidity`): `0` to `100`
- `epochIndex >= 0`; `snoreCount`, all `std`, and all `activity*` fields `>= 0`

An out-of-range value is saved as `null` and logged to `invalid_reading_logs`.
Keep the rest of the epoch.

## 7. Database

- `users`: name, unique email, BCrypt password hash, target sleep minutes, timezone
- `refresh_tokens`: user, token hash, expiry, revoked time
- `devices`: user, unique uid, type, label, key hash (SHA-256), status, pending
  command and session, firmware, battery, signal, last seen
- `sleep_sessions`: user, status, started, ended, last data, sync and stop-ack
  times per unit, epoch count, error message
- `session_epochs`: unique `(session_id, epoch_index)`, all telemetry fields
  nullable, per-unit received timestamps
- `invalid_reading_logs`: session, device, epoch, reason, raw JSON
- `sleep_metrics`: one per session, storing all fields returned by `analysis.py`
  with sensor-derived columns nullable, plus truthfulness/coverage metadata:
  `spo2_data_available`, `spo2_coverage_pct`, `apnea_data_available`,
  `skin_temp_data_available`, `hub_data_available`, `expected_epochs`,
  `epochs_analyzed`, `has_epoch_gaps`, `data_quality_warnings` (JSON)
- `epoch_predictions`: unique `(session_id, epoch_index)`, stage, confidence,
  apnea probability
- `disorder_alerts`: user, session, type, risk level, title, message, read flag
- `recommendations`: user, session, category, title, message

Merge the two units with `INSERT ... AS new_row ... ON DUPLICATE KEY UPDATE`
using row aliases (MySQL 8.4; do not use deprecated `VALUES()`). Each unit
updates only its own columns.

## 8. ML integration

- `GET /health`, `POST /predict`. Read `main.py`, `features.py`, and `analysis.py`
  before writing DTOs or tables.
- URL from `ML_SERVICE_URL`. Connect timeout 5 s, read timeout 60 s.
- Save the report, predictions, alerts, and recommendations in one transaction.
  Reanalysis replaces old results.
- Recommendations cover room temperature, noise, and light (see §11 for known
  `analysis.py` gaps deferred until after Phase 2).
- Every report includes the wellness-only, not-medical disclaimer.

## 9. Build steps

1. ~~Run the ML service and test `/health` and `/predict`.~~ **(Completed)**
2. Local MySQL 8.4 (`docker-compose.yml`), refactor package
   `com.yasirkhan.ai_sleep_analysis` → `com.yasirkhan.sa`, Flyway `V1__init.sql`
   migration, entities, repositories (including row-alias `UPSERT` merge queries),
   and env-driven `application.properties`.
3. Auth, profile, device pairing, Swagger.
4. Sessions, IoT endpoints, merge, validation, ESP32 simulator script.
5. ML client (with §11 Option A serialization + truthfulness checks), analysis,
   reports, history, alerts, recommendations.
6. Full test and README.

## 10. Done when

- Flyway runs on an empty database and `/system/health` is UP.
- A wrong device key gets 401; another user's data gets 404.
- Start, ack, stop, and ack move through the right states.
- Out-of-range readings are logged; batch re-uploads create no duplicates.
- All-null `spo2Mean` or `skinTemp` sessions do not crash with HTTP 500.
- Sessions with `< 50%` real SpO2 coverage mark apnea unavailable, store `NULL`
  apnea columns, suppress `SLEEP_APNEA_RISK` alerts, omit any apnea result in
  report text, and include an inaccuracy warning.
- Sessions with epoch gaps set `has_epoch_gaps = true`, omit any apnea result in
  report text, and include an inaccuracy warning.
- A simulated 8-hour night (960 epochs) with one unit dropping out produces a report.
- All report, history, alert, and recommendation APIs return correct data.

## 11. Settled ML & Environment Decisions

- **ML code stays untouched for Phase 2:** Do not edit `sleep-ml-service/`.
  Known ML quirks are noted for a later post-Phase-2 fix: `pandas 3.1.1`
  `object`-dtype `.interpolate()` crash on all-null `spo2Mean`/`skinTemp`,
  internal imputation of optional fields, no gap reindexing, unused `humidity`,
  no snoring-specific recommendation rule, silent `16–18°C` / `22–24°C` temp band,
  missing sub-field range checks (`hr_min/max`, `spo2_max`), and `min_length=1`
  vs runtime `< 2` check.
- **`sessionId` placement:** Inside ESP32 → Spring Boot telemetry payloads;
  top-level only on Spring Boot → FastAPI `SleepSessionRequest`.
- **Eligible ML epochs:** MySQL stores nulls truthfully. Spring Boot sends only
  epochs with non-null `hrMean` AND non-null `activityMean` (sorted ascending,
  deduplicated). Fewer than 2 eligible epochs → `INSUFFICIENT_DATA`.
- **ML `object`-dtype workaround (Option A, Step 5):** Because `features.py`
  raises HTTP 500 when `spo2Mean` or `skinTemp` is explicit `null` on *every*
  sent epoch, omit `"spo2Mean"` (or `"skinTemp"`) from the `/predict` JSON **only**
  when 0 sent epochs have a non-null value for that field (so Pydantic applies its
  default). When `>= 1` sent epoch is non-null, send explicit `null` for missing
  epochs so `features.py` interpolates normally. Do not apply a global
  `@JsonInclude(NON_NULL)` across the entire epoch DTO. All other optional fields
  are sent as explicit `null`. MySQL still stores `NULL` truthfully.
- **Truthful `sleep_metrics` & `< 50%` SpO2 apnea rule:** Compute raw `avg/min/max`
  HR and `avg/min` SpO2 strictly from non-null columns of the sent eligible epochs
  (never from ML-imputed values; store `NULL` if zero non-null values exist for a
  metric). Set `spo2_coverage_pct = (non-null spo2Mean count / epochs_analyzed) * 100`.
  If zero real SpO2 rows exist, set `spo2_data_available = false`. If
  `spo2_coverage_pct < 50.0` (including `0%`), treat apnea as **UNAVAILABLE**:
  set `apnea_data_available = false`, leave all 5 apnea columns `NULL`
  (`apnea_risk_level`, `estimated_ahi`, `apnea_events`, `apnea_epochs`,
  `apnea_avg_probability`), and suppress ML's `SLEEP_APNEA_RISK` alert. Track
  `skin_temp_data_available` and `hub_data_available`.
- **Epoch gaps & warning text:** Across the sent eligible epochs (sorted ascending),
  compute `expected_epochs = maxEpochIndex - minEpochIndex + 1`,
  `epochs_analyzed = count of sent eligible epochs`, and
  `has_epoch_gaps = (epochs_analyzed < expected_epochs)`. Whenever
  `apnea_data_available == false` OR `has_epoch_gaps == true`, report text
  (`pattern_summary` and report API response) must **not** state an apnea result
  and must include a clear warning in both `pattern_summary` and
  `data_quality_warnings` that results may be inaccurate.
- **Validation:** Enforce HR `30–200` (`hrMean/Min/Max`), SpO2 `50–100`
  (`spo2Mean/Min/Max`), skin temp `20–42` (`skinTemp`), `humidity` `0–100`,
  `epochIndex >= 0`, and non-negative `snoreCount`, `std`, and `activity*` fields.
- **Response schema:** `sleep_metrics` stores all fields returned by `analysis.py`
  (`sleepScore`, `qualityLabel`, `starRating`, `sleepEfficiency`, `timeInBedMinutes`,
  `totalSleepMinutes`, `awakeMinutes`, `sleepOnsetMinutes`, `awakenings`, HR/SpO2 stats,
  4-stage min/pct, `stressScore`, `stressLevel`, `emotionalState`, `stressIsEstimated`,
  `apneaAnalysis`, `patternSummary`, `disclaimer`).
- **Build tooling & package:** Use `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1`
  and `.\mvnw.cmd`. Refactor package `com.yasirkhan.ai_sleep_analysis` to
  `com.yasirkhan.sa` at the start of Build Step 2.
