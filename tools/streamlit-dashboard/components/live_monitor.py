from __future__ import annotations

from typing import Any

import pandas as pd
import plotly.graph_objects as go
import streamlit as st
from plotly.subplots import make_subplots

from api_client import ApiError
from components import (
    EVAL_PENDING_SELECT_KEY,
    NAV_PAGE_KEY,
    chart_layout,
    esc,
    fmt_battery,
    fmt_datetime,
    fmt_int,
    fmt_num,
    fmt_pct,
    fmt_rssi,
    fmt_text,
    get_api_client,
    handle_fragment_auth_loss,
    kv_grid_html,
    render_flash,
    render_metric_grid,
    render_notice,
    render_page_header,
    render_plotly_chart,
    render_section_header,
    session_id_of,
    set_flash,
    sparkline_svg,
    status_badge_html,
    status_is_active,
)

_REFRESH_OPTIONS: dict[str, int | None] = {
    "5 seconds": 5,
    "3 seconds": 3,
    "Off": None,
}
_STOPPABLE_STATUSES = {"CREATED", "MONITORING", "INTERRUPTED"}
_EVALUABLE_TERMINAL_STATUSES = {"COMPLETED", "INSUFFICIENT_DATA", "ANALYSIS_FAILED"}
_MAX_HISTORY_POINTS = 120


def _as_int(value: Any) -> int | None:
    try:
        return int(value) if value is not None else None
    except (TypeError, ValueError):
        return None


def _refresh_index(current: Any) -> int:
    for index, label in enumerate(_REFRESH_OPTIONS):
        if _REFRESH_OPTIONS[label] == current:
            return index
    return 0


def _append_history(latest_epoch: dict[str, Any], last_data_at: Any) -> None:
    epoch_index = _as_int(latest_epoch.get("epochIndex"))
    if epoch_index is None:
        return
    marker = "|".join(
        [
            str(epoch_index),
            str(latest_epoch.get("wristbandReceivedAt")),
            str(latest_epoch.get("hubReceivedAt")),
            str(last_data_at),
        ]
    )
    history = list(st.session_state.get("live_history") or [])
    if history and history[-1].get("_marker") == marker:
        return
    entry = {
        "_marker": marker,
        "epochIndex": epoch_index,
        "hrMean": latest_epoch.get("hrMean"),
        "hrMin": latest_epoch.get("hrMin"),
        "hrMax": latest_epoch.get("hrMax"),
        "spo2Mean": latest_epoch.get("spo2Mean"),
        "spo2Min": latest_epoch.get("spo2Min"),
        "spo2Max": latest_epoch.get("spo2Max"),
        "activityMean": latest_epoch.get("activityMean"),
        "skinTemp": latest_epoch.get("skinTemp"),
        "roomTemp": latest_epoch.get("roomTemp"),
        "humidity": latest_epoch.get("humidity"),
        "noiseDb": latest_epoch.get("noiseDb"),
        "snoreCount": latest_epoch.get("snoreCount"),
        "lightLux": latest_epoch.get("lightLux"),
    }
    if history and history[-1].get("epochIndex") == epoch_index:
        history[-1] = entry
    elif not history or epoch_index > history[-1].get("epochIndex", -1):
        history.append(entry)
    else:
        return
    st.session_state["live_history"] = history[-_MAX_HISTORY_POINTS:]


def _device_mini_html(device: dict[str, Any]) -> str:
    device_type = device.get("deviceType")
    if device_type == "WRISTBAND":
        type_label = "Wristband"
    elif device_type == "BEDSIDE_HUB":
        type_label = "Bedside hub"
    else:
        type_label = fmt_text(device_type)
    label = fmt_text(device.get("label"), missing="")
    title = f"{type_label} · {label}" if label else type_label
    status = device.get("status")
    meta = (
        f"UID {fmt_text(device.get('deviceUid'))} · Battery {fmt_battery(device.get('batteryPct'))} · "
        f"RSSI {fmt_rssi(device.get('signalRssi'))} · Last seen {fmt_datetime(device.get('lastSeenAt'))}"
    )
    return (
        f'<div class="sw-device-mini"><div class="sw-device-mini__head">'
        f'<span>{esc(title)}</span>{status_badge_html(status)}</div>'
        f'<div class="sw-device-mini__meta">{esc(meta)}</div></div>'
    )


