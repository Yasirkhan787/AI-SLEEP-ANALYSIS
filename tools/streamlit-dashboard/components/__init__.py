from __future__ import annotations

import html
import math
import re
from datetime import datetime, timezone
from typing import Any, Iterable

import streamlit as st

from api_client import ApiClient, ApiError, DEFAULT_BASE_URL

ACTIVE_STATUSES = {"CREATED", "MONITORING", "INTERRUPTED", "ANALYZING"}
REANALYZABLE_STATUSES = {"COMPLETED", "INSUFFICIENT_DATA", "ANALYSIS_FAILED"}
TERMINAL_STATUSES = {"COMPLETED", "INSUFFICIENT_DATA", "ANALYSIS_FAILED", "CANCELLED"}
NAV_PAGE_KEY = "nav_page"
EVAL_PENDING_SELECT_KEY = "eval_pending_select"
PLOTLY_CONFIG = {"displayModeBar": False, "responsive": True}

USER_SCOPED_KEYS = (
    "access_token",
    "refresh_token",
    "auth_user",
    "live_session_id",
    "live_history",
    "live_tracked_key",
    "live_last_snapshot",
    "live_last_status",
    "live_has_active",
    "live_flash",
    "eval_pending_select",
    "eval_poll_session_id",
    "eval_flash",
    "history_page",
    "paired_device_key",
    "device_flash",
)

_ALLOWED_TONES = {"default", "accent", "info", "success", "warning", "danger", "neutral"}

_STATUS_TONES = {
    "COMPLETED": "success",
    "ONLINE": "success",
    "UP": "success",
    "NORMAL": "success",
    "LOW": "success",
    "CREATED": "info",
    "MONITORING": "info",
    "ANALYZING": "info",
    "INTERRUPTED": "warning",
    "INSUFFICIENT_DATA": "warning",
    "OFFLINE": "warning",
    "DEGRADED": "warning",
    "MODERATE": "warning",
    "MEDIUM": "warning",
    "ANALYSIS_FAILED": "danger",
    "CANCELLED": "danger",
    "DOWN": "danger",
    "HIGH": "danger",
    "SEVERE": "danger",
    "CRITICAL": "danger",
}


def esc(value: Any) -> str:
    return html.escape("" if value is None else str(value), quote=True)


def save_auth_tokens(payload: dict[str, Any]) -> None:
    if not isinstance(payload, dict):
        return
    access_token = payload.get("accessToken")
    refresh_token = payload.get("refreshToken")
    if access_token:
        st.session_state["access_token"] = access_token
    if refresh_token:
        st.session_state["refresh_token"] = refresh_token
    if isinstance(payload.get("user"), dict):
        st.session_state["auth_user"] = payload["user"]


def get_access_token() -> str | None:
    return st.session_state.get("access_token")


def get_refresh_token() -> str | None:
    return st.session_state.get("refresh_token")


def clear_auth_state(*, expired: bool = False) -> None:
    for key in USER_SCOPED_KEYS:
        st.session_state.pop(key, None)
    if expired:
        st.session_state["login_notice"] = {
            "tone": "warning",
            "title": "Session expired",
            "message": "Please sign in again to continue.",
        }


def get_api_client() -> ApiClient:
    base_url = st.session_state.get("backend_url", DEFAULT_BASE_URL)
    return ApiClient(
        base_url,
        access_token_getter=get_access_token,
        refresh_token_getter=get_refresh_token,
        token_updater=save_auth_tokens,
        on_auth_expired=clear_auth_state,
    )


def is_authenticated() -> bool:
    return bool(st.session_state.get("access_token"))


def get_current_user() -> dict[str, Any]:
    user = st.session_state.get("auth_user")
    return user if isinstance(user, dict) else {}


def session_expired(exc: ApiError) -> bool:
    return exc.status_code == 401 and not st.session_state.get("access_token")


def handle_fragment_auth_loss(exc: ApiError) -> bool:
    if session_expired(exc):
        st.rerun(scope="app")
        return True
    return False


def set_flash(key: str, tone: str, title: str, message: str = "") -> None:
    st.session_state[key] = {"tone": tone, "title": title, "message": message}


def render_flash(key: str) -> None:
    flash = st.session_state.pop(key, None)
    if isinstance(flash, dict):
        render_notice(
            flash.get("title", ""),
            flash.get("message", ""),
            tone=flash.get("tone", "info"),
        )


def _safe_tone(tone: str | None) -> str:
    value = (tone or "default").lower()
    return value if value in _ALLOWED_TONES else "default"


def badge_html(label: Any, tone: str = "neutral") -> str:
    return f'<span class="sw-badge sw-badge--{_safe_tone(tone)}">{esc(label)}</span>'


def status_label(status: Any) -> str:
    return str(status or "UNKNOWN").replace("_", " ").upper()


def status_tone(status: Any) -> str:
    return _STATUS_TONES.get(str(status or "").upper(), "neutral")


def status_badge_html(status: Any) -> str:
    return badge_html(status_label(status), status_tone(status))


def risk_badge_html(risk: Any) -> str:
    label = fmt_text(risk)
    return badge_html(label, _STATUS_TONES.get(str(risk or "").upper(), "neutral"))


