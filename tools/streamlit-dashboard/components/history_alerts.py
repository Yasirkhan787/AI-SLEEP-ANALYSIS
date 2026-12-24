from __future__ import annotations

import math
from datetime import datetime
from typing import Any

import plotly.graph_objects as go
import streamlit as st
from plotly.subplots import make_subplots

from api_client import ApiClient, ApiError
from components import (
    EVAL_PENDING_SELECT_KEY,
    NAV_PAGE_KEY,
    badge_html,
    chart_layout,
    esc,
    fmt_bool,
    fmt_datetime,
    fmt_duration,
    fmt_int,
    fmt_num,
    fmt_pct,
    fmt_short_minutes,
    fmt_text,
    get_api_client,
    kv_grid_html,
    parse_instant,
    recommendation_card_html,
    render_metric_grid,
    render_notice,
    render_page_header,
    render_plotly_chart,
    render_section_header,
    risk_badge_html,
    session_expired,
    session_id_of,
    status_badge_html,
    status_is_active,
)

_RANGE_OPTIONS: dict[str, str] = {
    "24 hours": "day",
    "7 days": "week",
    "30 days": "month",
}
_PAGE_SIZE_OPTIONS: dict[str, int] = {
    "5 per page": 5,
    "10 per page": 10,
    "20 per page": 20,
    "50 per page": 50,
}
_EVALUATION_PAGE = "Evaluation"


def _number(value: Any) -> float | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    if math.isnan(number) or math.isinf(number):
        return None
    return number


def _int(value: Any) -> int | None:
    number = _number(value)
    return int(number) if number is not None else None


def _reset_history_page() -> None:
    st.session_state["history_page"] = 0


def _set_history_page(page: int) -> None:
    st.session_state["history_page"] = max(0, int(page))


def _open_in_evaluation(session_id: int) -> None:
    st.session_state[EVAL_PENDING_SELECT_KEY] = session_id
    st.session_state[NAV_PAGE_KEY] = _EVALUATION_PAGE
    st.rerun()


def _trend_figure(trend: Any) -> Any | None:
    points = [point for point in trend if isinstance(point, dict)] if isinstance(trend, list) else []
    if not points:
        return None
    parsed = [parse_instant(point.get("startedAt")) for point in points]
    timed = all(isinstance(value, datetime) for value in parsed)
    x_values: list[Any] = []
    labels: list[str] = []
    for index, point in enumerate(points):
        sid = session_id_of(point)
        labels.append(f"Session #{fmt_int(sid)}" if sid is not None else f"Session {index + 1}")
        if timed:
            x_values.append(parsed[index])
        else:
            x_values.append(labels[-1])
    scores: list[float | None] = []
    durations: list[float | None] = []
    score_custom: list[list[str]] = []
    duration_custom: list[list[str]] = []
    for label, point in zip(labels, points):
        score = _number(point.get("sleepScore"))
        efficiency = _number(point.get("sleepEfficiency"))
        minutes = _number(point.get("totalSleepMinutes"))
        quality = fmt_text(point.get("qualityLabel"))
        scores.append(score)
        durations.append(round(minutes / 60.0, 2) if minutes is not None else None)
        score_custom.append([fmt_pct(efficiency), quality, label])
        duration_custom.append([fmt_duration(minutes), quality, label])
    if not any(value is not None for value in scores) and not any(value is not None for value in durations):
        return None
    fig = make_subplots(specs=[[{"secondary_y": True}]])
    fig.add_trace(
        go.Bar(
            x=x_values,
            y=durations,
            name="Total sleep (h)",
            marker={"color": "#c7d2fe", "line": {"color": "#a5b4fc", "width": 0.7}},
            customdata=duration_custom,
            hovertemplate="%{customdata[2]}<br>Total sleep %{customdata[0]}<br>Quality %{customdata[1]}<extra></extra>",
        ),
        secondary_y=True,
    )
    fig.add_trace(
        go.Scatter(
            x=x_values,
            y=scores,
            mode="lines+markers",
            name="Sleep score",
            line={"color": "#4f46e5", "width": 2.4},
            marker={"size": 7, "color": "#4f46e5", "line": {"color": "#ffffff", "width": 1.5}},
            connectgaps=False,
            customdata=score_custom,
            hovertemplate="%{customdata[2]}<br>Sleep score %{y:.1f}<br>Efficiency %{customdata[0]}<br>Quality %{customdata[1]}<extra></extra>",
        ),
        secondary_y=False,
    )
    chart_layout(fig, height=330, title="Sleep score and duration trend", hovermode="x unified")
    if timed:
        fig.update_xaxes(tickformat="%b %d")
    fig.update_yaxes(title_text="Sleep score", range=[0, 105], secondary_y=False)
    fig.update_yaxes(title_text="Total sleep (hours)", rangemode="tozero", secondary_y=True)
    return fig


