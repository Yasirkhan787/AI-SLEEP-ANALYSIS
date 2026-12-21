# Phase 2 Build Progress

## Build Step 1 — Run ML service and test `/health` and `/predict`
**Status:** Completed (with 1 documented ML runtime constraint / §11 mismatch to decide before Step 5)
**Date:** 2026-12-21

### Completed
- Started `sleep-ml-service` using its existing virtual environment (`sleep-ml-service\venv\Scripts\python.exe`, **Python 3.14.5**) with no code or model changes.
- Installed key package versions confirmed working: `fastapi 0.165.0`, `uvicorn 0.55.0`, `pydantic 2.14.4` (`pydantic_core 2.50.5`), `numpy 2.5.5`, `pandas 3.1.1`, `xgboost 3.4.1`.
- Tested `GET /health`, `test_api.py` (`POST /predict` for 2 × 900-epoch nights), and targeted `POST /predict` edge cases.
- Stopped `uvicorn` cleanly after verification. No lingering `python`/`uvicorn` process remains.

### Key Files Changed
- `docs/progress.md` (this log only; no changes to `sleep-ml-service/` or `backend/`).

### Verification Output Summary
- **`GET /health` → HTTP `200`:**
  - `status`: `"ok"`
  - `model1_dataset`: `"DREAMT v2.2.0 (99 subjects, 79,537 epochs)"`, `model1_features`: `31`
  - `model2_dataset`: `"UCDB v1.0.0 (25 subjects, 20,586 epochs)"`, `model2_features`: `33`
- **`test_api.py` → exit code `0`:**
  - Scenario A (Session 101, Healthy Night): `95.5/100 (Optimal, 4.8★)`, `95.7%` eff, `430.5m / 450.0m`, `13.0m` onset, `1` awakening, `Avg HR 60.6 bpm`, `Avg SpO2 97.0% (Min 95.7%)`, Apnea `LOW` (`0` events, avg prob `0.02`), `0` alerts, `1` recommendation.
  - Scenario B (Session 102, Apnea + Poor Room Night): `39.7/100 (Poor, 2.0★)`, `47.8%` eff, `215.0m / 450.0m`, `41.5m` onset, `34` awakenings, `Avg HR 73.6 bpm`, `Avg SpO2 94.4% (Min 84.0%)`, Apnea `HIGH` (`15` events, `27` epochs, est. AHI `4.2/hr`, avg prob `0.111`), `4` alerts, `6` recommendations.
- **`POST /predict` edge-case checks:**
  - 1 epoch → **HTTP `400`** (`"At least 2 epochs are required for analysis."`)
  - Explicit `null` for `hrMean` → **HTTP `422 Unprocessable Content`** (`"Input should be a valid number"`)
  - Omitted optional fields → **HTTP `200`** (Pydantic fills defaults: `spo2Mean=96.0`, `skinTemp=33.5`; `avgSpo2=96.0`, `minSpo2=95.0`)
  - Explicit `null` for optional fields excluding `spo2Mean`/`skinTemp` (`hrMin/Max/Std`, `spo2Min/Max/Std`, `activityStd/Max`, `skinTempStd`, `roomTemp`, `humidity`, `noiseDb`, `snoreCount`, `lightLux`) → **HTTP `200`**
  - Explicit `null` for `spo2Mean` on **1 of 2** epochs → **HTTP `200`** (interpolated/filled to `97.0`)
  - `epochIndex` gap `[0, 1, 10]` → **HTTP `200`**, `timeInBedMinutes: 1.5` (3 rows × 0.5m, no gap reindexing), returned indices `[0, 1, 10]`
  - Explicit `null` for **`spo2Mean` on ALL epochs** → **HTTP `500 Internal Server Error`**
  - Explicit `null` for **`skinTemp` on ALL epochs** → **HTTP `500 Internal Server Error`**