def session_id_of(item: dict[str, Any]) -> int | None:
    value = item.get("sessionId", item.get("id"))
    try:
        return int(value) if value is not None else None
    except (TypeError, ValueError):
        return None


def status_is_active(status: Any) -> bool:
    return str(status or "").upper() in ACTIVE_STATUSES


def status_is_reanalyzable(status: Any) -> bool:
    return str(status or "").upper() in REANALYZABLE_STATUSES


def render_notice(
    title: str,
    message: str = "",
    *,
    tone: str = "info",
    items: Iterable[str] | None = None,
) -> None:
    safe_tone = _safe_tone(tone)
    if safe_tone == "default":
        safe_tone = "info"
    title_html = f'<div class="sw-notice__title">{esc(title)}</div>' if title else ""
    message_html = ""
    if message:
        message_html = f'<div class="sw-notice__body">{esc(message).replace(chr(10), "<br>")}</div>'
    items_html = ""
    if items:
        clean_items = [esc(item) for item in items if item is not None and str(item).strip()]
        if clean_items:
            items_html = "<ul>" + "".join(f"<li>{item}</li>" for item in clean_items) + "</ul>"
    st.markdown(
        f'<div class="sw-notice sw-notice--{safe_tone}" role="status">{title_html}{message_html}{items_html}</div>',
        unsafe_allow_html=True,
    )


def render_page_header(
    title: str,
    subtitle: str,
    *,
    kicker: str | None = None,
    meta_html: str | None = None,
) -> None:
    kicker_html = f'<div class="sw-kicker">{esc(kicker)}</div>' if kicker else ""
    meta = f'<div class="sw-page-meta">{meta_html}</div>' if meta_html else ""
    st.markdown(
        f'<div class="sw-hero">{kicker_html}<div class="sw-page-title">{esc(title)}</div>'
        f'<div class="sw-page-sub">{esc(subtitle)}</div>{meta}</div>',
        unsafe_allow_html=True,
    )


def render_section_header(title: str, subtitle: str | None = None) -> None:
    subtitle_html = f'<div class="sw-section-sub">{esc(subtitle)}</div>' if subtitle else ""
    st.markdown(
        f'<div class="sw-section-head"><div class="sw-section-title">{esc(title)}</div>{subtitle_html}</div>',
        unsafe_allow_html=True,
    )


def _to_number(value: Any) -> float | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    if math.isnan(number) or math.isinf(number):
        return None
    return number


def fmt_num(value: Any, digits: int = 1, suffix: str = "", missing: str = "--") -> str:
    number = _to_number(value)
    if number is None:
        return missing
    return f"{number:,.{digits}f}{suffix}"


def fmt_int(value: Any, suffix: str = "", missing: str = "--") -> str:
    number = _to_number(value)
    if number is None:
        return missing
    return f"{int(round(number)):,}{suffix}"


def fmt_pct(value: Any, digits: int = 1, missing: str = "--") -> str:
    number = _to_number(value)
    if number is None:
        return missing
    return f"{number:,.{digits}f}%"


def fmt_duration(minutes: Any, missing: str = "--") -> str:
    number = _to_number(minutes)
    if number is None:
        return missing
    total_minutes = max(0, int(round(number)))
    hours, mins = divmod(total_minutes, 60)
    if hours and mins:
        return f"{hours}h {mins}m"
    if hours:
        return f"{hours}h"
    return f"{mins}m"


def fmt_short_minutes(minutes: Any, missing: str = "--") -> str:
    number = _to_number(minutes)
    if number is None:
        return missing
    return f"{int(round(number))} min"


def fmt_text(value: Any, missing: str = "N/A") -> str:
    if value is None:
        return missing
    text = str(value).strip()
    return text if text else missing


def fmt_bool(value: Any, true_label: str = "Yes", false_label: str = "No", missing: str = "N/A") -> str:
    if isinstance(value, bool):
        return true_label if value else false_label
    if value is None:
        return missing
    return fmt_text(value, missing)


def parse_instant(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value.strip():
        return None
    text = value.strip()
    if text.endswith("Z"):
        text = f"{text[:-1]}+00:00"
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError:
        return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc)


def fmt_datetime(value: Any, missing: str = "N/A", *, seconds: bool = False) -> str:
    parsed = parse_instant(value)
    if parsed is None:
        return fmt_text(value, missing)
    pattern = "%Y-%m-%d %H:%M:%S UTC" if seconds else "%Y-%m-%d %H:%M UTC"
    return parsed.strftime(pattern)


def fmt_clock(value: Any, missing: str = "N/A") -> str:
    parsed = parse_instant(value)
    if parsed is None:
        return fmt_text(value, missing)
    return parsed.strftime("%H:%M")


def fmt_battery(value: Any) -> str:
    return fmt_int(value, "%")


def fmt_rssi(value: Any) -> str:
    return fmt_int(value, " dBm")