def _render_hardware(
    readiness: dict[str, Any] | None,
    devices: list[dict[str, Any]],
    readiness_error: str | None,
    devices_error: str | None,
) -> None:
    render_section_header("Hardware readiness", "Live wristband and bedside hub status for starting a session.")
    if readiness_error:
        render_notice("Hardware readiness unavailable", readiness_error, tone="danger")
    if isinstance(readiness, dict):
        ready = readiness.get("ready")
        wristband_online = readiness.get("wristbandOnline")
        hub_online = readiness.get("bedsideHubOnline")
        cards = [
            {
                "label": "Pairing readiness",
                "value": "Ready" if ready is True else "Not ready" if ready is False else "--",
                "sub": "Both units online" if ready is True else "Waiting for both units",
                "tone": "success" if ready is True else "warning" if ready is False else "default",
            },
            {
                "label": "Wristband",
                "value": "Online" if wristband_online is True else "Offline" if wristband_online is False else "N/A",
                "sub": f"{fmt_int(readiness.get('pairedWristbands'))} paired",
                "tone": "success" if wristband_online is True else "warning",
            },
            {
                "label": "Bedside hub",
                "value": "Online" if hub_online is True else "Offline" if hub_online is False else "N/A",
                "sub": f"{fmt_int(readiness.get('pairedBedsideHubs'))} paired",
                "tone": "success" if hub_online is True else "warning",
            },
            {
                "label": "Offline threshold",
                "value": fmt_int(readiness.get("thresholdSeconds"), " s"),
                "sub": f"Server time {fmt_datetime(readiness.get('serverTime'))}",
                "tone": "default",
            },
        ]
        render_metric_grid(cards)
    if devices_error:
        render_notice("Device details unavailable", devices_error, tone="warning")
    elif devices:
        st.markdown(
            f'<div class="sw-device-mini-grid">{"".join(_device_mini_html(device) for device in devices)}</div>',
            unsafe_allow_html=True,
        )
    elif not readiness_error:
        render_notice(
            "No devices paired",
            "Pair one WRISTBAND and one BEDSIDE_HUB in the Devices section before starting a session.",
            tone="info",
        )


def _render_rolling_charts(history: list[dict[str, Any]], latest_epoch: dict[str, Any]) -> None:
    fallback = history[-1] if history else {}
    spark_definitions = [
        ("Activity mean", "activityMean", lambda value: fmt_num(value, 3), "#0d9488"),
        ("Noise", "noiseDb", lambda value: fmt_num(value, 1, " dB"), "#d97706"),
        ("Room temp", "roomTemp", lambda value: fmt_num(value, 1, " °C"), "#2563eb"),
        ("Skin temp", "skinTemp", lambda value: fmt_num(value, 2, " °C"), "#7c3aed"),
        ("Light", "lightLux", lambda value: fmt_num(value, 1, " lux"), "#ca8a04"),
    ]
    cards = []
    for label, key, formatter, color in spark_definitions:
        series = [row.get(key) for row in history if isinstance(row, dict)]
        current = latest_epoch.get(key) if isinstance(latest_epoch, dict) else fallback.get(key)
        value = formatter(current)
        cards.append(
            f'<div class="sw-metric sw-spark-card">'
            f'<div class="sw-metric__label">{esc(label)}</div>'
            f'<div class="sw-spark-row"><div class="sw-metric__value">{esc(value)}</div>'
            f"{sparkline_svg(series, color)}</div>"
            f'<div class="sw-metric__sub">Rolling points: {len(series)}</div></div>'
        )
    st.markdown(f'<div class="sw-metric-grid sw-spark-grid">{"".join(cards)}</div>', unsafe_allow_html=True)

    if len(history) < 2:
        st.caption("The cardio trend chart appears after at least two captured epochs.")
        return

    frame = pd.DataFrame(history)
    if "epochIndex" not in frame.columns:
        return
    frame["epochIndex"] = pd.to_numeric(frame["epochIndex"], errors="coerce")
    frame = frame.dropna(subset=["epochIndex"]).sort_values("epochIndex")
    if len(frame) < 2:
        return
    x_values = [int(value) for value in frame["epochIndex"].tolist()]

    def column_values(column: str) -> list[float | None]:
        if column not in frame.columns:
            return [None] * len(frame)
        numeric = pd.to_numeric(frame[column], errors="coerce")
        return [None if pd.isna(value) else float(value) for value in numeric.tolist()]

    fig = make_subplots(specs=[[{"secondary_y": True}]])
    fig.add_trace(
        go.Scatter(
            x=x_values,
            y=column_values("hrMean"),
            mode="lines+markers",
            name="HR mean",
            line={"color": "#4f46e5", "width": 2.4},
            marker={"size": 4, "color": "#4f46e5"},
            connectgaps=False,
            hovertemplate="Epoch %{x}<br>HR mean %{y:.1f} bpm<extra></extra>",
        ),
        secondary_y=False,
    )
    fig.add_trace(
        go.Scatter(
            x=x_values,
            y=column_values("spo2Mean"),
            mode="lines+markers",
            name="SpO2 mean",
            line={"color": "#0d9488", "width": 2.4},
            marker={"size": 4, "color": "#0d9488"},
            connectgaps=False,
            hovertemplate="Epoch %{x}<br>SpO2 mean %{y:.1f}%<extra></extra>",
        ),
        secondary_y=True,
    )
    chart_layout(fig, height=320, title="Cardio trend (rolling)")
    fig.update_xaxes(title_text="Epoch index")
    fig.update_yaxes(title_text="Heart rate (bpm)", secondary_y=False)
    fig.update_yaxes(title_text="SpO2 (%)", secondary_y=True)
    render_plotly_chart(fig, key="live_cardio_chart")