### Known Issues / Blockers
- **Critical mismatch with `docs/spec.md` §11 (`explicit null` for missing optional fields):**
  In `sleep-ml-service/features.py` (line 53), when every epoch in a `/predict` request has explicit `null` for `spo2Mean` or `skinTemp`, `pd.DataFrame(epochs)` creates that column with `object` dtype instead of `float64`. On `pandas 3.1.1`, `df[col].interpolate(limit=2)` throws:
  ```
  TypeError: Series cannot interpolate with object dtype.
  ```
  - This directly affects sessions with zero real SpO2 rows (or zero real skin temperature rows) if Spring Boot sends explicit `null` on all epochs as written in §11.
  - Note: **Does not require changing Python 3.14.5** unless desired; all other endpoints/tests pass. Decision needed before **Build Step 5** (ML client): either (a) omit `spo2Mean`/`skinTemp` from JSON only when 0 sent epochs have a non-null value for that field (keeping `sleep-ml-service/` untouched and keeping MySQL `NULL` + `spo2_data_available = false`), or (b) authorize a 1-line numeric coercion fix in `features.py`.
- **Environment note:** Localhost HTTP calls to `127.0.0.1:8000` timed out inside the default sandbox and required running outside the sandbox.

### Next Step
- **Build Step 3:** Auth, profile, device pairing, Swagger. Wait for user OK on Step 3 plan before editing code.

---

## Build Step 2 — Local MySQL 8.4, package refactor, Flyway schema, entities, repositories
**Status:** Completed
**Date:** 2026-12-21

### Completed
- Added `docker-compose.yml` (`mysql:8.4`, UTC `--default-time-zone=+00:00`, `127.0.0.1:3306:3306`, named volume `mysql_data`, healthcheck, required env vars with `${VAR:?...}` and no hardcoded defaults).
- Added `.env.example` at repo root (including `JWT_SECRET=` placeholder for Step 3) and generated a gitignored local `.env` with random local passwords (values not committed or printed; verified ignored by `.gitignore:2:.env`).
- Refactored backend package `com.yasirkhan.ai_sleep_analysis` → `com.yasirkhan.sa` and removed old empty package folders. Left `pom.xml` untouched.
- Updated `application.properties` with env-driven datasource credentials (no default secrets/passwords), UTC JDBC & Hibernate settings, `spring.jpa.hibernate.ddl-auto=validate`, Flyway validation, Spring Boot 4 HTTP client timeouts (`spring.http.clients.connect-timeout=5s`, `spring.http.clients.read-timeout=60s` verified against `spring-boot-http-client-4.2.1.jar`), `app.ml.base-url`, `spring.mvc.problemdetails.enabled=true`, and Actuator health endpoint. Deferred `app.jwt.secret` to Step 3.
- Created `V1__init.sql` with all 10 tables in UTC (`DATETIME(6)`), nullable sensor-derived and apnea fields, `sleep_metrics` truthfulness/coverage metadata (`spo2_data_available`, `spo2_coverage_pct`, `apnea_data_available`, `skin_temp_data_available`, `hub_data_available`, `expected_epochs`, `epochs_analyzed`, `has_epoch_gaps`, `data_quality_warnings`), nullable `epoch_predictions.apnea_probability`, `CHECK (epoch_index >= 0)`, and requested indexes (`idx_sessions_user_started`, `idx_alerts_user_read`, `idx_devices_user`, `idx_recs_user_session`).
- Created 4 enums (`DeviceType`, `DeviceStatus`, `DeviceCommand`, `SessionStatus`), 10 JPA entities, and 10 repositories including `SessionEpochRepository.upsertWristbandEpoch` and `upsertHubEpoch` using MySQL 8.4 row-alias `INSERT ... AS new_row ... ON DUPLICATE KEY UPDATE` and `@Modifying(clearAutomatically = true, flushAutomatically = true)`.
- Added `Step2RepositoryIntegrationTest` verifying unit merge + retry idempotency, null metric/apnea persistence, and JSON column round-trips (`raw_json` as `Map<String, Object>`, `data_quality_warnings` as `List<String>`) on Spring Boot 4.2.1 + Hibernate 7.4.18.

