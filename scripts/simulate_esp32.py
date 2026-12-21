#!/usr/bin/env python3
"""Dual-unit ESP32-C3 simulator for AI Sleep Analysis (Phase 2 Step 4).

Uses Python standard library only. Simulates a paired WRISTBAND + BEDSIDE_HUB:
- Heartbeats and command polling
- START acknowledgement (CREATED -> MONITORING)
- Streaming 30 s epochs (accelerated via --time-scale)
- Out-of-range reading injection (null + logged to invalid_reading_logs)
- Temporary unit dropout + /batch backfill + duplicate retry idempotency check
- STOP command polling, final flush, and STOP acknowledgement
"""

from __future__ import annotations

import argparse
import json
import random
import sys
import time
import urllib.error
import urllib.request
import uuid
from typing import Any


def http_json(
    method: str,
    url: str,
    payload: Any | None = None,
    headers: dict[str, str] | None = None,
    expected_statuses: tuple[int, ...] = (200,),
) -> tuple[int, Any]:
    req_headers = {"Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    data: bytes | None = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        req_headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8")
            body = json.loads(raw) if raw else None
            if resp.status not in expected_statuses:
                raise RuntimeError(f"{method} {url} returned HTTP {resp.status}: {body}")
            return resp.status, body
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        try:
            body = json.loads(raw) if raw else None
        except json.JSONDecodeError:
            body = raw
        if err.code in expected_statuses:
            return err.code, body
        raise RuntimeError(f"{method} {url} failed with HTTP {err.code}: {body}") from err


def make_wristband_epoch(
    session_id: int, epoch_index: int, rng: random.Random, inject_invalid: bool
) -> dict[str, Any]:
    hr_mean = round(rng.uniform(56.0, 68.0), 1)
    spo2_mean = round(rng.uniform(95.5, 98.5), 1)
    activity_mean = round(rng.uniform(0.0, 0.08), 3)
    skin_temp = round(rng.uniform(33.0, 34.2), 2)

    if inject_invalid:
        # Deliberately out of [30, 200] to verify null + invalid_reading_logs
        hr_mean = 250.0

    return {
        "sessionId": session_id,
        "epochIndex": epoch_index,
        "hrMean": hr_mean,
        "hrMin": round(rng.uniform(50.0, 55.5), 1),
        "hrMax": round(rng.uniform(68.5, 78.0), 1),
        "hrStd": round(rng.uniform(1.0, 3.5), 2),
        "spo2Mean": spo2_mean,
        "spo2Min": round(max(93.0, spo2_mean - 1.5), 1),
        "spo2Max": round(min(100.0, spo2_mean + 0.8), 1),
        "spo2Std": round(rng.uniform(0.2, 0.9), 2),
        "activityMean": activity_mean,
        "activityStd": round(rng.uniform(0.0, 0.03), 3),
        "activityMax": round(activity_mean + rng.uniform(0.01, 0.12), 3),
        "skinTemp": skin_temp,
        "skinTempStd": round(rng.uniform(0.02, 0.15), 2),
    }


def make_hub_epoch(
    session_id: int, epoch_index: int, rng: random.Random, inject_invalid: bool
) -> dict[str, Any]:
    humidity = round(rng.uniform(42.0, 55.0), 1)
    if inject_invalid:
        # Deliberately out of [0, 100] to verify hub validation
        humidity = 125.0

    return {
        "sessionId": session_id,
        "epochIndex": epoch_index,
        "roomTemp": round(rng.uniform(19.5, 22.0), 1),
        "humidity": humidity,
        "noiseDb": round(rng.uniform(28.0, 36.0), 1),
        "snoreCount": rng.choice([0, 0, 0, 1]),
        "lightLux": round(rng.uniform(0.5, 3.5), 1),
    }


def device_headers(uid: str, key: str) -> dict[str, str]:
    return {"X-Device-Uid": uid, "X-Device-Key": key}


