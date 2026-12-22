# AI Sleep Analysis (SleepWise)

Phase 2 backend for AI-driven sleep behavior analysis. Two ESP32-C3 logical devices (a
wristband and a bedside hub) stream telemetry to a Spring Boot REST API. The backend
stores data in MySQL 8.4, calls a FastAPI/ML microservice, and exposes sleep reports,
history, alerts, recommendations, device commands, and reanalysis.

> **Wellness disclaimer:** Sleep scores, stages, apnea indicators, and recommendations are
> for wellness awareness only and are not intended for medical diagnosis or clinical
> treatment.

The Phase 2 scope is the backend API described here. Frontend/mobile screens are not part
of this phase.

## Architecture

Devices and apps talk only to Spring Boot. Only Spring Boot talks to MySQL and the ML
service.

| Component | Location | Default address | Responsibility |
| --- | --- | --- | --- |
| Backend REST API | `backend/ai-sleep-analysis/` | `http://127.0.0.1:8080` | Auth, devices, sessions, IoT ingestion, ML orchestration, reports, history, alerts, recommendations |
| ML microservice | `sleep-ml-service/` | `http://127.0.0.1:8000` | FastAPI `/health` and `/predict`; model logic is read-only for Phase 2 |
| MySQL 8.4 | `docker-compose.yml` | `127.0.0.1:3306` | Persistent application data; Flyway owns the schema |
| ESP32 simulator | `scripts/simulate_esp32.py` | - | Simulates paired wristband and hub sessions for development |
| Frontend | `frontend/` | - | Placeholder for a later phase |

Spring Boot is on version `4.2.1` and requires Java 21. The database runs in Docker with
Flyway migrations applied on backend startup.

## Prerequisites

- Java 21 (`JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1` in this environment) and the
  Maven wrapper in `backend/ai-sleep-analysis/`.
- Docker Desktop with Docker Compose.
- Python 3 for the standard-library simulator script.
- Python 3.14.5 with the existing `sleep-ml-service/venv/` virtual environment for the ML
  service. To recreate it: `python -m venv venv`, then
  `.\venv\Scripts\python.exe -m pip install -r requirements.txt` from
  `sleep-ml-service/`.

The commands below are PowerShell examples for Windows.

## Environment configuration

1. Copy `.env.example` to `.env` in the repository root.
2. **Fill real local values into `.env` before running `docker compose up`.** The
   `change_me_*` values in `.env.example` are placeholders only; `JWT_SECRET=` is
   intentionally blank until you generate one. `.env` is gitignored and must never be
   committed.
3. Keep the MySQL values consistent: `MYSQL_DATABASE`, `MYSQL_USER`, and `MYSQL_PASSWORD`
   initialize Docker MySQL; `DB_NAME`, `DB_USERNAME`, and `DB_PASSWORD` are used by Spring
   Boot and must match them.

| Variable | Purpose |
| --- | --- |
| `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD`, `MYSQL_ROOT_PASSWORD` | Required Docker MySQL initialization values |
| `SERVER_PORT` | Backend port (default `8080`) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` | Spring Boot datasource; required |
| `ML_SERVICE_URL` | FastAPI base URL (default `http://localhost:8000`) |
| `JWT_SECRET` | Required base64 secret; generate at least 32 random bytes |

Generate a `JWT_SECRET` value:

```powershell
$bytes = New-Object byte[] 48
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
[Convert]::ToBase64String($bytes)
```

`.env` is read automatically by Docker Compose, but Spring Boot does not load a `.env`
file by itself. Load it into the current PowerShell process before starting or testing
the backend:

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]*)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'
```

The snippet sets process environment variables without printing secret values. If a value
contains `#` or surrounding quotes, adjust `.env`/the loader for your shell.

## Quick start

### 1. Start MySQL

From the repository root:

```powershell
docker compose up -d
docker compose ps
```

