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
- **Build Step 2:** Refactor package `com.yasirkhan.ai_sleep_analysis` → `com.yasirkhan.sa`, Flyway migration, entities, and repositories (using `JAVA_HOME=C:\Program Files\Java\jdk-21.0.12.1` and `.\mvnw.cmd`). Wait for user OK on Step 2 plan before editing code.