def _render_latest_epoch(
    latest_epoch: dict[str, Any] | None,
    telemetry_payload: dict[str, Any] | None,
    status: Any,
    live_latest_error: str | None,
) -> None:
    render_section_header("Latest merged epoch", "Newest merged wristband and bedside hub snapshot.")
    if live_latest_error:
        render_notice("Live epoch refresh failed", live_latest_error, tone="warning")
    if latest_epoch is None:
        if status_is_active(status):
            render_notice(
                "Waiting for telemetry",
                "No merged epoch has been recorded yet. Both the wristband and hub must upload data before a snapshot appears.",
                tone="info",
            )
        elif status:
            render_notice(
                "No live snapshot retained",
                "Live epoch history is kept only in this browser session while monitoring. Stored session data can be reviewed in Evaluation.",
                tone="info",
            )
        return

    if not status_is_active(status):
        st.caption("Showing the last live snapshot retained in this browser session.")
    epoch_index = latest_epoch.get("epochIndex")
    payload = telemetry_payload if isinstance(telemetry_payload, dict) else {}
    st.markdown(
        f'<div class="sw-inline-meta">Epoch {esc(fmt_int(epoch_index))} · Last data {esc(fmt_datetime(payload.get("lastDataAt")))} '
        f'· Wristband received {esc(fmt_datetime(latest_epoch.get("wristbandReceivedAt")))} '
        f'· Hub received {esc(fmt_datetime(latest_epoch.get("hubReceivedAt")))}</div>',
        unsafe_allow_html=True,
    )
    cards = [
        {
            "label": "Heart rate",
            "value": fmt_num(latest_epoch.get("hrMean"), 1, " bpm"),
            "sub": f"Min {fmt_num(latest_epoch.get('hrMin'), 1)} · Max {fmt_num(latest_epoch.get('hrMax'), 1)} · Std {fmt_num(latest_epoch.get('hrStd'), 1)}",
            "tone": "accent",
        },
        {
            "label": "SpO2",
            "value": fmt_pct(latest_epoch.get("spo2Mean")),
            "sub": f"Min {fmt_pct(latest_epoch.get('spo2Min'))} · Max {fmt_pct(latest_epoch.get('spo2Max'))} · Std {fmt_num(latest_epoch.get('spo2Std'), 1)}",
            "tone": "accent",
        },
        {
            "label": "Activity mean",
            "value": fmt_num(latest_epoch.get("activityMean"), 3),
            "sub": f"Max {fmt_num(latest_epoch.get('activityMax'), 3)} · Std {fmt_num(latest_epoch.get('activityStd'), 3)}",
            "tone": "default",
        },
        {
            "label": "Skin temperature",
            "value": fmt_num(latest_epoch.get("skinTemp"), 2, " °C"),
            "sub": f"Std {fmt_num(latest_epoch.get('skinTempStd'), 2)}",
            "tone": "default",
        },
        {
            "label": "Room temperature",
            "value": fmt_num(latest_epoch.get("roomTemp"), 1, " °C"),
            "sub": "Bedside hub sensor",
            "tone": "default",
        },
        {
            "label": "Humidity",
            "value": fmt_pct(latest_epoch.get("humidity"), 1),
            "sub": "Relative humidity",
            "tone": "default",
        },
        {
            "label": "Noise",
            "value": fmt_num(latest_epoch.get("noiseDb"), 1, " dB"),
            "sub": "Environmental noise",
            "tone": "default",
        },
        {
            "label": "Snore count",
            "value": fmt_int(latest_epoch.get("snoreCount")),
            "sub": "Events in epoch",
            "tone": "default",
        },
        {
            "label": "Light",
            "value": fmt_num(latest_epoch.get("lightLux"), 1, " lux"),
            "sub": "Ambient light",
            "tone": "default",
        },
    ]
    render_metric_grid(cards)
    history = st.session_state.get("live_history")
    history_list = history if isinstance(history, list) else []
    _render_rolling_charts(history_list, latest_epoch)