def metric_card_html(label: str, value: Any, sub: str = "", tone: str = "default") -> str:
    safe_tone = _safe_tone(tone)
    sub_html = f'<div class="sw-metric__sub">{esc(sub)}</div>' if sub else ""
    return (
        f'<div class="sw-metric sw-metric--{safe_tone}">'
        f'<div class="sw-metric__label">{esc(label)}</div>'
        f'<div class="sw-metric__value">{esc(value)}</div>'
        f"{sub_html}</div>"
    )


def render_metric_grid(cards: Iterable[dict[str, Any]]) -> None:
    items = []
    for card in cards:
        items.append(
            metric_card_html(
                str(card.get("label", "")),
                card.get("value", "--"),
                str(card.get("sub", "") or ""),
                str(card.get("tone", "default")),
            )
        )
    if items:
        st.markdown(f'<div class="sw-metric-grid">{"".join(items)}</div>', unsafe_allow_html=True)


def kv_grid_html(items: Iterable[tuple[str, Any]]) -> str:
    cells = []
    for label, value in items:
        cells.append(
            f'<div class="sw-kv"><div class="sw-kv__label">{esc(label)}</div>'
            f'<div class="sw-kv__value">{esc(value)}</div></div>'
        )
    return f'<div class="sw-kv-grid">{"".join(cells)}</div>'


def render_kv_grid(items: Iterable[tuple[str, Any]]) -> None:
    st.markdown(kv_grid_html(items), unsafe_allow_html=True)


def recommendation_card_html(item: dict[str, Any], *, show_session: bool = True) -> str:
    category = fmt_text(item.get("category"), missing="General")
    title = fmt_text(item.get("title"), missing="Untitled recommendation")
    message = fmt_text(item.get("message"), missing="--")
    meta_parts = []
    session_id = session_id_of(item)
    if show_session and session_id is not None:
        meta_parts.append(f"Session #{session_id}")
    if item.get("createdAt"):
        meta_parts.append(fmt_datetime(item.get("createdAt")))
    meta = " · ".join(meta_parts)
    meta_html = f'<div class="sw-reco-meta">{esc(meta)}</div>' if meta else ""
    return (
        f'<div class="sw-card sw-reco-card"><div class="sw-reco-head">{badge_html(category, "info")}'
        f'{meta_html}</div><div class="sw-reco-title">{esc(title)}</div>'
        f'<div class="sw-reco-body">{esc(message).replace(chr(10), "<br>")}</div></div>'
    )


def _safe_color(color: str) -> str:
    return color if re.fullmatch(r"#[0-9a-fA-F]{3,8}", color or "") else "#4f46e5"


def sparkline_svg(values: Iterable[Any], color: str = "#4f46e5") -> str:
    points = [number for number in (_to_number(value) for value in values) if number is not None]
    if len(points) < 2:
        return '<div class="sw-spark-empty">Waiting for epochs</div>'
    low = min(points)
    high = max(points)
    span = high - low if high != low else 1.0
    width, height, pad = 100.0, 28.0, 3.0
    coords = []
    for index, point in enumerate(points):
        x = pad + (width - 2 * pad) * index / (len(points) - 1)
        y = height - pad - (height - 2 * pad) * (point - low) / span
        coords.append(f"{x:.1f},{y:.1f}")
    last_x, last_y = coords[-1].split(",")
    stroke = _safe_color(color)
    return (
        f'<svg class="sw-spark-svg" viewBox="0 0 {int(width)} {int(height)}" preserveAspectRatio="none" '
        f'aria-hidden="true"><polyline points="{" ".join(coords)}" fill="none" stroke="{stroke}" '
        f'stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>'
        f'<circle cx="{last_x}" cy="{last_y}" r="2.4" fill="{stroke}"/></svg>'
    )


def chart_layout(
    fig: Any,
    *,
    height: int = 330,
    title: str | None = None,
    legend: bool = True,
    hovermode: str = "x unified",
) -> Any:
    fig.update_layout(
        template="plotly_white",
        height=height,
        margin={"l": 12, "r": 12, "t": 52 if title else 24, "b": 12},
        paper_bgcolor="rgba(0,0,0,0)",
        plot_bgcolor="rgba(0,0,0,0)",
        font={"family": "Segoe UI, Arial, sans-serif", "size": 12, "color": "#334155"},
        title={"text": title, "x": 0, "xanchor": "left", "font": {"size": 15, "color": "#0f172a"}}
        if title
        else None,
        legend={
            "orientation": "h",
            "yanchor": "bottom",
            "y": 1.02,
            "xanchor": "right",
            "x": 1,
            "bgcolor": "rgba(0,0,0,0)",
        }
        if legend
        else None,
        showlegend=legend,
        hovermode=hovermode,
        hoverlabel={"bgcolor": "#ffffff", "font": {"color": "#0f172a"}},
    )
    fig.update_xaxes(showgrid=False, linecolor="#e2e8f0", tickfont={"color": "#64748b"})
    fig.update_yaxes(gridcolor="#e8edf5", zeroline=False, tickfont={"color": "#64748b"})
    return fig


def render_plotly_chart(fig: Any, *, key: str | None = None) -> None:
    st.plotly_chart(fig, width="stretch", theme=None, config=PLOTLY_CONFIG, key=key)