### Key Files Changed
- `docker-compose.yml` (new)
- `.env.example` (new; `.env` generated locally and gitignored)
- `backend/ai-sleep-analysis/src/main/resources/application.properties`
- `backend/ai-sleep-analysis/src/main/resources/db/migration/V1__init.sql` (new)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/AiSleepAnalysisApplication.java` (moved from `com.yasirkhan.ai_sleep_analysis`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/entity/` (4 enums + 10 entities, new)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/repository/` (10 repositories, new)
- `backend/ai-sleep-analysis/src/test/java/com/yasirkhan/sa/AiSleepAnalysisApplicationTests.java` (moved)
- `backend/ai-sleep-analysis/src/test/java/com/yasirkhan/sa/repository/Step2RepositoryIntegrationTest.java` (new)
- `docs/progress.md`

### Verification Output Summary
- Port `3306` confirmed free; `docker compose config --quiet` passed; `docker compose up -d --wait` started `sleep-analysis-mysql` (`mysql:8.4`, healthy on `127.0.0.1:3306->3306/tcp`).
- `.\mvnw.cmd -o test` with `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1` and `.env` loaded into process env → **`BUILD SUCCESS`** (`23.610 s`):
  - Flyway: `Successfully applied 1 migration to schema sleep_analysis, now at version v1 (execution time 00:00.590s)` on MySQL `8.4.13`.
  - Hibernate ORM `7.4.18.Final`: `ddl-auto=validate` passed across all 10 entities & repositories.
  - `AiSleepAnalysisApplicationTests`: `1/1` passed.
  - `Step2RepositoryIntegrationTest`: `2/2` passed (`upsertMergesWristbandAndHubWithoutOverwritingOrDuplicating`, `jsonColumnsAndNullableMetricsRoundTripCleanly`).
  - Total: `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0`.
- Verified `spring.http.clients.connect-timeout` and `spring.http.clients.read-timeout` exist in `spring-boot-http-client-4.2.1.jar` metadata.

### Known Issues / Blockers
- None. Note: `sleep-analysis-mysql` is running locally via Docker Compose. Spring Boot does not auto-load `.env`, so load `.env` variables into the shell before starting the app or running `.\mvnw.cmd test`.
- Sandbox note: Localhost MySQL (`127.0.0.1:3306`) and Docker Engine required running outside the sandbox; offline Maven inside the sandbox needed `-Daether.syncContext.named.factory=noop` for file locks.
- Post-Phase-2 reminder (deferred): `sleep-ml-service/` quirks remain documented in `docs/spec.md` §11.

---

## Build Step 3 — Auth, profile, device pairing, Swagger
**Status:** Completed
**Date:** 2026-12-21

### Completed
- Added env-driven JWT properties (`app.jwt.secret=${JWT_SECRET}` with no hardcoded default, `app.jwt.access-expiration-ms`, `app.jwt.refresh-expiration-ms`) to `application.properties`, generated a random 256-bit Base64 `JWT_SECRET` in local gitignored `.env` (without printing it), and blanked out the sample `JWT_SECRET` in `.env.example`.
- Implemented stateless Spring Security (`SecurityConfig`, `JwtProperties`, `JwtService` with JJWT `0.13.0`, `JwtAuthFilter`, `AuthenticatedUser`, `TokenHashingService`) with `BCryptPasswordEncoder` and startup validation of the Base64 secret length (`>= 32` bytes).
- Permitted only `/api/v1/auth/register`, `/api/v1/auth/login`, `/api/v1/auth/refresh`, `/api/v1/system/health`, `/swagger-ui/**`, `/swagger-ui.html`, and `/v3/api-docs/**`; required JWT for all other endpoints.
- Added `GlobalExceptionHandler` and domain exceptions returning RFC 9457 Spring `ProblemDetail` responses for validation (`400`), malformed JSON (`400`), auth/token errors (`401` via `HandlerExceptionResolver`), forbidden (`403`), not-found/ownership (`404`), conflict (`409`), and unexpected errors (`500`).
- Added `RefreshTokenRepository.revokeAllActiveByUserId` with `@Modifying(clearAutomatically = true, flushAutomatically = true)` to keep same-transaction persistence state consistent and preserve `revoked_at` audit history.
- Implemented Auth & Profile endpoints (`/api/v1/auth/register`, `/login`, `/refresh` with SHA-256 hashing & token rotation, `/logout` with optional `@RequestBody(required = false)` revoking one token or all active tokens on empty body; `GET/PUT /api/v1/users/me`, `PUT /api/v1/users/me/password` revoking all active refresh tokens on change).
- Implemented Device endpoints (`POST /api/v1/devices/pair` storing SHA-256 hash and returning plaintext key once, `GET /api/v1/devices` never exposing hash and computing effective online/offline status from the 45 s heartbeat window, `GET /api/v1/devices/readiness`, `DELETE /api/v1/devices/{id}` returning `404` for other users' devices).
- Implemented `GET /api/v1/system/health` returning `200 UP` when DB ping succeeds (`503 DOWN` if DB fails); ML `/health` check deferred to Step 5.
- Configured `OpenApiConfig` with global `bearerAuth` HTTP Bearer JWT scheme (public endpoints annotated with empty `@SecurityRequirements`).
- Added `Step3AuthProfileDeviceIntegrationTest` covering auth/rotation/logout, profile/password change, device pair/list/readiness/delete, cross-user `404` isolation, missing/malformed/expired JWT `401`, `ProblemDetail` responses, `/api/v1/system/health`, `/v3/api-docs`, `/swagger-ui.html`, and `/swagger-ui/index.html`.

### Key Files Changed
- `.env.example` (blanked sample `JWT_SECRET=`; `.env` updated locally and gitignored)
- `backend/ai-sleep-analysis/src/main/resources/application.properties`
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/config/` (`JwtProperties`, `SecurityConfig`, `OpenApiConfig`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/security/` (`AuthenticatedUser`, `TokenHashingService`, `JwtService`, `JwtAuthFilter`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/exception/` (`BadRequestException`, `UnauthorizedException`, `ResourceNotFoundException`, `ConflictException`, `GlobalExceptionHandler`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/repository/RefreshTokenRepository.java`
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/dto/` (13 request/response records)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/service/` (`AuthService`, `UserService`, `DeviceService`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/controller/` (`SystemController`, `AuthController`, `UserController`, `DeviceController`)
- `backend/ai-sleep-analysis/src/test/java/com/yasirkhan/sa/Step3AuthProfileDeviceIntegrationTest.java` (new)
- `docs/progress.md`

### Verification Output Summary
- `.\mvnw.cmd -o test` with `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1` and `.env` loaded into process env (outside sandbox for MySQL `localhost:3306`) → **`BUILD SUCCESS`** (`46.404 s`):
  - Compiled `57` main source files and `3` test source files cleanly on Java `21.0.12.1`.
  - Flyway: `Successfully validated 1 migration` (`Schema sleep_analysis is up to date`) on MySQL `8.4.13`.
  - `AiSleepAnalysisApplicationTests`: `1/1` passed (`10.70 s`).
  - `Step2RepositoryIntegrationTest`: `2/2` passed (`0.635 s`).
  - `Step3AuthProfileDeviceIntegrationTest`: `5/5` passed (`3.677 s`).
  - Total: `Tests run: 8, Failures: 0, Errors: 0, Skipped: 0`.

### Known Issues / Blockers
- Minor harmless log notice: Spring Boot logs `Using generated security password` from `UserDetailsServiceAutoConfiguration` because no `UserDetailsService` bean is defined (auth is purely stateless JWT). Can be silenced later if desired.
- Reminder: `GET /api/v1/system/health` currently checks the database only; ML `/health` integration is deferred to Step 5.
- Step 4 will add device-key authentication (`X-Device-Uid` / `X-Device-Key`) for `/api/v1/iot/**`.

### Next Step
- **Build Step 4:** Sessions, IoT endpoints, merge, validation, ESP32 simulator script. Wait for user OK on Step 4 plan before editing code.

---

## Build Step 4 — Sessions, IoT endpoints, merge, validation, ESP32 simulator
**Status:** Completed
**Date:** 2026-12-21

### Completed
- Implemented session start, active/status/live-latest, stop, and cancel flows, including queued START/STOP commands and the 60-second stop-drain window.
- Added device-key-authenticated IoT heartbeat, command polling, acknowledgement, wristband/hub telemetry, and batch backfill endpoints.
- Added idempotent wristband/hub epoch merge, per-field telemetry validation and invalid-reading logging, recovery from missing telemetry, and session/device watchdogs.
- Updated the acknowledgement and stop-drain watchdog dispatch paths to execute database work inside `TransactionTemplate` and invoke the analysis hook only after transaction completion/resource cleanup. Dispatch remains at most once per session. The focused integration test now checks both that no transaction is active and that no JDBC `DataSource` resource remains bound when the hook runs.
- Added the dual-unit ESP32 simulator covering command acknowledgements, epoch upload, invalid readings, dropout backfill, retry idempotency, and stop.

### Key Files Changed
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/service/` (`SessionService`, `IotService`, `TelemetryValidationService`, `SessionAnalysisDispatcher`, and session-analysis hook)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/scheduler/WatchdogScheduler.java`
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/controller/` (`SessionController`, `IotController`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/security/` (`AuthenticatedDevice`, `DeviceApiKeyFilter`)
- `backend/ai-sleep-analysis/src/main/java/com/yasirkhan/sa/dto/` (session, IoT, acknowledgement, and telemetry responses/requests)
- `backend/ai-sleep-analysis/src/test/java/com/yasirkhan/sa/Step4SessionIotIntegrationTest.java`
- `scripts/simulate_esp32.py`
- `docs/progress.md`

### Verification Output Summary
- `.\mvnw.cmd -o test`, with `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1` and `.env` loaded into the process environment, completed with **`BUILD SUCCESS`**:
  - `AiSleepAnalysisApplicationTests`: 1 passed.
  - `Step2RepositoryIntegrationTest`: 2 passed.
  - `Step3AuthProfileDeviceIntegrationTest`: 5 passed.
  - `Step4SessionIotIntegrationTest`: 6 passed, including dual-ack and timeout dispatch after transaction/resource cleanup.
  - Total: **14 tests, 0 failures, 0 errors, 0 skipped**.
- Ran `.\mvnw.cmd spring-boot:run` once online with Java 21 and `.env` loaded; Maven downloaded and cached the two previously missing Spring Boot plugin dependencies. The application started on port 8080.
- `GET http://127.0.0.1:8080/api/v1/system/health` returned HTTP `200` with `{"status":"UP","database":"UP",...}`.
- Ran `python .\scripts\simulate_esp32.py --base-url http://127.0.0.1:8080 --auto-register --epochs 10 --time-scale 300`:
  - Output confirmed `epochs=10`, both START acknowledgements, and `invalidFieldCount=1` for the injected out-of-range wristband and hub readings.
  - Hub dropout at epochs 3–5 was backfilled; duplicate batch retry remained idempotent (`epochCount=7` at backfill).
  - Both STOP acknowledgements succeeded; final output was `status=ANALYZING epochCount=10 ... latestEpoch=9` followed by **`[sim] SUCCESS`**. `ANALYZING` is expected in Step 4 because actual ML analysis is deferred to Step 5.
- Stopped Spring Boot using the temporary authenticated Actuator shutdown endpoint; logs showed graceful Tomcat, JPA, and Hikari shutdown. Verified TCP port `8080` is free afterward.

### Known Issues / Blockers
- None for Build Step 4. The local simulator's demo user, paired devices, and session remain in the development database.
- Step 5 will replace the no-op session-analysis hook with ML processing and add analysis/report/history/alert/recommendation functionality. Do not modify `sleep-ml-service/` model logic.

### Next Step
- **Build Step 5:** ML client, analysis, reports, history, alerts, and recommendations. Wait for user OK on the Step 5 plan before editing code.