def jwt_headers(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def main() -> int:
    parser = argparse.ArgumentParser(description="Simulate paired ESP32-C3 wristband & bedside hub.")
    parser.add_argument("--base-url", default="http://localhost:8080", help="Backend base URL")
    parser.add_argument("--email", help="Existing user email (login)")
    parser.add_argument("--password", help="Existing user password (login)")
    parser.add_argument("--access-token", help="Existing JWT access token")
    parser.add_argument("--auto-register", action="store_true", help="Register a fresh demo user")
    parser.add_argument("--wb-uid", help="Existing wristband UID")
    parser.add_argument("--wb-key", help="Existing wristband key")
    parser.add_argument("--hub-uid", help="Existing bedside hub UID")
    parser.add_argument("--hub-key", help="Existing bedside hub key")
    parser.add_argument("--epochs", type=int, default=10, help="Number of 30s epochs to stream")
    parser.add_argument(
        "--time-scale",
        type=float,
        default=300.0,
        help="Speed multiplier relative to 30s epochs (0 = no sleep between epochs)",
    )
    parser.add_argument(
        "--dropout-unit",
        choices=("none", "wristband", "hub"),
        default="hub",
        help="Which unit simulates a temporary Wi-Fi dropout + /batch backfill",
    )
    parser.add_argument("--dropout-start", type=int, default=3, help="Epoch index where dropout starts")
    parser.add_argument("--dropout-count", type=int, default=3, help="Number of buffered dropout epochs")
    parser.add_argument("--no-invalid", action="store_true", help="Disable out-of-range reading injection")
    parser.add_argument("--seed", type=int, default=42, help="PRNG seed for repeatable simulation")
    args = parser.parse_args()

    if args.epochs < 1:
        print("ERROR: --epochs must be >= 1", file=sys.stderr)
        return 2

    base = args.base_url.rstrip("/")
    api = f"{base}/api/v1"
    rng = random.Random(args.seed)
    sleep_sec = 0.0 if args.time_scale <= 0 else (30.0 / args.time_scale)

    print(f"[sim] Target={api} epochs={args.epochs} timeScale={args.time_scale} (step={sleep_sec:.3f}s)")

    # 1. Authenticate user
    token = args.access_token
    if not token:
        if args.auto_register:
            demo_email = f"sim-{uuid.uuid4().hex[:10]}@example.com"
            demo_pass = "SimPass123!"
            _, body = http_json(
                "POST",
                f"{api}/auth/register",
                {"name": "ESP32 Simulator", "email": demo_email, "password": demo_pass},
                expected_statuses=(201,),
            )
            token = body["accessToken"]
            print(f"[sim] Registered demo user: {demo_email}")
        elif args.email and args.password:
            _, body = http_json(
                "POST",
                f"{api}/auth/login",
                {"email": args.email, "password": args.password},
                expected_statuses=(200,),
            )
            token = body["accessToken"]
            print(f"[sim] Logged in as: {args.email}")
        else:
            print("ERROR: Provide --auto-register, --access-token, or --email + --password.", file=sys.stderr)
            return 2

    # 2. Pair or use provided devices
    wb_uid, wb_key = args.wb_uid, args.wb_key
    hub_uid, hub_key = args.hub_uid, args.hub_key
    if not (wb_uid and wb_key):
        wb_uid = f"SIM-WB-{uuid.uuid4().hex[:8].upper()}"
        _, body = http_json(
            "POST",
            f"{api}/devices/pair",
            {
                "deviceUid": wb_uid,
                "deviceType": "WRISTBAND",
                "label": "Sim Wristband",
                "firmwareVersion": "sim-1.0.0",
            },
            headers=jwt_headers(token),
            expected_statuses=(201,),
        )
        wb_key = body["deviceKey"]
        print(f"[sim] Paired WRISTBAND: {wb_uid}")

    if not (hub_uid and hub_key):
        hub_uid = f"SIM-HUB-{uuid.uuid4().hex[:8].upper()}"
        _, body = http_json(
            "POST",
            f"{api}/devices/pair",
            {
                "deviceUid": hub_uid,
                "deviceType": "BEDSIDE_HUB",
                "label": "Sim Bedside Hub",
                "firmwareVersion": "sim-1.0.0",
            },
            headers=jwt_headers(token),
            expected_statuses=(201,),
        )
        hub_key = body["deviceKey"]
        print(f"[sim] Paired BEDSIDE_HUB: {hub_uid}")

    wb_hdr = device_headers(wb_uid, wb_key)
    hub_hdr = device_headers(hub_uid, hub_key)

    # 3. Initial heartbeats so both units are ONLINE
    _, hb_wb = http_json(
        "POST",
        f"{api}/iot/heartbeat",
        {"batteryPct": 92, "signalRssi": -54, "firmwareVersion": "sim-1.0.0"},
        headers=wb_hdr,
    )
    _, hb_hub = http_json(
        "POST",
        f"{api}/iot/heartbeat",
        {"batteryPct": 100, "signalRssi": -48, "firmwareVersion": "sim-1.0.0"},
        headers=hub_hdr,
    )
    print(f"[sim] Heartbeats OK (serverTime={hb_wb['serverTime']}, epochDurationSec={hb_hub['epochDurationSec']})")

    # 4. Start session
    _, session = http_json(
        "POST",
        f"{api}/sessions/start",
        headers=jwt_headers(token),
        expected_statuses=(201,),
    )
    session_id = session["id"]
    print(f"[sim] Started session id={session_id} status={session['status']}")

    # 5. Poll commands and ack START on both units
    for label, uid, hdr in (("WRISTBAND", wb_uid, wb_hdr), ("BEDSIDE_HUB", hub_uid, hub_hdr)):
        _, cmd = http_json("GET", f"{api}/iot/devices/{uid}/command", headers=hdr)
        if cmd["pendingCommand"] != "START" or cmd["pendingSessionId"] != session_id:
            raise RuntimeError(f"{label} expected START for session {session_id}, got {cmd}")
        _, ack = http_json(
            "POST",
            f"{api}/iot/devices/{uid}/ack",
            {"command": "START", "sessionId": session_id},
            headers=hdr,
        )
        print(f"[sim] {label} acked START -> session status={ack['sessionStatus']}")

    # 6. Stream epochs with optional invalid reading and dropout + batch backfill + retry
    dropout_end = args.dropout_start + args.dropout_count
    buffer_key = "wristband" if args.dropout_unit == "wristband" else "hub"
    buffered: list[dict[str, Any]] = []
    invalid_epoch = 1 if (not args.no_invalid and args.epochs > 1) else (0 if not args.no_invalid else -1)
    backfill_checked = False
    last_epoch_count = 0

    for idx in range(args.epochs):
        in_dropout = args.dropout_unit != "none" and args.dropout_start <= idx < dropout_end
        wb_payload = make_wristband_epoch(session_id, idx, rng, inject_invalid=(idx == invalid_epoch))
        hub_payload = make_hub_epoch(session_id, idx, rng, inject_invalid=(idx == invalid_epoch))

        if args.dropout_unit == "wristband" and in_dropout:
            buffered.append(wb_payload)
            print(f"[sim] epoch {idx}: WRISTBAND dropout (buffered {len(buffered)})")
        else:
            _, res = http_json("POST", f"{api}/iot/telemetry/wristband", wb_payload, headers=wb_hdr)
            last_epoch_count = res["epochCount"]
            if res["invalidFieldCount"] > 0:
                print(
                    f"[sim] epoch {idx}: WRISTBAND invalidFieldCount={res['invalidFieldCount']} "
                    f"(expected out-of-range test)"
                )

        if args.dropout_unit == "hub" and in_dropout:
            buffered.append(hub_payload)
            print(f"[sim] epoch {idx}: BEDSIDE_HUB dropout (buffered {len(buffered)})")
        else:
            _, res = http_json("POST", f"{api}/iot/telemetry/hub", hub_payload, headers=hub_hdr)
            last_epoch_count = res["epochCount"]
            if res["invalidFieldCount"] > 0:
                print(
                    f"[sim] epoch {idx}: BEDSIDE_HUB invalidFieldCount={res['invalidFieldCount']} "
                    f"(expected out-of-range test)"
                )

        # Flush buffered batch as soon as the dropout window ends + test duplicate retry
        if buffered and idx == dropout_end:
            batch_hdr = wb_hdr if args.dropout_unit == "wristband" else hub_hdr
            batch_body = {buffer_key: buffered}
            _, first = http_json("POST", f"{api}/iot/telemetry/batch", batch_body, headers=batch_hdr)
            _, retry = http_json("POST", f"{api}/iot/telemetry/batch", batch_body, headers=batch_hdr)
            if first["epochCount"] != retry["epochCount"]:
                raise RuntimeError(
                    f"Batch retry changed epochCount: first={first['epochCount']} retry={retry['epochCount']}"
                )
            last_epoch_count = retry["epochCount"]
            backfill_checked = True
            print(
                f"[sim] {args.dropout_unit.upper()} reconnected: batch backfill ({len(buffered)} epochs) "
                f"+ duplicate retry OK (epochCount={last_epoch_count})"
            )
            buffered.clear()

        if idx % 10 == 0 and idx > 0:
            http_json("POST", f"{api}/iot/heartbeat", {"batteryPct": max(20, 92 - idx // 20)}, headers=wb_hdr)
            http_json("POST", f"{api}/iot/heartbeat", {"batteryPct": 100}, headers=hub_hdr)

        if sleep_sec > 0 and idx < args.epochs - 1:
            time.sleep(sleep_sec)

    # 7. Stop session
    _, stopped = http_json(
        "POST",
        f"{api}/sessions/{session_id}/stop",
        headers=jwt_headers(token),
        expected_statuses=(202,),
    )
    print(f"[sim] Requested STOP -> HTTP 202 status={stopped['status']} endedAt={stopped['endedAt']}")

    # 8. Flush any remaining buffered epochs during drain window, then ack STOP
    if buffered:
        batch_hdr = wb_hdr if args.dropout_unit == "wristband" else hub_hdr
        batch_body = {buffer_key: buffered}
        _, first = http_json("POST", f"{api}/iot/telemetry/batch", batch_body, headers=batch_hdr)
        _, retry = http_json("POST", f"{api}/iot/telemetry/batch", batch_body, headers=batch_hdr)
        if first["epochCount"] != retry["epochCount"]:
            raise RuntimeError(
                f"Drain batch retry changed epochCount: first={first['epochCount']} retry={retry['epochCount']}"
            )
        last_epoch_count = retry["epochCount"]
        backfill_checked = True
        print(
            f"[sim] Drain-window batch backfill ({len(buffered)} epochs) "
            f"+ duplicate retry OK (epochCount={last_epoch_count})"
        )
        buffered.clear()

    for label, uid, hdr in (("WRISTBAND", wb_uid, wb_hdr), ("BEDSIDE_HUB", hub_uid, hub_hdr)):
        _, cmd = http_json("GET", f"{api}/iot/devices/{uid}/command", headers=hdr)
        if cmd["pendingCommand"] != "STOP" or cmd["pendingSessionId"] != session_id:
            raise RuntimeError(f"{label} expected STOP for session {session_id}, got {cmd}")
        _, ack = http_json(
            "POST",
            f"{api}/iot/devices/{uid}/ack",
            {"command": "STOP", "sessionId": session_id},
            headers=hdr,
        )
        print(f"[sim] {label} acked STOP -> session status={ack['sessionStatus']}")

    # 9. Verify final status & live-latest
    _, status = http_json("GET", f"{api}/sessions/{session_id}/status", headers=jwt_headers(token))
    _, latest = http_json("GET", f"{api}/sessions/{session_id}/live-latest", headers=jwt_headers(token))
    print(
        f"[sim] Final status={status['status']} epochCount={status['epochCount']} "
        f"wbStopAck={status['wristbandStopAckAt']} hubStopAck={status['hubStopAckAt']} "
        f"latestEpoch={latest['latestEpoch']['epochIndex'] if latest['latestEpoch'] else None}"
    )

    if status["epochCount"] != args.epochs:
        raise RuntimeError(f"Expected epochCount={args.epochs}, got {status['epochCount']}")
    if args.dropout_unit != "none" and args.dropout_count > 0 and not backfill_checked:
        print("[sim] NOTE: dropout window did not trigger (check --dropout-start vs --epochs)")

    print("[sim] SUCCESS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