Wait for the `sleep-analysis-mysql` health status to become `healthy`. Flyway creates or
validates the schema when the backend starts.

### 2. Start the ML service

In a separate PowerShell terminal from the repository root:

```powershell
Set-Location sleep-ml-service
.\venv\Scripts\python.exe -m uvicorn main:app --host 127.0.0.1 --port 8000
```

Verify it with `Invoke-RestMethod http://127.0.0.1:8000/health`; it should return status
`ok`.

### 3. Start the backend

Load `.env` in a PowerShell terminal from the repository root using the snippet above,
then:

```powershell
Set-Location backend\ai-sleep-analysis
.\mvnw.cmd spring-boot:run
```

If you use `localhost` in `.env` and encounter IPv6 connection issues on Windows, use
`127.0.0.1` for `DB_HOST` and `ML_SERVICE_URL` instead.

### 4. Verify health and docs

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/v1/system/health
```

- DB up and ML up: HTTP `200`, `status: UP`, `database: UP`, `ml: UP`.
- DB up and ML down: HTTP `200`, `status: DEGRADED`, `database: UP`, `ml: DOWN`.
- DB down: HTTP `503`, `status: DOWN`.

Interactive API docs and the OpenAPI contract:

- Swagger UI: `http://127.0.0.1:8080/swagger-ui/index.html`
- OpenAPI JSON: `http://127.0.0.1:8080/v3/api-docs`

### 5. Run the ESP32 simulator

From the repository root, with the backend and ML service running:

```powershell
python .\scripts\simulate_esp32.py --base-url http://127.0.0.1:8080 --auto-register --epochs 60 --time-scale 0
```

`--auto-register` creates a fresh throwaway demo user (`sim-<id>@example.com`) with the
script's local demo-only password `SimPass123!`. Those credentials are for the simulator
only; never reuse them for a real account or any other service. To use an existing
account, pass `--email` and `--password`, or pass `--access-token`.

The simulator pairs a wristband and hub, starts a session, streams epochs, injects one
out-of-range reading and a short hub dropout with idempotent `/batch` backfill, stops the
session, and acknowledges the stop. It prints `[sim] SUCCESS` when the flow completes;
background ML analysis finishes shortly afterward.

## API overview

Base path: `/api/v1`. All timestamps are UTC. Errors use Spring `ProblemDetail`; owned
resources belonging to another user return `404`, and a wrong device key returns `401`.

### Authentication

- **Public:** `POST /auth/register` (`201`), `POST /auth/login` (`200`), and
  `POST /auth/refresh` (`200`). Send JSON credentials/tokens to these endpoints.
- **User endpoints:** send `Authorization: Bearer <accessToken>`.
- **IoT endpoints:** send `X-Device-Uid: <uid>` and `X-Device-Key: <plaintext device key>`.
  The key is returned once by `POST /devices/pair` and stored hashed by the backend.

### Endpoints

