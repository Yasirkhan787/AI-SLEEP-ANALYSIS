from __future__ import annotations

import math
from datetime import timedelta
from typing import Any

import pandas as pd
import plotly.graph_objects as go
import streamlit as st
from plotly.subplots import make_subplots

from api_client import ApiError
from components import (
    ACTIVE_STATUSES,
    EVAL_PENDING_SELECT_KEY,
    REANALYZABLE_STATUSES,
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
    handle_fragment_auth_loss,
    kv_grid_html,
    parse_instant,
    recommendation_card_html,
    render_flash,
    render_metric_grid,
    render_notice,
    render_page_header,
    render_plotly_chart,
    render_section_header,
    session_expired,
    session_id_of,
    set_flash,
    status_badge_html,
    status_is_active,
    status_label,
    status_tone,
)

_WELLNESS_DISCLAIMER = "For wellness awareness only; not intended for medical diagnosis or clinical treatment."
_STAGE_ORDER = ("Wake", "Light", "Deep", "REM")
_STAGE_COLORS = {
    "Wake": "#f59e0b",
    "Light": "#60a5fa",
    "Deep": "#1d4ed8",
    "REM": "#7c3aed",
}
_STAGE_Y = {"Wake": 4, "REM": 3, "Light": 2, "Deep": 1}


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


def _normalize_stage(value: Any) -> str | None:
    if not isinstance(value, str):
        return None
    normalized = value.strip().upper()
    if normalized == "WAKE":
        return "Wake"
    if normalized == "LIGHT":
        return "Light"
    if normalized == "DEEP":
        return "Deep"
    if normalized == "REM":
        return "REM"
    return None


def _epoch_frame(hypnogram: dict[str, Any] | None, status_payload: dict[str, Any] | None) -> tuple[pd.DataFrame, bool]:
    if not isinstance(hypnogram, dict):
        return pd.DataFrame(), False
    epochs = hypnogram.get("epochs")
    if not isinstance(epochs, list):
        return pd.DataFrame(), False
    started = parse_instant(status_payload.get("startedAt")) if isinstance(status_payload, dict) else None
    duration = _number(status_payload.get("epochDurationSec")) if isinstance(status_payload, dict) else None
    timed = started is not None and duration is not None and duration > 0
    rows = []
    for raw in epochs:
        if not isinstance(raw, dict):
            continue
        epoch_index = _int(raw.get("epochIndex"))
        if epoch_index is None:
            continue
        row = dict(raw)
        row["_idx"] = epoch_index
        row["_x"] = started + timedelta(seconds=epoch_index * duration) if timed else epoch_index
        row["_stage"] = _normalize_stage(raw.get("stage"))
        rows.append(row)
    if not rows:
        return pd.DataFrame(), timed
    frame = pd.DataFrame(rows).sort_values("_idx").drop_duplicates(subset=["_idx"], keep="last")
    return frame, timed


def _numeric_series(frame: pd.DataFrame, column: str) -> list[float | None]:
    if frame.empty or column not in frame.columns:
        return [None] * len(frame)
    values = pd.to_numeric(frame[column], errors="coerce")
    return [None if pd.isna(value) else float(value) for value in values.tolist()]


def _has_values(values: list[float | None]) -> bool:
    return any(value is not None for value in values)


def _x_hover_prefix(timed: bool) -> str:
    return "%{x|%H:%M:%S}" if timed else "Epoch %{x}"


def _style_epoch_axes(fig: Any, timed: bool, row_count: int) -> None:
    if timed:
        fig.update_xaxes(tickformat="%H:%M")
        title = "Session time (UTC)"
    else:
        title = "Epoch index"
    fig.update_xaxes(title_text=title, row=row_count, col=1)