def _render_history_summary(summary: dict[str, Any] | None, error: str | None) -> None:
    render_section_header(
        "Summary trend",
        "Aggregated only from COMPLETED sessions inside the selected range.",
    )
    if error:
        render_notice("Summary unavailable", error, tone="warning")
    if not isinstance(summary, dict):
        if not error:
            render_notice("Summary unavailable", "The backend did not return a history summary.", tone="warning")
        return
    range_text = fmt_text(summary.get("range"), missing="--")
    range_meta = (
        f"Range {range_text.upper()} · {fmt_datetime(summary.get('from'))} to {fmt_datetime(summary.get('to'))} "
        "· Completed sessions only"
    )
    st.markdown(f'<div class="sw-inline-meta">{esc(range_meta)}</div>', unsafe_allow_html=True)
    cards = [
        {
            "label": "Completed sessions",
            "value": fmt_int(summary.get("sessionCount")),
            "sub": "Stored reports in range",
            "tone": "accent",
        },
        {
            "label": "Average sleep score",
            "value": fmt_num(summary.get("averageSleepScore"), 1),
            "sub": "Across completed sessions",
            "tone": "default",
        },
        {
            "label": "Average efficiency",
            "value": fmt_pct(summary.get("averageSleepEfficiency")),
            "sub": "Total sleep over time in bed",
            "tone": "default",
        },
        {
            "label": "Average total sleep",
            "value": fmt_duration(summary.get("averageTotalSleepMinutes")),
            "sub": fmt_num(summary.get("averageTotalSleepMinutes"), 1, " min"),
            "tone": "default",
        },
        {
            "label": "Average time in bed",
            "value": fmt_duration(summary.get("averageTimeInBedMinutes")),
            "sub": fmt_num(summary.get("averageTimeInBedMinutes"), 1, " min"),
            "tone": "default",
        },
        {
            "label": "Average sleep onset",
            "value": fmt_short_minutes(summary.get("averageSleepOnsetMinutes")),
            "sub": "Time to fall asleep",
            "tone": "default",
        },
        {
            "label": "Average awakenings",
            "value": fmt_num(summary.get("averageAwakenings"), 1),
            "sub": "Estimated per session",
            "tone": "default",
        },
        {
            "label": "Average stress score",
            "value": fmt_num(summary.get("averageStressScore"), 1),
            "sub": "Wellness estimate",
            "tone": "default",
        },
        {
            "label": "Average heart rate",
            "value": fmt_num(summary.get("averageHeartRate"), 1, " bpm"),
            "sub": "Completed sessions",
            "tone": "default",
        },
        {
            "label": "Average SpO2",
            "value": fmt_pct(summary.get("averageSpo2")),
            "sub": "Completed sessions",
            "tone": "default",
        },
    ]
    render_metric_grid(cards)
    fig = _trend_figure(summary.get("trend"))
    if fig is None:
        render_notice(
            "No trend points",
            "No completed session scores or sleep durations are available in this range yet.",
            tone="info",
        )
    else:
        render_plotly_chart(fig, key="history_trend_chart")