| Auth | Method and path | Success / notable responses |
| --- | --- | --- |
| Public | `GET /system/health` | `200` UP/DEGRADED; `503` DOWN |
| Public | `POST /auth/register` | `201` auth tokens + user |
| Public | `POST /auth/login` | `200` auth tokens + user |
| Public | `POST /auth/refresh` | `200` rotated tokens |
| User | `POST /auth/logout` | `204`; revokes supplied refresh token or all active tokens |
| User | `GET /users/me` | `200` profile |
| User | `PUT /users/me` | `200` updated profile |
| User | `PUT /users/me/password` | `204`; revokes existing refresh tokens |
| User | `POST /devices/pair` | `201`; returns plaintext device key once |
| User | `GET /devices` | `200` owned devices |
| User | `GET /devices/readiness` | `200`; online wristband + hub readiness |
| User | `DELETE /devices/{id}` | `204` |
| User | `POST /sessions/start` | `201`; requires both units online, `409` if active |
| User | `GET /sessions/active` | `200` active session, or `204` when none |
| User | `GET /sessions/{id}/status` | `200` status and sync timestamps |
| User | `GET /sessions/{id}/live-latest` | `200` latest merged epoch snapshot |
| User | `POST /sessions/{id}/stop` | `202`; queues `STOP` for both units |
| User | `POST /sessions/{id}/cancel` | `200`; cancels an active session |
| User | `POST /sessions/{id}/reanalyze` | `202`; `409` for active/analyzing/cancelled sessions |
| User | `GET /reports/latest` | `200` latest completed report |
| User | `GET /reports/sessions/{id}` | `200` report for one owned session |
| User | `GET /reports/sessions/{id}/hypnogram` | `200` merged telemetry/prediction series |
| User | `GET /history/sessions?page=0&size=20` | `200` paged sessions; `page >= 0`, `size 1..100` |
| User | `GET /history/summary?range=day\|week\|month` | `200` completed-session summary/trend; invalid/missing range `400` |
| User | `GET /alerts?unread=true` | `200` alerts; only `true` filters to unread, omitted or `false` returns all |
| User | `PATCH /alerts/{id}/read` | `200` updated alert |
| User | `GET /recommendations?sessionId={id}` | `200` recommendations; optional session filter |
| Device | `POST /iot/heartbeat` | `200` UTC server time and pending command |
| Device | `GET /iot/devices/{uid}/command` | `200` pending command for that device |
| Device | `POST /iot/devices/{uid}/ack` | `200`; acknowledges `START`/`STOP` |
| Device | `POST /iot/telemetry/wristband` | `200`; `WRISTBAND` only |
| Device | `POST /iot/telemetry/hub` | `200`; `BEDSIDE_HUB` only |
| Device | `POST /iot/telemetry/batch` | `200`; batch for the device's sensor type |

The generated OpenAPI document exposes the same endpoints and security schemes. In
particular, `GET /api/v1/sessions/active` declares both `200` and `204` responses.

## Testing