def _build_hypnogram_figure(frame: pd.DataFrame, timed: bool) -> Any | None:
    if frame.empty or "_stage" not in frame.columns:
        return None
    y_values = [_STAGE_Y.get(stage) for stage in frame["_stage"].tolist()]
    if not any(value is not None for value in y_values):
        return None
    x_values = frame["_x"].tolist()
    indices = frame["_idx"].tolist()
    confidences = frame["confidence"].tolist() if "confidence" in frame.columns else [None] * len(frame)
    fig = go.Figure()
    fig.add_trace(
        go.Scatter(
            x=x_values,
            y=y_values,
            mode="lines",
            line={"color": "#64748b", "width": 1.8, "shape": "hv"},
            connectgaps=False,
            hoverinfo="skip",
            showlegend=False,
        )
    )
    for stage in ("Wake", "REM", "Light", "Deep"):
        positions = [index for index, value in enumerate(y_values) if value == _STAGE_Y[stage]]
        if not positions:
            continue
        hover_texts = [
            f"Epoch {indices[index]}<br>Stage {stage}<br>Confidence {fmt_num(confidences[index], 2)}"
            for index in positions
        ]
        fig.add_trace(
            go.Scatter(
                x=[x_values[index] for index in positions],
                y=[y_values[index] for index in positions],
                mode="markers",
                name=stage,
                marker={
                    "color": _STAGE_COLORS[stage],
                    "size": 8,
                    "line": {"width": 1, "color": "#ffffff"},
                },
                text=hover_texts,
                hoverinfo="text",
            )
        )
    chart_layout(fig, height=360, title="Hypnogram", legend=True, hovermode="closest")
    fig.update_yaxes(
        tickmode="array",
        tickvals=[1, 2, 3, 4],
        ticktext=["Deep", "Light", "REM", "Wake"],
        range=[0.5, 4.5],
        title_text="Stage",
    )
    if timed:
        fig.update_xaxes(tickformat="%H:%M", title_text="Session time (UTC)")
    else:
        fig.update_xaxes(title_text="Epoch index")
    return fig


def _build_stage_donut(report: dict[str, Any]) -> Any | None:
    stage_minutes = report.get("stageMinutes") if isinstance(report.get("stageMinutes"), dict) else {}
    labels = []
    values = []
    for stage in _STAGE_ORDER:
        minutes = _number(stage_minutes.get(stage))
        if minutes is not None and minutes > 0:
            labels.append(stage)
            values.append(minutes)
    if not values:
        return None
    fig = go.Figure(
        go.Pie(
            labels=labels,
            values=values,
            hole=0.62,
            sort=False,
            direction="clockwise",
            marker={
                "colors": [_STAGE_COLORS[label] for label in labels],
                "line": {"color": "#ffffff", "width": 2},
            },
            textinfo="label+percent",
            textfont={"size": 12, "color": "#0f172a"},
            hovertemplate="%{label}<br>%{value:.1f} min<br>%{percent}<extra></extra>",
            showlegend=False,
        )
    )
    fig.add_annotation(
        text=f"<b>{fmt_duration(sum(values))}</b><br><span style='font-size:11px'>total sleep</span>",
        x=0.5,
        y=0.5,
        showarrow=False,
        font={"size": 15, "color": "#0f172a"},
    )
    chart_layout(fig, height=360, title="Stage distribution", legend=False, hovermode="closest")
    return fig


def _build_cardio_figure(frame: pd.DataFrame, timed: bool) -> Any | None:
    if frame.empty:
        return None
    hr_series = {column: _numeric_series(frame, column) for column in ("hrMean", "hrMin", "hrMax")}
    spo2_series = {column: _numeric_series(frame, column) for column in ("spo2Mean", "spo2Min")}
    has_hr = any(_has_values(values) for values in hr_series.values())
    has_spo2 = any(_has_values(values) for values in spo2_series.values())
    if not has_hr and not has_spo2:
        return None
    groups = []
    if has_hr:
        groups.append("hr")
    if has_spo2:
        groups.append("spo2")
    fig = make_subplots(rows=len(groups), cols=1, shared_xaxes=True, vertical_spacing=0.1)
    x_values = frame["_x"].tolist()
    prefix = _x_hover_prefix(timed)
    row = 1
    if has_hr:
        for column, name, color, width in (
            ("hrMean", "HR mean", "#4f46e5", 2.4),
            ("hrMin", "HR min", "#a5b4fc", 1.4),
            ("hrMax", "HR max", "#f97316", 1.4),
        ):
            if not _has_values(hr_series[column]):
                continue
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=hr_series[column],
                    mode="lines",
                    name=name,
                    line={"color": color, "width": width},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>{name} %{{y:.1f}} bpm<extra></extra>",
                ),
                row=row,
                col=1,
            )
        fig.update_yaxes(title_text="Heart rate (bpm)", row=row, col=1)
        row += 1
    if has_spo2:
        for column, name, color, width in (
            ("spo2Mean", "SpO2 mean", "#0d9488", 2.4),
            ("spo2Min", "SpO2 min", "#99f6e4", 1.4),
        ):
            if not _has_values(spo2_series[column]):
                continue
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=spo2_series[column],
                    mode="lines",
                    name=name,
                    line={"color": color, "width": width},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>{name} %{{y:.1f}}%<extra></extra>",
                ),
                row=row,
                col=1,
            )
        fig.update_yaxes(title_text="SpO2 (%)", row=row, col=1)
    chart_layout(fig, height=400 if len(groups) > 1 else 300, title="Cardio & oxygen")
    _style_epoch_axes(fig, timed, len(groups))
    return fig