def _session_header_html(session_id: int | None, status: Any, started_at: Any, ended_at: Any, epoch_count: Any) -> str:
    sid_text = fmt_int(session_id) if session_id is not None else "--"
    return (
        f'<div class="sw-session-head"><div>'
        f'<div class="sw-session-title">Session #{esc(sid_text)} {status_badge_html(status)}</div>'
        f'<div class="sw-session-dates">{esc(fmt_datetime(started_at))} to {esc(fmt_datetime(ended_at))}</div>'
        f'</div><div class="sw-session-epochs">{esc(fmt_int(epoch_count))} epochs</div></div>'
    )


def _render_completed_history_card(item: dict[str, Any]) -> None:
    detail_items = [
        ("Sleep score", fmt_num(item.get("sleepScore"), 1)),
        ("Quality label", fmt_text(item.get("qualityLabel"))),
        ("Star rating", fmt_num(item.get("starRating"), 1, " / 5")),
        ("Sleep efficiency", fmt_pct(item.get("sleepEfficiency"))),
        ("Total sleep", fmt_duration(item.get("totalSleepMinutes"))),
        ("Sleep onset", fmt_short_minutes(item.get("sleepOnsetMinutes"))),
        ("Awakenings", fmt_int(item.get("awakenings"))),
        ("Average heart rate", fmt_num(item.get("avgHeartRate"), 1, " bpm")),
        ("Average SpO2", fmt_pct(item.get("avgSpo2"))),
        ("Apnea data available", fmt_bool(item.get("apneaDataAvailable"))),
        ("Epoch gaps", fmt_bool(item.get("hasEpochGaps"))),
        ("Epochs recorded", fmt_int(item.get("epochCount"))),
    ]
    st.markdown(kv_grid_html(detail_items), unsafe_allow_html=True)
    if item.get("hasEpochGaps") is True:
        render_notice(
            "Epoch gaps present",
            "Some expected epochs are missing, so interpret stage and apnea-derived metrics with caution.",
            tone="warning",
        )
    error_message = fmt_text(item.get("errorMessage"), missing="")
    if error_message:
        render_notice("Backend errorMessage", error_message, tone="warning")


def _render_insufficient_history_card(item: dict[str, Any]) -> None:
    backend_message = fmt_text(
        item.get("errorMessage"),
        missing="The backend reported insufficient usable epochs for analysis.",
    )
    render_notice("Unavailable-data notice: insufficient data", backend_message, tone="warning")
    truthfulness_items = [
        ("Epochs recorded", fmt_int(item.get("epochCount"))),
        ("Apnea data available", fmt_bool(item.get("apneaDataAvailable"))),
        ("Epoch gaps", fmt_bool(item.get("hasEpochGaps"))),
        ("Backend errorMessage", fmt_text(item.get("errorMessage"), missing="N/A")),
    ]
    st.markdown(kv_grid_html(truthfulness_items), unsafe_allow_html=True)


def _render_failed_history_card(item: dict[str, Any]) -> None:
    backend_message = fmt_text(
        item.get("errorMessage"),
        missing="The backend did not return an error message.",
    )
    render_notice("Unavailable-data notice: analysis failed", backend_message, tone="danger")
    render_notice(
        "Truthfulness metadata unavailable",
        "Derived data is removed when analysis fails, so quality warnings and availability metadata are not available for this session.",
        tone="warning",
    )
    detail_items = [
        ("Epochs recorded", fmt_int(item.get("epochCount"))),
        ("Started", fmt_datetime(item.get("startedAt"))),
        ("Ended", fmt_datetime(item.get("endedAt"))),
        ("Truthfulness metadata", "Unavailable (derived data removed)"),
    ]
    st.markdown(kv_grid_html(detail_items), unsafe_allow_html=True)