def _render_live_body() -> None:
    api = get_api_client()
    render_flash("live_flash")
    refresh_seconds = st.session_state.get("live_refresh_seconds")
    if refresh_seconds is None:
        st.caption("Auto-refresh is off. Use Refresh now to poll again.")
    else:
        st.caption(f"Auto-refresh is on: polling every {refresh_seconds} seconds.")

    readiness: dict[str, Any] | None = None
    readiness_error: str | None = None
    try:
        readiness = api.get_readiness()
    except ApiError as exc:
        if handle_fragment_auth_loss(exc):
            return
        readiness_error = str(exc)

    devices: list[dict[str, Any]] = []
    devices_error: str | None = None
    try:
        devices = api.list_devices()
    except ApiError as exc:
        if handle_fragment_auth_loss(exc):
            return
        devices_error = str(exc)

    active: dict[str, Any] | None = None
    active_error: str | None = None
    try:
        active = api.get_active_session()
    except ApiError as exc:
        if handle_fragment_auth_loss(exc):
            return
        active_error = str(exc)

    session_id = _as_int(st.session_state.get("live_session_id"))
    active_sid = session_id_of(active) if isinstance(active, dict) else None
    if active_sid is not None and active_sid != session_id:
        st.session_state["live_session_id"] = active_sid
        st.session_state["live_history"] = []
        st.session_state["live_tracked_key"] = None
        st.session_state["live_last_snapshot"] = None
        session_id = active_sid

    status_payload: dict[str, Any] | None = None
    status_error: str | None = None
    session_not_found_message: str | None = None
    if session_id is not None:
        try:
            status_payload = api.get_session_status(session_id)
        except ApiError as exc:
            if handle_fragment_auth_loss(exc):
                return
            if exc.status_code == 404:
                session_not_found_message = str(exc)
                for key in (
                    "live_session_id",
                    "live_history",
                    "live_tracked_key",
                    "live_last_snapshot",
                    "live_last_status",
                ):
                    st.session_state.pop(key, None)
                session_id = None
                active = None
            else:
                status_error = str(exc)
                if isinstance(active, dict):
                    status_payload = active

    session_view = status_payload if isinstance(status_payload, dict) else active if isinstance(active, dict) else None
    status = session_view.get("status") if isinstance(session_view, dict) else None
    active_exists = isinstance(active, dict)

    live_payload: dict[str, Any] | None = None
    live_latest_error: str | None = None
    if session_id is not None and status_is_active(status):
        try:
            live_payload = api.get_live_latest(session_id)
        except ApiError as exc:
            if handle_fragment_auth_loss(exc):
                return
            live_latest_error = str(exc)
        if isinstance(live_payload, dict) and live_payload.get("latestEpoch") is not None:
            st.session_state["live_last_snapshot"] = live_payload
            _append_history(live_payload["latestEpoch"], live_payload.get("lastDataAt"))

    _render_hardware(readiness, devices, readiness_error, devices_error)

    render_section_header("Session control", "Start when both units are ready; stop queues ML analysis for the session.")
    ready = readiness.get("ready") is True if isinstance(readiness, dict) else False
    stoppable = status in _STOPPABLE_STATUSES
    can_start = (not active_exists) and active_error is None and ready
    if active_exists:
        start_help = "An active session already exists."
    elif active_error:
        start_help = "Active session lookup failed; refresh before starting."
    elif not isinstance(readiness, dict):
        start_help = "Hardware readiness is unavailable."
    elif not ready:
        start_help = "Both WRISTBAND and BEDSIDE_HUB must be online to start."
    else:
        start_help = None
    if status == "ANALYZING":
        stop_help = "The session is already analyzing."
    elif active_exists and not stoppable:
        stop_help = "Only CREATED, MONITORING, or INTERRUPTED sessions can be stopped."
    else:
        stop_help = None

    control_columns = st.columns([1, 1.15, 1.15, 1.5], vertical_alignment="bottom")
    with control_columns[0]:
        start_clicked = st.button(
            "Start session",
            key="live_start",
            type="primary",
            width="stretch",
            disabled=not can_start,
            help=start_help,
        )
    stop_clicked = False
    cancel_clicked = False
    open_eval_clicked = False
    if active_exists:
        with control_columns[1]:
            stop_clicked = st.button(
                "Stop & analyze",
                key="live_stop",
                width="stretch",
                disabled=not stoppable,
                help=stop_help,
            )
        with control_columns[2]:
            cancel_clicked = st.button(
                "Cancel session",
                key="live_cancel",
                width="stretch",
                disabled=not active_exists,
                help="Cancel is available while the session is active or analyzing.",
            )
    can_open_eval = (
        not active_exists
        and session_id is not None
        and status in _EVALUABLE_TERMINAL_STATUSES
    )
    if can_open_eval:
        with control_columns[3]:
            open_eval_clicked = st.button(
                "Open in Evaluation",
                key="live_open_eval",
                width="stretch",
            )

    action_error: str | None = None
    if start_clicked:
        try:
            created = api.start_session()
            new_session_id = session_id_of(created)
            if new_session_id is not None:
                st.session_state["live_session_id"] = new_session_id
            st.session_state["live_history"] = []
            st.session_state["live_tracked_key"] = None
            st.session_state["live_last_snapshot"] = None
            set_flash(
                "live_flash",
                "success",
                "Session started",
                f"Session #{fmt_int(new_session_id)} is waiting for device acknowledgment and data.",
            )
            st.rerun(scope="fragment")
        except ApiError as exc:
            if handle_fragment_auth_loss(exc):
                return
            action_error = str(exc)
    elif stop_clicked and session_id is not None:
        try:
            stopped = api.stop_session(session_id)
            returned_id = session_id_of(stopped)
            if returned_id is not None:
                st.session_state["live_session_id"] = returned_id
            set_flash(
                "live_flash",
                "info",
                "Stop requested",
                f"Session #{session_id} moved to ANALYZING. Stop commands were queued for the devices.",
            )
            st.rerun(scope="fragment")
        except ApiError as exc:
            if handle_fragment_auth_loss(exc):
                return
            action_error = str(exc)
    elif cancel_clicked and session_id is not None:
        try:
            cancelled = api.cancel_session(session_id)
            returned_id = session_id_of(cancelled)
            if returned_id is not None:
                st.session_state["live_session_id"] = returned_id
            set_flash(
                "live_flash",
                "warning",
                "Session cancelled",
                f"Session #{session_id} was cancelled and will not produce a report.",
            )
            st.rerun(scope="fragment")
        except ApiError as exc:
            if handle_fragment_auth_loss(exc):
                return
            action_error = str(exc)
    elif open_eval_clicked and session_id is not None:
        st.session_state[EVAL_PENDING_SELECT_KEY] = session_id
        st.session_state[NAV_PAGE_KEY] = "Evaluation"
        st.rerun()

    if action_error:
        render_notice("Session action failed", action_error, tone="danger")
    if session_not_found_message:
        render_notice("Previous session unavailable", session_not_found_message, tone="warning")
    if active_error:
        render_notice("Active session lookup failed", active_error, tone="danger")
    elif status_error:
        render_notice("Session status refresh failed", status_error, tone="warning")

    if session_id is None:
        render_notice(
            "No active session",
            "Start a session after both the wristband and bedside hub are online. Live merged epochs will appear here as they arrive.",
            tone="info",
        )
        return

    if isinstance(session_view, dict):
        session_kv_items = [
            ("Epochs", fmt_int(session_view.get("epochCount"))),
            ("Epoch length", fmt_int(session_view.get("epochDurationSec"), " s")),
            ("Started", fmt_datetime(session_view.get("startedAt"))),
            ("Ended", fmt_datetime(session_view.get("endedAt"))),
            ("Last data", fmt_datetime(session_view.get("lastDataAt"))),
            ("Wristband sync", fmt_datetime(session_view.get("wristbandLastSyncAt"))),
            ("Hub sync", fmt_datetime(session_view.get("hubLastSyncAt"))),
            ("Wristband stop ACK", fmt_datetime(session_view.get("wristbandStopAckAt"))),
            ("Hub stop ACK", fmt_datetime(session_view.get("hubStopAckAt"))),
            ("Server time", fmt_datetime(session_view.get("serverTime"))),
        ]
        st.markdown(
            f'<div class="sw-card sw-session-card">'
            f'<div class="sw-session-head"><div><div class="sw-kicker">Current session</div>'
            f'<div class="sw-session-title">Session #{esc(session_id)} {status_badge_html(status)}</div></div>'
            f'<div class="sw-session-epochs">{esc(fmt_int(session_view.get("epochCount")))} epochs</div></div>'
            f"{kv_grid_html(session_kv_items)}</div>",
            unsafe_allow_html=True,
        )
    else:
        render_notice(
            "Session details unavailable",
            "The stored session could not be refreshed. Try Refresh now or check the backend connection.",
            tone="warning",
        )

    if status == "INTERRUPTED":
        render_notice(
            "Session interrupted",
            "Telemetry may be temporarily missing while the session remains active. The backend keeps monitoring for device recovery.",
            tone="warning",
        )
    elif status == "ANALYZING":
        render_notice(
            "Analysis in progress",
            "Capture has ended and ML analysis is running asynchronously. Stop acknowledgements and status are shown above.",
            tone="info",
        )
    elif status == "INSUFFICIENT_DATA":
        message = fmt_text(
            session_view.get("errorMessage") if isinstance(session_view, dict) else None,
            missing="The backend reported insufficient usable epochs for analysis.",
        )
        render_notice("Insufficient data", message, tone="warning")
        st.caption("Open Evaluation for available truthfulness metadata and data-quality warnings.")
    elif status == "ANALYSIS_FAILED":
        message = fmt_text(
            session_view.get("errorMessage") if isinstance(session_view, dict) else None,
            missing="The backend did not return an error message.",
        )
        render_notice("Analysis failed", message, tone="danger")
        render_notice(
            "Truthfulness metadata unavailable",
            "The backend removes derived data when analysis fails, so report metrics, quality warnings, and apnea metadata are not available for this session.",
            tone="warning",
        )
    elif status == "COMPLETED":
        render_notice("Analysis complete", "The sleep report is ready in Evaluation.", tone="success")
    elif status == "CANCELLED":
        message = fmt_text(
            session_view.get("errorMessage") if isinstance(session_view, dict) else None,
            missing="This session was cancelled and has no report.",
        )
        render_notice("Session cancelled", message, tone="warning")
    elif status and isinstance(session_view, dict) and session_view.get("errorMessage"):
        render_notice("Session notice", str(session_view.get("errorMessage")), tone="warning")

    stored_snapshot = st.session_state.get("live_last_snapshot")
    telemetry_payload: dict[str, Any] | None = None
    if isinstance(live_payload, dict) and live_payload.get("latestEpoch") is not None:
        telemetry_payload = live_payload
    elif isinstance(stored_snapshot, dict) and session_id_of(stored_snapshot) == session_id:
        telemetry_payload = stored_snapshot
    latest_epoch = telemetry_payload.get("latestEpoch") if isinstance(telemetry_payload, dict) else None
    _render_latest_epoch(latest_epoch, telemetry_payload, status, live_latest_error)


def render_live_monitor() -> None:
    render_page_header(
        "Live Monitor",
        "Hardware readiness, session lifecycle controls, and the latest merged telemetry.",
        kicker="Real-time monitoring",
    )
    if "live_refresh_seconds" not in st.session_state:
        st.session_state["live_refresh_seconds"] = 5
    refresh_columns = st.columns([1.4, 1.1, 2.8], vertical_alignment="bottom")
    with refresh_columns[0]:
        choice = st.selectbox(
            "Auto-refresh",
            list(_REFRESH_OPTIONS.keys()),
            index=_refresh_index(st.session_state.get("live_refresh_seconds")),
            key="live_refresh_choice",
            help="Controls fragment polling while this page is open. Choose Off to poll only on demand.",
        )
    refresh_seconds = _REFRESH_OPTIONS.get(choice, 5)
    st.session_state["live_refresh_seconds"] = refresh_seconds
    with refresh_columns[1]:
        st.button("Refresh now", key="live_refresh_now", width="stretch")
    with refresh_columns[2]:
        st.caption("Auto-refresh runs only while this tab is open. Missing sensor readings appear as -- or N/A.")

    @st.fragment(run_every=refresh_seconds)
    def _live_body() -> None:
        _render_live_body()

    _live_body()