def _build_environment_figure(frame: pd.DataFrame, timed: bool) -> Any | None:
    if frame.empty:
        return None
    activity = _numeric_series(frame, "activityMean")
    noise = _numeric_series(frame, "noiseDb")
    room_temp = _numeric_series(frame, "roomTemp")
    skin_temp = _numeric_series(frame, "skinTemp")
    has_activity = _has_values(activity)
    has_noise = _has_values(noise)
    has_temperature = _has_values(room_temp) or _has_values(skin_temp)
    groups = []
    if has_activity or has_noise:
        groups.append("movement")
    if has_temperature:
        groups.append("temperature")
    if not groups:
        return None
    specs = [[{"secondary_y": group == "movement"}] for group in groups]
    fig = make_subplots(rows=len(groups), cols=1, shared_xaxes=True, vertical_spacing=0.1, specs=specs)
    x_values = frame["_x"].tolist()
    prefix = _x_hover_prefix(timed)
    row = 1
    if has_activity or has_noise:
        if has_activity:
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=activity,
                    mode="lines",
                    name="Activity mean",
                    line={"color": "#0d9488", "width": 2.2},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>Activity mean %{{y:.3f}}<extra></extra>",
                ),
                row=row,
                col=1,
                secondary_y=False,
            )
            fig.update_yaxes(title_text="Activity", row=row, col=1, secondary_y=False)
        if has_noise:
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=noise,
                    mode="lines",
                    name="Noise",
                    line={"color": "#d97706", "width": 2.2},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>Noise %{{y:.1f}} dB<extra></extra>",
                ),
                row=row,
                col=1,
                secondary_y=True,
            )
            fig.update_yaxes(title_text="Noise (dB)", row=row, col=1, secondary_y=True)
        elif has_activity:
            fig.update_yaxes(visible=False, row=row, col=1, secondary_y=True)
        elif has_noise:
            fig.update_yaxes(visible=False, row=row, col=1, secondary_y=False)
        row += 1
    if has_temperature:
        if _has_values(room_temp):
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=room_temp,
                    mode="lines",
                    name="Room temp",
                    line={"color": "#2563eb", "width": 2.2},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>Room temp %{{y:.1f}} °C<extra></extra>",
                ),
                row=row,
                col=1,
            )
        if _has_values(skin_temp):
            fig.add_trace(
                go.Scatter(
                    x=x_values,
                    y=skin_temp,
                    mode="lines",
                    name="Skin temp",
                    line={"color": "#7c3aed", "width": 2.2},
                    connectgaps=False,
                    hovertemplate=f"{prefix}<br>Skin temp %{{y:.2f}} °C<extra></extra>",
                ),
                row=row,
                col=1,
            )
        fig.update_yaxes(title_text="Temperature (°C)", row=row, col=1)
    chart_layout(fig, height=400 if len(groups) > 1 else 300, title="Movement & environment")
    _style_epoch_axes(fig, timed, len(groups))
    return fig


def _truthfulness_items(report: dict[str, Any] | None, status_payload: dict[str, Any] | None) -> list[tuple[str, str]]:
    report_data = report if isinstance(report, dict) else {}
    status_data = status_payload if isinstance(status_payload, dict) else {}
    return [
        (
            "Epochs analyzed / expected",
            f"{fmt_int(report_data.get('epochsAnalyzed'))} / {fmt_int(report_data.get('expectedEpochs'))}",
        ),
        ("Session epoch count", fmt_int(status_data.get("epochCount"))),
        ("Has epoch gaps", fmt_bool(report_data.get("hasEpochGaps"))),
        ("SpO2 data available", fmt_bool(report_data.get("spo2DataAvailable"))),
        ("SpO2 coverage", fmt_pct(report_data.get("spo2CoveragePct"))),
        ("Apnea data available", fmt_bool(report_data.get("apneaDataAvailable"))),
        ("Skin temp data available", fmt_bool(report_data.get("skinTempDataAvailable"))),
        ("Hub data available", fmt_bool(report_data.get("hubDataAvailable"))),
        ("Stress score estimated", fmt_bool(report_data.get("stressIsEstimated"))),
    ]


def _render_kv_card(title: str, items: list[tuple[str, Any]]) -> None:
    st.markdown(
        f'<div class="sw-card sw-kv-card"><div class="sw-card-title">{esc(title)}</div>{kv_grid_html(items)}</div>',
        unsafe_allow_html=True,
    )


def _render_text_card(title: str, text: str) -> None:
    st.markdown(
        f'<div class="sw-card"><div class="sw-card-title">{esc(title)}</div>'
        f'<div class="sw-card-text">{esc(text).replace(chr(10), "<br>")}</div></div>',
        unsafe_allow_html=True,
    )