Start MySQL first, load `.env` into the PowerShell process, and use Java 21:

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]*)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'
Set-Location backend\ai-sleep-analysis
.\mvnw.cmd -o test
```

`-o` runs Maven offline using cached dependencies; on a fresh machine omit `-o` for the
first run so Maven can download dependencies. The suite includes application startup,
repository, auth/profile/device, session/IoT, and ML-analysis integration tests (23 tests
in total). Tests expect the local MySQL instance to be running.

## Runtime behavior and truthfulness notes

- **ML HTTP/1.1 requirement:** `MlServiceClient` forces HTTP/1.1 with
  `SimpleClientHttpRequestFactory`. The Spring Boot 4 default JDK HTTP client sends
  `Upgrade: h2c` / `HTTP2-Settings` headers that uvicorn/FastAPI rejects with HTTP `422`.
  `/predict` uses a 5 s connect timeout and 60 s read timeout; `/health` uses a 2 s
  timeout.
- **Missing and invalid readings:** The backend never invents sensor values. Missing
  fields remain `null`; out-of-range readings are stored as `null` and recorded in
  `invalid_reading_logs` while the rest of the epoch is retained.
- **Eligible epochs:** Only epochs with non-null `hrMean` and `activityMean` are sent to
  ML. Fewer than 2 eligible epochs produce `INSUFFICIENT_DATA` without calling ML.
- **ML null workaround (Option A):** The ML service's `pandas 3.1.1` object-dtype path
  fails when `spo2Mean` or `skinTemp` is explicitly `null` on every sent epoch. Spring
  Boot omits that field from `/predict` only when zero sent epochs have a real value;
  otherwise missing epochs are sent as explicit `null` for ML interpolation. Raw metrics
  in `sleep_metrics` are always computed only from real stored values.
- **SpO2 and apnea truthfulness:** `spo2_coverage_pct` is the percentage of analyzed
  epochs with non-null `spo2Mean`. Coverage below `50%` marks apnea unavailable, stores
  `NULL` apnea metric columns, suppresses the `SLEEP_APNEA_RISK` alert, omits apnea
  results from report text, and adds a warning.
- **Epoch gaps:** `expected_epochs = maxEpochIndex - minEpochIndex + 1`.
  `has_epoch_gaps` is true when the analyzed count is smaller than that span. Gap
  sessions omit `apneaAnalysis` from the report text/API and add an inaccuracy warning.
  When SpO2 coverage is at least `50%`, apnea metrics and alerts can still be persisted
  in the database even though the gap warning omits apnea results from the report API.
- **Reports and recommendations:** Reports always include the wellness-only/not-medical
  disclaimer, and stage maps always include `Wake`, `Light`, `Deep`, and `REM`.
  Reanalysis replaces old metrics, predictions, alerts, and recommendations in one
  transaction instead of duplicating them.
- **ML service is intentionally untouched:** Known ML limitations deferred until after
  Phase 2 include internal imputation of optional fields, no gap reindexing, unused
  `humidity`, no snoring-specific recommendation rule, silent temperature bands, and some
  missing sub-field range checks. The backend handles the null/gap truthfulness rules
  above; do not edit model logic as part of Phase 2.

## Hardware integration notes

Both a real wristband and a real bedside hub are logical `ESP32-C3` devices that talk only
to Spring Boot. Pair each unit with `POST /api/v1/devices/pair`, store its plaintext
`deviceKey` securely on the device (it is shown only once), and send `X-Device-Uid` and
`X-Device-Key` on every `/api/v1/iot/**` request. Devices should:

- send heartbeats at least every 45 seconds; a device silent for 45 seconds becomes
  `OFFLINE`;
- poll commands every 3 to 5 seconds, acknowledge `START`/`STOP`, and use 30-second
  epochs;
- compute `epochIndex = floor((serverNow - startedAt) / 30s)`, and on stop upload their
  buffered epochs before acknowledging.

**Connecting a real ESP32-C3 instead of localhost:** The device cannot use `localhost` to
reach your PC, because `localhost` on the ESP32 refers to the ESP32 itself. Run
`ipconfig` on the PC, find the active network adapter's IPv4 address (for example
`192.168.1.50`), and use `http://192.168.1.50:8080` as the backend base URL in the
firmware. Put the PC and ESP32 on the same trusted LAN, allow inbound TCP `8080` through
the PC firewall if needed, and keep MySQL (`3306`) and ML (`8000`) on loopback-only
addresses. Do not expose this development stack to untrusted networks.

Keep hardware sketches, Wi-Fi credentials, Blynk tokens/keys, and real device keys out of
Git. No local `.ino` sketch, Arduino/ESP32 firmware secrets, Wi-Fi settings, Blynk
credentials, or `.env` files are tracked in this repository. Add your own `.ino` files to
`.gitignore` (or keep them outside the repository) if you create them locally.

## Stopping and resetting local services

Stop the backend and ML service cleanly with `Ctrl+C` in their terminals. MySQL can be
stopped without deleting data:

```powershell
docker compose stop
```

Confirm that the application listeners are gone:

```powershell
Get-NetTCPConnection -State Listen -LocalPort 8000,8080 -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort, OwningProcess
```

That command should print nothing after both services have stopped.

To inspect tables in the running MySQL container (the CLI prompts for the root password):

```powershell
docker compose exec mysql mysql -u root -p -e "SHOW TABLES FROM sleep_analysis;"
```

> **WARNING: Destructive command.** `docker compose down -v` permanently deletes the
> `mysql_data` Docker volume and all local development data (users, devices, sessions,
> reports, alerts, and recommendations). It cannot be undone. Only run it when you
> intentionally want an empty database; the next backend startup recreates the schema via
> Flyway.

```powershell
docker compose down -v
```

Then start MySQL again with `docker compose up -d` and start the backend. Re-running
`docker compose down` without `-v` preserves the database volume.