def _render_history_card(item: dict[str, Any], index: int) -> None:
    sid = session_id_of(item)
    status = item.get("status")
    status_upper = str(status or "").upper()
    container_key = f"history_card_{sid if sid is not None else f'missing_{index}'}"
    with st.container(border=True, key=container_key):
        st.markdown(
            _session_header_html(
                sid,
                status,
                item.get("startedAt"),
                item.get("endedAt"),
                item.get("epochCount"),
            ),
            unsafe_allow_html=True,
        )
        error_message = fmt_text(item.get("errorMessage"), missing="")
        if status_upper == "COMPLETED":
            _render_completed_history_card(item)
        elif status_upper == "INSUFFICIENT_DATA":
            _render_insufficient_history_card(item)
        elif status_upper == "ANALYSIS_FAILED":
            _render_failed_history_card(item)
        elif status_upper == "CANCELLED":
            render_notice(
                "Session cancelled",
                error_message or "Cancelled sessions do not have a stored sleep report.",
                tone="warning",
            )
            st.markdown(
                kv_grid_html(
                    [
                        ("Epochs recorded", fmt_int(item.get("epochCount"))),
                        ("Started", fmt_datetime(item.get("startedAt"))),
                        ("Ended", fmt_datetime(item.get("endedAt"))),
                    ]
                ),
                unsafe_allow_html=True,
            )
        elif status_is_active(status):
            if status_upper == "ANALYZING":
                render_notice(
                    "Analysis in progress",
                    "ML analysis is still running for this session. Refresh History after it reaches a terminal status.",
                    tone="info",
                )
            else:
                render_notice(
                    "Session still active",
                    "Report metrics become available after the session is stopped and analyzed.",
                    tone="info",
                )
            if error_message:
                render_notice("Backend errorMessage", error_message, tone="warning")
            st.markdown(
                kv_grid_html(
                    [
                        ("Epochs recorded", fmt_int(item.get("epochCount"))),
                        ("Started", fmt_datetime(item.get("startedAt"))),
                        ("Ended", fmt_datetime(item.get("endedAt"))),
                    ]
                ),
                unsafe_allow_html=True,
            )
        else:
            render_notice(
                "Status unavailable",
                "This session does not have report metrics or a recognized terminal status yet.",
                tone="warning",
            )
            if error_message:
                render_notice("Backend errorMessage", error_message, tone="warning")
            st.markdown(
                kv_grid_html(
                    [
                        ("Epochs recorded", fmt_int(item.get("epochCount"))),
                        ("Started", fmt_datetime(item.get("startedAt"))),
                        ("Ended", fmt_datetime(item.get("endedAt"))),
                    ]
                ),
                unsafe_allow_html=True,
            )
        if sid is not None:
            if st.button("Open in Evaluation", key=f"history_open_{sid}", width="stretch"):
                _open_in_evaluation(sid)


def _render_history_pager(page: int, total_pages: int, total_items: int, has_next: bool) -> None:
    pages = max(total_pages, 1)
    pager_columns = st.columns([1.2, 2.2, 1.2, 1.8], vertical_alignment="bottom")
    with pager_columns[0]:
        st.button(
            "Previous",
            key="history_previous_page",
            width="stretch",
            disabled=page <= 0,
            on_click=_set_history_page,
            args=(max(page - 1, 0),),
        )
    with pager_columns[1]:
        st.markdown(
            f'<div class="sw-inline-meta">Page {page + 1} of {pages} · {esc(fmt_int(total_items))} sessions</div>',
            unsafe_allow_html=True,
        )
    with pager_columns[2]:
        st.button(
            "Next",
            key="history_next_page",
            width="stretch",
            disabled=not has_next,
            on_click=_set_history_page,
            args=(page + 1,),
        )
    with pager_columns[3]:
        st.caption("Newest sessions first.")