def _render_recommendations(items: list[dict[str, Any]], error: str | None) -> None:
    render_section_header("Recommendations", "Personalized wellness suggestions linked to this session.")
    if error:
        render_notice("Recommendations unavailable", error, tone="warning")
        return
    cards = [
        recommendation_card_html(item, show_session=False)
        for item in items
        if isinstance(item, dict)
    ]
    if not cards:
        render_notice("No recommendations", "The backend returned no recommendations for this session.", tone="info")
        return
    st.markdown("".join(cards), unsafe_allow_html=True)


def _render_apnea_section(report: dict[str, Any]) -> None:
    render_section_header("Apnea indicators", "Wellness screening indicators derived from ML output; not a diagnosis.")
    apnea_raw = report.get("apneaAnalysis")
    apnea = apnea_raw if isinstance(apnea_raw, dict) else None
    if apnea is None:
        reasons = []
        if report.get("apneaDataAvailable") is not True:
            reasons.append("The backend marked apnea data unavailable for this session.")
        if report.get("hasEpochGaps") is True:
            reasons.append("Epoch gaps are present, so apnea results are omitted from the report API.")
        if report.get("spo2DataAvailable") is not True:
            reasons.append("SpO2 data availability is missing or below the required threshold.")
        if report.get("spo2CoveragePct") is not None:
            reasons.append(f"SpO2 coverage: {fmt_pct(report.get('spo2CoveragePct'))}.")
        if not reasons:
            reasons.append("The backend did not return apnea analysis values for this session.")
        render_notice("Apnea analysis unavailable", tone="info", items=reasons)
        apnea = {}
    risk_level = apnea.get("riskLevel")
    cards = [
        {
            "label": "Risk level",
            "value": fmt_text(risk_level),
            "sub": "Wellness screening only",
            "tone": status_tone(risk_level) if risk_level is not None else "default",
        },
        {
            "label": "Estimated AHI",
            "value": fmt_num(apnea.get("estimatedAhi"), 2),
            "sub": "Events per hour estimate",
            "tone": "default",
        },
        {
            "label": "Apnea events",
            "value": fmt_int(apnea.get("apneaEvents")),
            "sub": "Estimated count",
            "tone": "default",
        },
        {
            "label": "Apnea epochs",
            "value": fmt_int(apnea.get("apneaEpochs")),
            "sub": "Flagged epochs",
            "tone": "default",
        },
        {
            "label": "Average probability",
            "value": fmt_num(apnea.get("avgProbability"), 3),
            "sub": "ML average",
            "tone": "default",
        },
    ]
    render_metric_grid(cards)


def _render_report_content(
    report: dict[str, Any],
    status: Any,
    error_message: str | None,
    status_payload: dict[str, Any] | None,
    hypnogram: dict[str, Any] | None,
    hypnogram_error: str | None,
    recommendations: list[dict[str, Any]],
    recommendations_error: str | None,
) -> None:
    if str(status or "").upper() == "INSUFFICIENT_DATA":
        backend_message = fmt_text(
            error_message,
            missing="The backend reported insufficient usable epochs for analysis.",
        )
        render_notice(
            "Unavailable-data notice: insufficient data",
            backend_message,
            tone="warning",
        )

    render_section_header("Sleep summary", "Headline metrics from the stored backend report.")
    summary_cards = [
        {
            "label": "Sleep score",
            "value": fmt_num(report.get("sleepScore"), 1),
            "sub": fmt_text(report.get("qualityLabel")),
            "tone": "accent",
        },
        {
            "label": "Star rating",
            "value": fmt_num(report.get("starRating"), 1, " / 5"),
            "sub": "Reported quality rating",
            "tone": "default",
        },
        {
            "label": "Sleep efficiency",
            "value": fmt_pct(report.get("sleepEfficiency")),
            "sub": "Total sleep over time in bed",
            "tone": "default",
        },
        {
            "label": "Total sleep",
            "value": fmt_duration(report.get("totalSleepMinutes")),
            "sub": fmt_num(report.get("totalSleepMinutes"), 1, " min"),
            "tone": "default",
        },
        {
            "label": "Time in bed",
            "value": fmt_duration(report.get("timeInBedMinutes")),
            "sub": fmt_num(report.get("timeInBedMinutes"), 1, " min"),
            "tone": "default",
        },
        {
            "label": "Sleep onset",
            "value": fmt_short_minutes(report.get("sleepOnsetMinutes")),
            "sub": "Time to fall asleep",
            "tone": "default",
        },
        {
            "label": "Awakenings",
            "value": fmt_int(report.get("awakenings")),
            "sub": "Estimated count",
            "tone": "default",
        },
        {
            "label": "Epochs analyzed",
            "value": fmt_int(report.get("epochsAnalyzed")),
            "sub": f"Expected {fmt_int(report.get('expectedEpochs'))}",
            "tone": "default",
        },
    ]
    render_metric_grid(summary_cards)
    _render_kv_card("Data availability & truthfulness", _truthfulness_items(report, status_payload))

    warnings = report.get("dataQualityWarnings")
    if isinstance(warnings, list) and warnings:
        render_notice("Data quality warnings", tone="warning", items=[str(item) for item in warnings if item])

    render_section_header(
        "Sleep stages & telemetry",
        "Hypnogram, stage distribution, and epoch-level sensor trends from the stored session series.",
    )
    if hypnogram_error:
        render_notice("Hypnogram unavailable", hypnogram_error, tone="warning")
    frame, timed = _epoch_frame(hypnogram, status_payload)
    if frame.empty:
        if not hypnogram_error:
            render_notice(
                "No epoch series",
                "The backend returned no epoch-level data for this session, so stage and telemetry charts cannot be drawn.",
                tone="info",
            )
    else:
        hypnogram_fig = _build_hypnogram_figure(frame, timed)
        donut_fig = _build_stage_donut(report)
        if hypnogram_fig is not None and donut_fig is not None:
            chart_columns = st.columns([1.5, 1])
            with chart_columns[0]:
                render_plotly_chart(hypnogram_fig, key="eval_hypnogram")
            with chart_columns[1]:
                render_plotly_chart(donut_fig, key="eval_stage_donut")
        elif hypnogram_fig is not None:
            render_plotly_chart(hypnogram_fig, key="eval_hypnogram")
        elif donut_fig is not None:
            render_plotly_chart(donut_fig, key="eval_stage_donut")
        else:
            render_notice(
                "Stage charts unavailable",
                "No predicted sleep stages are available for this session. Available telemetry charts are shown below.",
                tone="info",
            )
        cardio_fig = _build_cardio_figure(frame, timed)
        if cardio_fig is not None:
            render_plotly_chart(cardio_fig, key="eval_cardio")
        environment_fig = _build_environment_figure(frame, timed)
        if environment_fig is not None:
            render_plotly_chart(environment_fig, key="eval_environment")
        if cardio_fig is None and environment_fig is None:
            render_notice(
                "Telemetry charts unavailable",
                "No chartable heart-rate, SpO2, movement, noise, or temperature values are available in this session series.",
                tone="info",
            )

    stage_minutes = report.get("stageMinutes") if isinstance(report.get("stageMinutes"), dict) else {}
    stage_percentages = report.get("stagePercentages") if isinstance(report.get("stagePercentages"), dict) else {}

    def stage_text(stage: str) -> str:
        minutes = stage_minutes.get(stage)
        percentage = stage_percentages.get(stage)
        if minutes is None and percentage is None:
            return "--"
        return f"{fmt_duration(minutes)} ({fmt_pct(percentage)})"

    architecture_items = [(stage, stage_text(stage)) for stage in _STAGE_ORDER]
    cardio_items = [
        ("Average heart rate", fmt_num(report.get("avgHeartRate"), 1, " bpm")),
        ("Minimum heart rate", fmt_num(report.get("minHeartRate"), 1, " bpm")),
        ("Maximum heart rate", fmt_num(report.get("maxHeartRate"), 1, " bpm")),
        ("Average SpO2", fmt_pct(report.get("avgSpo2"))),
        ("Minimum SpO2", fmt_pct(report.get("minSpo2"))),
        ("SpO2 coverage", fmt_pct(report.get("spo2CoveragePct"))),
    ]
    wellness_items = [
        ("Stress score", fmt_num(report.get("stressScore"), 1)),
        ("Stress level", fmt_text(report.get("stressLevel"))),
        ("Emotional state", fmt_text(report.get("emotionalState"))),
        ("Stress score estimated", fmt_bool(report.get("stressIsEstimated"))),
    ]
    metric_columns = st.columns(3)
    with metric_columns[0]:
        _render_kv_card("Sleep architecture", architecture_items)
    with metric_columns[1]:
        _render_kv_card("Cardiovascular & oxygen", cardio_items)
    with metric_columns[2]:
        _render_kv_card("Wellness indicators", wellness_items)

    _render_apnea_section(report)

    pattern_summary = fmt_text(report.get("patternSummary"), missing="")
    if pattern_summary:
        _render_text_card("Pattern summary", pattern_summary)

    _render_recommendations(recommendations, recommendations_error)
    disclaimer = fmt_text(report.get("disclaimer"), missing=_WELLNESS_DISCLAIMER)
    st.markdown(f'<div class="sw-disclaimer">{esc(disclaimer)}</div>', unsafe_allow_html=True)