def _render_history_tab(api: ApiClient) -> None:
    controls = st.columns([2.5, 2.0, 1.1], vertical_alignment="bottom")
    with controls[0]:
        range_label = st.radio(
            "Summary range",
            list(_RANGE_OPTIONS.keys()),
            index=1,
            horizontal=True,
            key="history_range_choice",
        )
    with controls[1]:
        size_label = st.selectbox(
            "Sessions per page",
            list(_PAGE_SIZE_OPTIONS.keys()),
            index=1,
            key="history_page_size_choice",
            on_change=_reset_history_page,
        )
    with controls[2]:
        st.button("Refresh", key="history_refresh", width="stretch")
    range_key = _RANGE_OPTIONS.get(range_label, "week")
    page_size = _PAGE_SIZE_OPTIONS.get(size_label, 10)

    summary: dict[str, Any] | None = None
    summary_error: str | None = None
    summary_connection_error = False
    try:
        response = api.get_history_summary(range_key)
        if isinstance(response, dict):
            summary = response
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        summary_error = str(exc)
        summary_connection_error = exc.connection_error

    raw_page = st.session_state.get("history_page", 0)
    try:
        page = max(0, int(raw_page))
    except (TypeError, ValueError):
        page = 0
    st.session_state["history_page"] = page

    try:
        payload = api.get_history_sessions(page, page_size)
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        if not (exc.connection_error and summary_connection_error):
            _render_history_summary(summary, summary_error)
        render_notice("Session history unavailable", str(exc), tone="danger")
        return
    if not isinstance(payload, dict):
        _render_history_summary(summary, summary_error)
        render_notice("Session history unavailable", "The backend did not return a paginated history payload.", tone="warning")
        return

    total_items = _int(payload.get("totalItems")) or 0
    total_pages = _int(payload.get("totalPages")) or 0
    if total_pages == 0 and page > 0:
        st.session_state["history_page"] = 0
        st.rerun()
    if total_pages > 0 and page > total_pages - 1:
        st.session_state["history_page"] = total_pages - 1
        st.rerun()
    page = min(page, max(total_pages - 1, 0))
    raw_items = payload.get("items")
    items = [item for item in raw_items if isinstance(item, dict)] if isinstance(raw_items, list) else []
    has_next = payload.get("hasNext") is True or (total_pages > 0 and page + 1 < total_pages)

    _render_history_summary(summary, summary_error)
    render_section_header(
        "Recorded sessions",
        "Stacked session cards show stored report metrics, unavailable-data notices, and links to Evaluation.",
    )
    if not items:
        render_notice(
            "No sessions found",
            "No sleep sessions are recorded on this page yet. Start a session from Live Monitor, then refresh History.",
            tone="info",
        )
    else:
        for index, item in enumerate(items):
            _render_history_card(item, index)
    if total_items > 0:
        _render_history_pager(page, total_pages, total_items, has_next)


def _alert_meta_text(alert: dict[str, Any]) -> str:
    parts = []
    sid = session_id_of(alert)
    if sid is not None:
        parts.append(f"Session #{sid}")
    if alert.get("createdAt"):
        parts.append(fmt_datetime(alert.get("createdAt")))
    return " · ".join(parts)