def _render_raw_json(
    report: dict[str, Any] | None,
    status_payload: dict[str, Any] | None,
    hypnogram: dict[str, Any] | None,
) -> None:
    with st.expander("Raw JSON", expanded=False):
        report_tab, status_tab, hypnogram_tab = st.tabs(["Report", "Session status", "Hypnogram summary"])
        with report_tab:
            if isinstance(report, dict):
                st.json(report)
            else:
                st.caption("Report JSON is unavailable for this session.")
        with status_tab:
            if isinstance(status_payload, dict):
                st.json(status_payload)
            else:
                st.caption("Session status JSON is unavailable.")
        with hypnogram_tab:
            if isinstance(hypnogram, dict):
                epochs = hypnogram.get("epochs") if isinstance(hypnogram.get("epochs"), list) else []
                summary = {key: value for key, value in hypnogram.items() if key != "epochs"}
                summary["epochsReturned"] = len(epochs)
                summary["epochsPreview"] = epochs[:10]
                if len(epochs) > 10:
                    st.caption("Showing the first 10 epochs to keep rendering responsive.")
                st.json(summary)
            else:
                st.caption("Hypnogram JSON is unavailable for this session.")


def _render_session_overview(
    session_id: int,
    selected_item: dict[str, Any],
    status_payload: dict[str, Any] | None,
    status: Any,
    status_error: str | None,
) -> None:
    data = status_payload if isinstance(status_payload, dict) else {}
    started_at = data.get("startedAt", selected_item.get("startedAt"))
    ended_at = data.get("endedAt", selected_item.get("endedAt"))
    epoch_count = data.get("epochCount", selected_item.get("epochCount"))
    st.markdown(
        f'<div class="sw-card sw-session-card"><div class="sw-session-head"><div>'
        f'<div class="sw-kicker">Selected session</div>'
        f'<div class="sw-session-title">Session #{esc(session_id)} {status_badge_html(status)}</div>'
        f'<div class="sw-session-dates">{esc(fmt_datetime(started_at))} to {esc(fmt_datetime(ended_at))}</div>'
        f'</div><div class="sw-session-epochs">{esc(fmt_int(epoch_count))} epochs</div></div></div>',
        unsafe_allow_html=True,
    )
    if status_error:
        render_notice("Session status refresh failed", status_error, tone="warning")


@st.fragment(run_every="2s")
def _reanalysis_poller() -> None:
    raw_session_id = st.session_state.get("eval_poll_session_id")
    session_id = _int(raw_session_id)
    if session_id is None:
        return
    api = get_api_client()
    try:
        status_payload = api.get_session_status(session_id)
    except ApiError as exc:
        if handle_fragment_auth_loss(exc):
            return
        if exc.status_code == 404:
            st.session_state.pop("eval_poll_session_id", None)
            set_flash("eval_flash", "danger", "Reanalysis session unavailable", str(exc))
            st.rerun(scope="app")
        render_notice("Waiting for analysis status", str(exc), tone="warning")
        return
    status = status_payload.get("status") if isinstance(status_payload, dict) else None
    if status is None:
        render_notice(
            "Waiting for analysis status",
            "The backend did not return a session status yet. This panel keeps polling.",
            tone="warning",
        )
        return
    if str(status).upper() in ACTIVE_STATUSES:
        render_notice(
            "Reanalysis in progress",
            f"Session #{session_id} is {status_label(status)}. This panel refreshes every 2 seconds.",
            tone="info",
        )
        return
    st.session_state.pop("eval_poll_session_id", None)
    st.session_state[EVAL_PENDING_SELECT_KEY] = session_id
    if status == "COMPLETED":
        set_flash("eval_flash", "success", "Reanalysis complete", f"Session #{session_id} finished analysis.")
    elif status == "INSUFFICIENT_DATA":
        set_flash(
            "eval_flash",
            "warning",
            "Reanalysis completed with insufficient data",
            fmt_text(
                status_payload.get("errorMessage") if isinstance(status_payload, dict) else None,
                missing="The session still has insufficient usable epochs for full analysis.",
            ),
        )
    elif status == "ANALYSIS_FAILED":
        set_flash(
            "eval_flash",
            "danger",
            "Reanalysis failed",
            fmt_text(
                status_payload.get("errorMessage") if isinstance(status_payload, dict) else None,
                missing="The backend did not return an error message.",
            ),
        )
    else:
        set_flash(
            "eval_flash",
            "warning",
            "Reanalysis finished",
            f"Session #{session_id} ended with status {status_label(status)}.",
        )
    st.rerun(scope="app")


def render_evaluation() -> None:
    render_page_header(
        "Sleep Evaluation",
        "Review stored reports, hypnograms, data quality, apnea indicators, and personalized recommendations.",
        kicker="ML evaluation",
    )
    api = get_api_client()
    render_flash("eval_flash")
    if st.session_state.get("eval_poll_session_id") is not None:
        _reanalysis_poller()

    try:
        history_payload = api.get_history_sessions(0, 50)
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        render_notice("Session history unavailable", str(exc), tone="danger")
        return
    items = history_payload.get("items") if isinstance(history_payload, dict) else None
    history_items = [item for item in items if isinstance(item, dict)] if isinstance(items, list) else []

    latest_report: dict[str, Any] | None = None
    try:
        payload = api.get_latest_report()
        if isinstance(payload, dict):
            latest_report = payload
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        if exc.connection_error:
            render_notice("Backend unavailable", str(exc), tone="danger")
            return

    by_id: dict[int, dict[str, Any]] = {}
    ordered_ids: list[int] = []
    for item in history_items:
        sid = session_id_of(item)
        if sid is not None and sid not in by_id:
            by_id[sid] = item
            ordered_ids.append(sid)
    latest_completed_id = session_id_of(latest_report) if isinstance(latest_report, dict) else None
    if latest_completed_id is not None and latest_completed_id not in by_id:
        by_id[latest_completed_id] = {
            "sessionId": latest_completed_id,
            "status": latest_report.get("status") if isinstance(latest_report, dict) else None,
            "startedAt": latest_report.get("startedAt") if isinstance(latest_report, dict) else None,
            "sleepScore": latest_report.get("sleepScore") if isinstance(latest_report, dict) else None,
        }
        ordered_ids.insert(0, latest_completed_id)
    if not ordered_ids:
        render_notice(
            "No sleep sessions yet",
            "Complete a monitored session from Live Monitor, then return here for evaluation.",
            tone="info",
        )
        return

    def session_label(session_id: int) -> str:
        item = by_id.get(session_id, {})
        label = f"#{session_id} · {status_label(item.get('status'))} · {fmt_datetime(item.get('startedAt'))}"
        if item.get("sleepScore") is not None:
            label = f"{label} · score {fmt_num(item.get('sleepScore'), 1)}"
        return label

    pending = _int(st.session_state.pop(EVAL_PENDING_SELECT_KEY, None))
    default_id = latest_completed_id if latest_completed_id in ordered_ids else ordered_ids[0]
    if pending is not None and pending in ordered_ids:
        st.session_state["eval_session_select"] = pending
    elif st.session_state.get("eval_session_select") not in ordered_ids:
        st.session_state["eval_session_select"] = default_id
    select_columns = st.columns([4.2, 1.2], vertical_alignment="bottom")
    with select_columns[0]:
        selected_id = st.selectbox(
            "Session",
            ordered_ids,
            format_func=session_label,
            key="eval_session_select",
            width="stretch",
            help="Showing up to 50 most recent sessions plus the latest completed report.",
        )
    with select_columns[1]:
        st.button("Refresh data", key="eval_refresh", width="stretch")
    if isinstance(history_payload, dict) and _int(history_payload.get("totalItems")) is not None:
        if int(history_payload.get("totalItems") or 0) > len(history_items):
            st.caption(f"Session picker shows {len(history_items)} of {history_payload.get('totalItems')} sessions; newest first.")
    selected_id = _int(selected_id)
    if selected_id is None:
        return
    selected_item = by_id.get(selected_id, {})

    status_payload: dict[str, Any] | None = None
    status_error: str | None = None
    try:
        response = api.get_session_status(selected_id)
        if isinstance(response, dict):
            status_payload = response
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        status_error = str(exc)
    status = status_payload.get("status") if isinstance(status_payload, dict) else selected_item.get("status")
    error_message = None
    if isinstance(status_payload, dict) and status_payload.get("errorMessage"):
        error_message = str(status_payload.get("errorMessage"))
    elif selected_item.get("errorMessage"):
        error_message = str(selected_item.get("errorMessage"))

    _render_session_overview(selected_id, selected_item, status_payload, status, status_error)

    status_upper = str(status or "").upper()
    can_reanalyze = status_upper in REANALYZABLE_STATUSES
    if status_upper in ACTIVE_STATUSES:
        reanalyze_help = "Reanalysis is unavailable while the session is active or analyzing."
    elif status_upper == "CANCELLED":
        reanalyze_help = "Cancelled sessions cannot be reanalyzed."
    elif not can_reanalyze:
        reanalyze_help = "Reanalysis is available for COMPLETED, INSUFFICIENT_DATA, or ANALYSIS_FAILED sessions."
    else:
        reanalyze_help = None
    action_columns = st.columns([1.5, 1.5], vertical_alignment="bottom")
    with action_columns[0]:
        reanalyze_clicked = st.button(
            "Reanalyze session",
            key=f"eval_reanalyze_{selected_id}",
            type="primary",
            width="stretch",
            disabled=not can_reanalyze,
            help=reanalyze_help,
        )
    with action_columns[1]:
        st.caption("Reanalysis queues backend ML processing and replaces stored derived results when it finishes.")
    if reanalyze_clicked:
        try:
            queued = api.reanalyze_session(selected_id)
            queued_id = session_id_of(queued) or selected_id
            st.session_state["eval_poll_session_id"] = queued_id
            set_flash(
                "eval_flash",
                "info",
                "Reanalysis queued",
                f"Session #{queued_id} moved to ANALYZING. This page will refresh when processing finishes.",
            )
            st.rerun()
        except ApiError as exc:
            if session_expired(exc):
                st.rerun()
            render_notice("Reanalysis request failed", str(exc), tone="danger")

    if status_upper in ACTIVE_STATUSES:
        if status_upper == "ANALYZING":
            render_notice(
                "Analysis in progress",
                "This session is still analyzing. A report becomes available after the backend reaches a terminal status.",
                tone="info",
            )
        else:
            render_notice(
                "Session still active",
                "Reports become available after the session is stopped and analyzed. Follow live capture in Live Monitor.",
                tone="info",
            )
        if error_message:
            render_notice("Backend errorMessage", error_message, tone="warning")
        _render_raw_json(None, status_payload, None)
        return

    if status_upper == "CANCELLED":
        render_notice(
            "Session cancelled",
            fmt_text(error_message, missing="Cancelled sessions do not have a stored sleep report."),
            tone="warning",
        )
        _render_kv_card("Data availability & truthfulness", _truthfulness_items(None, status_payload))
        _render_raw_json(None, status_payload, None)
        return

    if status_upper == "ANALYSIS_FAILED":
        render_notice(
            "Unavailable-data notice: analysis failed",
            fmt_text(error_message, missing="The backend did not return an error message."),
            tone="danger",
        )
        render_notice(
            "Truthfulness metadata unavailable",
            "The backend removes derived data when analysis fails, so report metrics, data-quality warnings, and apnea metadata are not available for this session. Reanalysis can be requested above.",
            tone="warning",
        )
        _render_kv_card("Data availability & truthfulness", _truthfulness_items(None, status_payload))
        _render_kv_card(
            "Available session details",
            [
                ("Status", status_label(status)),
                ("Epoch count", fmt_int(status_payload.get("epochCount") if isinstance(status_payload, dict) else selected_item.get("epochCount"))),
                ("Started", fmt_datetime(status_payload.get("startedAt") if isinstance(status_payload, dict) else selected_item.get("startedAt"))),
                ("Ended", fmt_datetime(status_payload.get("endedAt") if isinstance(status_payload, dict) else selected_item.get("endedAt"))),
                ("Backend errorMessage", fmt_text(error_message, missing="N/A")),
            ],
        )
        _render_raw_json(None, status_payload, None)
        return

    report: dict[str, Any] | None = None
    report_error: str | None = None
    try:
        payload = api.get_session_report(selected_id)
        if isinstance(payload, dict):
            report = payload
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        report_error = str(exc)
        if exc.connection_error:
            render_notice("Backend unavailable", report_error, tone="danger")
            return
    if report is None:
        if status_upper == "INSUFFICIENT_DATA":
            render_notice(
                "Unavailable-data notice: insufficient data",
                fmt_text(error_message, missing="The backend reported insufficient usable epochs for analysis."),
                tone="warning",
            )
        render_notice(
            "Report unavailable",
            report_error or "The backend did not return a report for this session.",
            tone="warning",
        )
        _render_kv_card("Data availability & truthfulness", _truthfulness_items(None, status_payload))
        _render_raw_json(None, status_payload, None)
        return

    hypnogram: dict[str, Any] | None = None
    hypnogram_error: str | None = None
    try:
        payload = api.get_hypnogram(selected_id)
        if isinstance(payload, dict):
            hypnogram = payload
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        hypnogram_error = str(exc)

    recommendations: list[dict[str, Any]] = []
    recommendations_error: str | None = None
    try:
        recommendations = api.list_recommendations(selected_id)
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        recommendations_error = str(exc)

    _render_report_content(
        report,
        status,
        error_message,
        status_payload,
        hypnogram,
        hypnogram_error,
        recommendations,
        recommendations_error,
    )
    _render_raw_json(report, status_payload, hypnogram)