def _render_alert_card(api: ApiClient, alert: dict[str, Any], index: int) -> None:
    alert_id = _int(alert.get("id"))
    is_read = alert.get("isRead") is True
    risk_level = alert.get("riskLevel")
    alert_type = fmt_text(alert.get("alertType"), missing="Alert")
    title = fmt_text(alert.get("title"), missing="Untitled alert")
    message = fmt_text(alert.get("message"), missing="--")
    meta_text = _alert_meta_text(alert)
    meta_html = f'<span>{esc(meta_text)}</span>' if meta_text else ""
    badges = [
        badge_html(alert_type, "info"),
        risk_badge_html(risk_level),
        badge_html("Read", "success") if is_read else badge_html("Unread", "warning"),
    ]
    container_key = f"alert_card_{alert_id if alert_id is not None else f'missing_{index}'}"
    with st.container(border=True, key=container_key):
        st.markdown(
            f'<div class="sw-inline-meta">{" ".join(badges)} {meta_html}</div>'
            f'<div class="sw-card-title">{esc(title)}</div>'
            f'<div class="sw-card-text">{esc(message).replace(chr(10), "<br>")}</div>',
            unsafe_allow_html=True,
        )
        if not is_read and alert_id is not None:
            if st.button("Mark as read", key=f"alert_mark_read_{alert_id}", width="stretch"):
                try:
                    api.mark_alert_read(alert_id)
                    st.rerun()
                except ApiError as exc:
                    if session_expired(exc):
                        st.rerun()
                    render_notice("Could not mark alert as read", str(exc), tone="danger")


def _render_alerts_tab(api: ApiClient) -> None:
    controls = st.columns([2.0, 1.1, 2.6], vertical_alignment="bottom")
    with controls[0]:
        unread_only = st.toggle(
            "Unread only",
            key="alerts_unread_only",
            help="When enabled, the backend filters the list with unread=true.",
        )
    with controls[1]:
        st.button("Refresh", key="alerts_refresh", width="stretch")
    with controls[2]:
        st.caption("Risk alerts are wellness screening indicators and do not replace medical advice.")

    try:
        raw_alerts = api.list_alerts(unread_only=bool(unread_only))
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        render_notice("Alerts unavailable", str(exc), tone="danger")
        return
    alerts = [alert for alert in raw_alerts if isinstance(alert, dict)]
    subtitle = "Showing unread alerts only." if unread_only else "Showing all alerts, newest from the backend."
    render_section_header("Risk alerts", subtitle)
    if not alerts:
        if unread_only:
            render_notice(
                "No unread alerts",
                "Turn off Unread only to review alerts that were already marked as read.",
                tone="info",
            )
        else:
            render_notice(
                "No alerts yet",
                "Alerts appear here after analyzed sessions produce risk indicators.",
                tone="info",
            )
        return
    st.caption(f"{len(alerts)} alert{'s' if len(alerts) != 1 else ''} shown.")
    for index, alert in enumerate(alerts):
        _render_alert_card(api, alert, index)


def _render_recommendations_tab(api: ApiClient) -> None:
    controls = st.columns([1.1, 3.4], vertical_alignment="bottom")
    with controls[0]:
        st.button("Refresh", key="recommendations_refresh", width="stretch")
    with controls[1]:
        st.caption("All personalized recommendations returned by the backend for the signed-in user.")
    try:
        raw_items = api.list_recommendations()
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        render_notice("Recommendations unavailable", str(exc), tone="danger")
        return
    items = [item for item in raw_items if isinstance(item, dict)]
    render_section_header("Recommendations", "Personalized wellness guidance linked to analyzed sessions.")
    if not items:
        render_notice(
            "No recommendations yet",
            "Recommendations appear here after completed sessions produce report guidance.",
            tone="info",
        )
        return
    st.caption(f"{len(items)} recommendation{'s' if len(items) != 1 else ''} available.")
    cards = [recommendation_card_html(item, show_session=True) for item in items]
    st.markdown("".join(cards), unsafe_allow_html=True)


def render_history_alerts() -> None:
    render_page_header(
        "History & Alerts",
        "Review sleep trends, paginated session history, risk alerts, and personalized recommendations.",
        kicker="Sleep archive",
    )
    api = get_api_client()
    history_tab, alerts_tab, recommendations_tab = st.tabs(["History", "Alerts", "Recommendations"])
    with history_tab:
        _render_history_tab(api)
    with alerts_tab:
        _render_alerts_tab(api)
    with recommendations_tab:
        _render_recommendations_tab(api)
