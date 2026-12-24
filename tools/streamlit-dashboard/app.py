from __future__ import annotations

from typing import Any

import streamlit as st

from api_client import ApiClient, ApiError, DEFAULT_BASE_URL
from components import (
    NAV_PAGE_KEY,
    badge_html,
    clear_auth_state,
    esc,
    fmt_battery,
    fmt_datetime,
    fmt_int,
    fmt_rssi,
    fmt_text,
    get_api_client,
    get_current_user,
    get_refresh_token,
    is_authenticated,
    kv_grid_html,
    render_flash,
    render_metric_grid,
    render_notice,
    render_page_header,
    render_section_header,
    save_auth_tokens,
    session_expired,
    set_flash,
    status_badge_html,
    status_tone,
)
from components.evaluation import render_evaluation
from components.history_alerts import render_history_alerts
from components.live_monitor import render_live_monitor

_NAV_PAGES = ["Live Monitor", "Evaluation", "History & Alerts", "Devices"]
_NAV_RADIO_KEY = "nav_radio"
_PAIR_TYPE_OPTIONS: dict[str, str] = {
    "Wristband": "WRISTBAND",
    "Bedside hub": "BEDSIDE_HUB",
}
_WELLNESS_FOOTER = "For wellness awareness only; not intended for medical diagnosis or clinical treatment."

_CSS = """
:root {
  color-scheme: light;
}
html, body, .stApp {
  font-family: "Segoe UI", system-ui, -apple-system, BlinkMacSystemFont, "Helvetica Neue", Arial, sans-serif;
}
.stApp {
  background:
    radial-gradient(circle at 8% 0%, rgba(199, 210, 254, 0.55), rgba(248, 250, 252, 0) 34rem),
    radial-gradient(circle at 96% 14%, rgba(153, 246, 228, 0.35), rgba(248, 250, 252, 0) 30rem),
    linear-gradient(180deg, #f8fafc 0%, #f1f5f9 55%, #f8fafc 100%);
  color: #0f172a;
}
[data-testid="stHeader"] {
  background: rgba(248, 250, 252, 0.82);
  backdrop-filter: blur(8px);
}
.block-container {
  max-width: 1320px;
  padding-top: 1.4rem;
  padding-bottom: 3rem;
}
[data-testid="stSidebar"] {
  background: #ffffff;
  border-right: 1px solid #e2e8f0;
}
[data-testid="stSidebar"] .block-container {
  padding-top: 1.2rem;
  padding-bottom: 2rem;
}
[data-testid="stVerticalBlockBorderWrapper"] {
  border-radius: 16px;
  background-color: rgba(255, 255, 255, 0.92);
}
[data-testid="stWidgetLabel"] p, [data-testid="stWidgetLabel"] label {
  color: #334155 !important;
  font-weight: 600;
}
[data-testid="stCaptionContainer"], .stCaption {
  color: #64748b !important;
}
.stRadio [role="radiogroup"] label p, .stToggle label p {
  color: #334155 !important;
}
[data-testid="stSidebar"] .stRadio [role="radiogroup"] label p {
  color: #334155 !important;
}
[data-baseweb="input"], [data-baseweb="base-input"] {
  background-color: #ffffff !important;
}
[data-baseweb="input"] input, [data-baseweb="base-input"] input, [data-baseweb="textarea"] textarea {
  color: #0f172a !important;
  -webkit-text-fill-color: #0f172a !important;
}
[data-baseweb="select"] > div {
  background-color: #ffffff !important;
  color: #0f172a !important;
}
[data-baseweb="select"] span {
  color: #0f172a !important;
}
[data-testid="stExpander"] summary, [data-testid="stExpander"] summary p {
  color: #1e293b !important;
}
.stButton button, .stFormSubmitButton button, .stPopover button {
  border-radius: 10px;
  font-weight: 600;
}
.stButton button[kind="primary"], .stFormSubmitButton button[kind="primary"],
button[data-testid="stBaseButton-primary"] {
  background-color: #4f46e5 !important;
  border-color: #4f46e5 !important;
  color: #ffffff !important;
}
.stTabs [data-baseweb="tab-list"] {
  gap: 0.35rem;
  border-bottom: 1px solid #e2e8f0;
}
.stTabs [data-baseweb="tab"] {
  border-radius: 10px 10px 0 0;
  padding: 0.55rem 0.9rem;
  color: #475569;
  font-weight: 600;
}
.stTabs [aria-selected="true"] {
  color: #3730a3 !important;
  background: #eef2ff;
}
.stTabs [data-baseweb="tab-highlight"] {
  background-color: #4f46e5 !important;
}
.sw-hero {
  position: relative;
  overflow: hidden;
  background: linear-gradient(135deg, #0f172a 0%, #1e1b4b 58%, #312e81 100%);
  color: #f8fafc;
  border-radius: 20px;
  padding: 1.5rem 1.6rem;
  margin-bottom: 1.25rem;
  box-shadow: 0 14px 34px rgba(15, 23, 42, 0.18);
}
.sw-hero::after {
  content: "";
  position: absolute;
  right: -80px;
  top: -90px;
  width: 240px;
  height: 240px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(129, 140, 248, 0.45), rgba(129, 140, 248, 0));
  pointer-events: none;
}
.sw-kicker {
  font-size: 0.74rem;
  font-weight: 700;
  letter-spacing: 0.12em;
  text-transform: uppercase;
  color: #4f46e5;
  margin-bottom: 0.35rem;
}
.sw-hero .sw-kicker {
  color: #a5b4fc;
}
.sw-page-title {
  font-size: clamp(1.6rem, 4vw, 2.35rem);
  line-height: 1.1;
  font-weight: 750;
  color: #ffffff;
  letter-spacing: -0.02em;
}
.sw-page-sub {
  color: #cbd5e1;
  font-size: 0.98rem;
  line-height: 1.5;
  margin-top: 0.55rem;
  max-width: 75ch;
}
.sw-page-meta {
  color: #e2e8f0;
  margin-top: 0.75rem;
  font-size: 0.85rem;
}
.sw-section-head {
  margin: 1.35rem 0 0.65rem;
}
.sw-section-title {
  font-size: 1.12rem;
  font-weight: 700;
  color: #0f172a;
  letter-spacing: -0.01em;
}
.sw-section-sub {
  font-size: 0.85rem;
  color: #64748b;
  margin-top: 0.15rem;
  line-height: 1.45;
}
.sw-metric-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(165px, 1fr));
  gap: 0.75rem;
  margin: 0.35rem 0 0.75rem;
}
.sw-metric {
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-top: 3px solid #cbd5e1;
  border-radius: 14px;
  padding: 0.85rem 0.95rem;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
  min-width: 0;
}
.sw-metric--accent { border-top-color: #4f46e5; }
.sw-metric--info { border-top-color: #2563eb; }
.sw-metric--success { border-top-color: #0d9488; }
.sw-metric--warning { border-top-color: #d97706; }
.sw-metric--danger { border-top-color: #dc2626; }
.sw-metric--neutral { border-top-color: #64748b; }
.sw-metric__label {
  font-size: 0.72rem;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.07em;
  color: #64748b;
  margin-bottom: 0.35rem;
}
.sw-metric__value {
  font-size: 1.32rem;
  font-weight: 750;
  color: #0f172a;
  line-height: 1.2;
  overflow-wrap: anywhere;
}
.sw-metric__sub {
  font-size: 0.76rem;
  color: #64748b;
  margin-top: 0.35rem;
  line-height: 1.4;
  overflow-wrap: anywhere;
}
.sw-spark-grid {
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
}
.sw-spark-card {
  min-height: 108px;
}
.sw-spark-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 0.65rem;
}
.sw-spark-row .sw-metric__value {
  font-size: 1.08rem;
}
.sw-spark-svg {
  width: 92px;
  height: 32px;
  flex: 0 0 92px;
  overflow: visible;
}
.sw-spark-empty {
  font-size: 0.7rem;
  color: #94a3b8;
  border: 1px dashed #cbd5e1;
  border-radius: 8px;
  padding: 0.35rem 0.45rem;
  white-space: nowrap;
}
.sw-card {
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 16px;
  padding: 1rem 1.05rem;
  margin: 0.55rem 0;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
  overflow-wrap: anywhere;
}
.sw-card-title {
  font-size: 0.98rem;
  font-weight: 700;
  color: #0f172a;
  margin-bottom: 0.35rem;
}
.sw-card-text {
  font-size: 0.9rem;
  line-height: 1.55;
  color: #334155;
}
.sw-kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 0.65rem 0.8rem;
  margin-top: 0.55rem;
}
.sw-kv {
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  padding: 0.55rem 0.65rem;
  min-width: 0;
}
.sw-kv__label {
  font-size: 0.69rem;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  font-weight: 700;
  color: #64748b;
  margin-bottom: 0.22rem;
}
.sw-kv__value {
  font-size: 0.9rem;
  color: #0f172a;
  font-weight: 600;
  line-height: 1.4;
  overflow-wrap: anywhere;
}
.sw-badge {
  display: inline-flex;
  align-items: center;
  gap: 0.25rem;
  padding: 0.16rem 0.48rem;
  border-radius: 999px;
  font-size: 0.68rem;
  font-weight: 750;
  letter-spacing: 0.04em;
  line-height: 1.45;
  white-space: nowrap;
  border: 1px solid transparent;
  vertical-align: middle;
}
.sw-badge--default, .sw-badge--neutral {
  background: #f1f5f9;
  color: #475569;
  border-color: #e2e8f0;
}
.sw-badge--accent {
  background: #eef2ff;
  color: #3730a3;
  border-color: #c7d2fe;
}
.sw-badge--info {
  background: #eff6ff;
  color: #1d4ed8;
  border-color: #bfdbfe;
}
.sw-badge--success {
  background: #ecfdf5;
  color: #047857;
  border-color: #a7f3d0;
}
.sw-badge--warning {
  background: #fffbeb;
  color: #b45309;
  border-color: #fde68a;
}
.sw-badge--danger {
  background: #fef2f2;
  color: #b91c1c;
  border-color: #fecaca;
}
.sw-notice {
  border: 1px solid #e2e8f0;
  border-left: 4px solid #64748b;
  background: #ffffff;
  border-radius: 10px;
  padding: 0.75rem 0.9rem;
  margin: 0.55rem 0;
}
.sw-notice--info {
  border-left-color: #2563eb;
  background: #eff6ff;
  color: #1e3a8a;
}
.sw-notice--success {
  border-left-color: #0d9488;
  background: #f0fdfa;
  color: #115e59;
}
.sw-notice--warning {
  border-left-color: #d97706;
  background: #fffbeb;
  color: #78350f;
}
.sw-notice--danger {
  border-left-color: #dc2626;
  background: #fef2f2;
  color: #7f1d1d;
}
.sw-notice__title {
  font-weight: 700;
  font-size: 0.9rem;
  margin-bottom: 0.15rem;
}
.sw-notice__body {
  font-size: 0.86rem;
  line-height: 1.5;
}
.sw-notice ul {
  margin: 0.3rem 0 0;
  padding-left: 1.15rem;
  font-size: 0.86rem;
  line-height: 1.5;
}
.sw-notice li {
  margin: 0.1rem 0;
}
.sw-session-card {
  border-left: 4px solid #4f46e5;
}
.sw-session-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 0.75rem;
  flex-wrap: wrap;
  margin-bottom: 0.25rem;
}
.sw-session-title {
  font-size: 1.02rem;
  font-weight: 750;
  color: #0f172a;
  display: flex;
  align-items: center;
  gap: 0.45rem;
  flex-wrap: wrap;
  line-height: 1.4;
  overflow-wrap: anywhere;
}
.sw-session-dates {
  font-size: 0.8rem;
  color: #64748b;
  margin-top: 0.25rem;
  line-height: 1.45;
  overflow-wrap: anywhere;
}
.sw-session-epochs {
  font-size: 0.78rem;
  font-weight: 700;
  color: #4338ca;
  background: #eef2ff;
  border: 1px solid #c7d2fe;
  border-radius: 999px;
  padding: 0.25rem 0.6rem;
  white-space: nowrap;
}
.sw-device-mini-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 0.7rem;
  margin: 0.45rem 0 0.75rem;
}
.sw-device-mini {
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  padding: 0.7rem 0.8rem;
  box-shadow: 0 3px 10px rgba(15, 23, 42, 0.03);
}
.sw-device-mini__head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 0.5rem;
  font-weight: 700;
  font-size: 0.88rem;
  color: #0f172a;
  flex-wrap: wrap;
}
.sw-device-mini__meta {
  font-size: 0.76rem;
  color: #64748b;
  line-height: 1.5;
  margin-top: 0.3rem;
  overflow-wrap: anywhere;
}
.sw-inline-meta {
  font-size: 0.82rem;
  color: #64748b;
  line-height: 1.65;
  margin: 0.35rem 0 0.55rem;
  overflow-wrap: anywhere;
}
.sw-inline-meta .sw-badge {
  margin-right: 0.15rem;
}
.sw-reco-card {
  border-left: 4px solid #0d9488;
}
.sw-reco-head {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  flex-wrap: wrap;
  margin-bottom: 0.4rem;
}
.sw-reco-meta {
  font-size: 0.74rem;
  color: #64748b;
}
.sw-reco-title {
  font-size: 0.98rem;
  font-weight: 700;
  color: #0f172a;
  margin-bottom: 0.25rem;
  line-height: 1.4;
}
.sw-reco-body {
  font-size: 0.88rem;
  color: #334155;
  line-height: 1.55;
}
.sw-disclaimer {
  margin-top: 1.2rem;
  padding: 0.7rem 0.85rem;
  border: 1px dashed #cbd5e1;
  border-radius: 10px;
  color: #64748b;
  font-size: 0.78rem;
  line-height: 1.5;
  background: #ffffff;
}
.sw-brand {
  display: flex;
  align-items: center;
  gap: 0.7rem;
  margin-bottom: 0.9rem;
}
.sw-brand__mark {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: linear-gradient(135deg, #4f46e5, #0d9488);
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 0.9rem;
  letter-spacing: 0.04em;
  flex: 0 0 42px;
}
.sw-brand__name {
  font-size: 1.02rem;
  font-weight: 800;
  color: #0f172a;
  line-height: 1.2;
}
.sw-brand__sub {
  font-size: 0.72rem;
  color: #64748b;
  margin-top: 0.15rem;
  letter-spacing: 0.04em;
  text-transform: uppercase;
  font-weight: 600;
}
.sw-user-card {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  padding: 0.7rem 0.8rem;
  margin: 0.35rem 0 0.65rem;
}
.sw-user-card__name {
  font-size: 0.9rem;
  font-weight: 700;
  color: #0f172a;
  overflow-wrap: anywhere;
}
.sw-user-card__meta {
  font-size: 0.75rem;
  color: #64748b;
  overflow-wrap: anywhere;
  line-height: 1.4;
  margin-top: 0.12rem;
}
@media (max-width: 820px) {
  .block-container {
    padding-top: 0.9rem;
    padding-left: 0.75rem;
    padding-right: 0.75rem;
  }
  .sw-hero {
    padding: 1.15rem 1.05rem;
    border-radius: 16px;
  }
  .sw-metric-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 0.6rem;
  }
  .sw-spark-grid {
    grid-template-columns: 1fr;
  }
  .sw-kv-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .sw-device-mini-grid {
    grid-template-columns: 1fr;
  }
  [data-testid="stHorizontalBlock"] {
    flex-wrap: wrap !important;
    gap: 0.6rem !important;
  }
  [data-testid="stHorizontalBlock"] > div {
    flex: 1 1 100% !important;
    width: 100% !important;
    min-width: 100% !important;
    box-sizing: border-box;
  }
  .sw-spark-svg {
    width: 80px;
    flex-basis: 80px;
  }
}
@media (max-width: 460px) {
  .sw-kv-grid {
    grid-template-columns: 1fr;
  }
  .sw-metric {
    padding: 0.75rem 0.78rem;
  }
  .sw-metric__value {
    font-size: 1.16rem;
  }
  .sw-session-title {
    font-size: 0.96rem;
  }
}
"""


def _as_int(value: Any) -> int | None:
    try:
        return int(value) if value is not None else None
    except (TypeError, ValueError):
        return None


def _device_type_label(value: Any) -> str:
    normalized = str(value or "").strip().upper()
    if normalized == "WRISTBAND":
        return "Wristband"
    if normalized == "BEDSIDE_HUB":
        return "Bedside hub"
    return fmt_text(value)


def _online_label(value: Any) -> str:
    if value is True:
        return "Online"
    if value is False:
        return "Offline"
    return "N/A"


def _init_state() -> None:
    if "backend_url" not in st.session_state:
        st.session_state["backend_url"] = DEFAULT_BASE_URL
    if "backend_url_input" not in st.session_state:
        st.session_state["backend_url_input"] = ApiClient.normalize_base_url(st.session_state.get("backend_url"))
    if st.session_state.get(NAV_PAGE_KEY) not in _NAV_PAGES:
        st.session_state[NAV_PAGE_KEY] = _NAV_PAGES[0]


def _apply_backend_url() -> None:
    normalized = ApiClient.normalize_base_url(st.session_state.get("backend_url_input"))
    previous = ApiClient.normalize_base_url(st.session_state.get("backend_url"))
    st.session_state["backend_url_input"] = normalized
    st.session_state["backend_url"] = normalized
    if normalized != previous:
        was_authenticated = bool(st.session_state.get("access_token"))
        clear_auth_state()
        if was_authenticated:
            st.session_state["login_notice"] = {
                "tone": "info",
                "title": "Backend URL changed",
                "message": "You were signed out. Sign in again against the new backend URL.",
            }


def _prepare_navigation() -> None:
    page = st.session_state.get(NAV_PAGE_KEY)
    if page not in _NAV_PAGES:
        page = _NAV_PAGES[0]
        st.session_state[NAV_PAGE_KEY] = page
    if st.session_state.get(_NAV_RADIO_KEY) != page:
        st.session_state[_NAV_RADIO_KEY] = page


def _sync_navigation_from_radio() -> None:
    selected = st.session_state.get(_NAV_RADIO_KEY)
    if selected in _NAV_PAGES:
        st.session_state[NAV_PAGE_KEY] = selected


def _render_health_badge(api: ApiClient) -> None:
    try:
        payload, _ = api.health()
    except ApiError as exc:
        st.markdown(
            f'<div class="sw-inline-meta">{badge_html("API OFFLINE", "danger")}</div>',
            unsafe_allow_html=True,
        )
        st.caption(str(exc))
        return
    payload_data = payload if isinstance(payload, dict) else {}
    status = payload_data.get("status")
    database = payload_data.get("database")
    ml = payload_data.get("ml")
    badges = " ".join(
        [
            badge_html(f"API {fmt_text(status)}", status_tone(status)),
            badge_html(f"DB {fmt_text(database)}", status_tone(database)),
            badge_html(f"ML {fmt_text(ml)}", status_tone(ml)),
        ]
    )
    st.markdown(f'<div class="sw-inline-meta">{badges}</div>', unsafe_allow_html=True)
    st.caption(f"Health checked {fmt_datetime(payload_data.get('timestamp'), seconds=True)}")


def _sign_out(api: ApiClient) -> None:
    revoke_failed = False
    try:
        api.logout(get_refresh_token())
    except ApiError:
        revoke_failed = True
    clear_auth_state()
    st.session_state[NAV_PAGE_KEY] = _NAV_PAGES[0]
    if revoke_failed:
        st.session_state["login_notice"] = {
            "tone": "warning",
            "title": "Signed out locally",
            "message": "The backend could not be reached to revoke the refresh token, so it may remain valid until it expires.",
        }
    else:
        st.session_state["login_notice"] = {
            "tone": "info",
            "title": "Signed out",
            "message": "You have been signed out of the dashboard.",
        }
    st.rerun()


def _render_sidebar() -> None:
    api = get_api_client()
    with st.sidebar:
        st.markdown(
            '<div class="sw-brand"><div class="sw-brand__mark">AS</div>'
            '<div><div class="sw-brand__name">AI Sleep Analysis</div>'
            '<div class="sw-brand__sub">Wellness dashboard</div></div></div>',
            unsafe_allow_html=True,
        )
        st.text_input(
            "Backend URL",
            key="backend_url_input",
            on_change=_apply_backend_url,
            help="Base URL of the Spring Boot backend. The /api/v1 prefix is appended automatically.",
        )
        backend_url = st.session_state.get("backend_url", DEFAULT_BASE_URL)
        st.caption(f"Requests use {backend_url}/api/v1")
        _render_health_badge(api)
        if is_authenticated():
            st.divider()
            user = get_current_user()
            st.markdown(
                f'<div class="sw-user-card"><div class="sw-user-card__name">{esc(fmt_text(user.get("name"), missing="Signed-in user"))}</div>'
                f'<div class="sw-user-card__meta">{esc(fmt_text(user.get("email"), missing="Email unavailable"))}</div></div>',
                unsafe_allow_html=True,
            )
            st.markdown('<div class="sw-kicker">Navigate</div>', unsafe_allow_html=True)
            st.radio(
                "Navigation",
                _NAV_PAGES,
                key=_NAV_RADIO_KEY,
                on_change=_sync_navigation_from_radio,
                label_visibility="collapsed",
            )
            st.divider()
            if st.button("Sign out", key="sidebar_sign_out", width="stretch"):
                _sign_out(api)


def _render_auth_screen() -> None:
    api = get_api_client()
    _, center, _ = st.columns([1, 1.8, 1])
    with center:
        render_page_header(
            "AI Sleep Analysis",
            "Monitor paired wristband and bedside hub sessions, inspect ML sleep evaluations, and review trends, alerts, and recommendations.",
            kicker="Hardware & ML dashboard",
        )
        render_flash("login_notice")
        with st.container(border=True, key="auth_container"):
            sign_in_tab, register_tab = st.tabs(["Sign in", "Create account"])
            with sign_in_tab:
                login_error: str | None = None
                with st.form("login_form"):
                    email = st.text_input(
                        "Email",
                        type="email",
                        placeholder="you@example.com",
                        key="login_email",
                        autocomplete="email",
                        required=True,
                    )
                    password = st.text_input(
                        "Password",
                        type="password",
                        placeholder="Your password",
                        key="login_password",
                        autocomplete="current-password",
                        required=True,
                    )
                    login_submitted = st.form_submit_button("Sign in", type="primary", width="stretch")
                if login_submitted:
                    email_value = (email or "").strip()
                    password_value = password or ""
                    if not email_value or not password_value:
                        login_error = "Email and password are required."
                    else:
                        try:
                            response = api.login(email_value, password_value)
                        except ApiError as exc:
                            login_error = str(exc)
                        else:
                            if not isinstance(response, dict) or not response.get("accessToken"):
                                login_error = "The backend returned an unexpected authentication response."
                            else:
                                save_auth_tokens(response)
                                st.session_state[NAV_PAGE_KEY] = _NAV_PAGES[0]
                                st.rerun()
                if login_error:
                    render_notice("Sign in failed", login_error, tone="danger")

            with register_tab:
                register_error: str | None = None
                with st.form("register_form"):
                    name = st.text_input(
                        "Full name",
                        max_chars=120,
                        placeholder="Your name",
                        key="register_name",
                        autocomplete="name",
                        required=True,
                    )
                    register_email = st.text_input(
                        "Email",
                        type="email",
                        max_chars=255,
                        placeholder="you@example.com",
                        key="register_email",
                        autocomplete="email",
                        required=True,
                    )
                    password_columns = st.columns(2)
                    with password_columns[0]:
                        new_password = st.text_input(
                            "Password",
                            type="password",
                            max_chars=72,
                            placeholder="8 to 72 characters",
                            key="register_password",
                            autocomplete="new-password",
                            required=True,
                            help="Between 8 and 72 characters.",
                        )
                    with password_columns[1]:
                        confirm_password = st.text_input(
                            "Confirm password",
                            type="password",
                            max_chars=72,
                            placeholder="Repeat password",
                            key="register_confirm_password",
                            autocomplete="new-password",
                            required=True,
                        )
                    preference_columns = st.columns([1, 1.3])
                    with preference_columns[0]:
                        target_sleep = st.number_input(
                            "Target sleep (minutes per night)",
                            min_value=120,
                            max_value=960,
                            value=480,
                            step=15,
                            key="register_target_sleep",
                        )
                    with preference_columns[1]:
                        timezone_value = st.text_input(
                            "Timezone (optional)",
                            max_chars=64,
                            placeholder="e.g. Asia/Karachi",
                            key="register_timezone",
                            help="IANA timezone name. Leave blank to use the backend default.",
                        )
                    register_submitted = st.form_submit_button("Create account", type="primary", width="stretch")
                if register_submitted:
                    name_value = (name or "").strip()
                    email_value = (register_email or "").strip()
                    password_value = new_password or ""
                    confirm_value = confirm_password or ""
                    if not name_value or not email_value or not password_value:
                        register_error = "Name, email, and password are required."
                    elif len(password_value) < 8 or len(password_value) > 72:
                        register_error = "Password must be between 8 and 72 characters."
                    elif password_value != confirm_value:
                        register_error = "Passwords do not match."
                    else:
                        payload = {
                            "name": name_value,
                            "email": email_value,
                            "password": password_value,
                            "targetSleepMinutes": int(target_sleep) if target_sleep is not None else 480,
                        }
                        timezone_clean = (timezone_value or "").strip()
                        if timezone_clean:
                            payload["timezone"] = timezone_clean
                        try:
                            response = api.register(payload)
                        except ApiError as exc:
                            register_error = str(exc)
                        else:
                            if not isinstance(response, dict) or not response.get("accessToken"):
                                register_error = "The backend returned an unexpected authentication response."
                            else:
                                save_auth_tokens(response)
                                st.session_state[NAV_PAGE_KEY] = _NAV_PAGES[0]
                                st.rerun()
                if register_error:
                    render_notice("Registration failed", register_error, tone="danger")
        st.caption("Session tokens stay in this Streamlit session and are never written to disk. Change the backend URL from the sidebar.")


def _render_paired_key_panel() -> None:
    paired = st.session_state.get("paired_device_key")
    if not isinstance(paired, dict) or not paired.get("deviceKey"):
        return
    type_label = _device_type_label(paired.get("deviceType"))
    meta_parts = [f"Type {type_label}", f"UID {fmt_text(paired.get('deviceUid'))}"]
    label = fmt_text(paired.get("label"), missing="")
    if label:
        meta_parts.append(f"Label {label}")
    with st.container(border=True, key="paired_device_key_panel"):
        st.markdown(
            '<div class="sw-kicker">One-time credential</div><div class="sw-card-title">Device key</div>',
            unsafe_allow_html=True,
        )
        render_notice(
            "Copy this key now",
            "The backend returns this plaintext deviceKey only once. It remains in this Streamlit session until dismissed or you sign out.",
            tone="warning",
        )
        st.code(str(paired.get("deviceKey")), language=None)
        st.markdown(f'<div class="sw-inline-meta">{esc(" · ".join(meta_parts))}</div>', unsafe_allow_html=True)
        if st.button("Dismiss device key", key="device_key_dismiss", width="stretch"):
            st.session_state.pop("paired_device_key", None)
            st.rerun()


def _render_readiness(readiness: dict[str, Any] | None, error: str | None) -> None:
    render_section_header(
        "Hardware readiness",
        "A session can start only when one paired wristband and one paired bedside hub are online.",
    )
    if error:
        render_notice("Readiness unavailable", error, tone="warning")
        return
    if not isinstance(readiness, dict):
        render_notice("Readiness unavailable", "The backend did not return a readiness payload.", tone="warning")
        return
    ready = readiness.get("ready")
    wristband_online = readiness.get("wristbandOnline")
    hub_online = readiness.get("bedsideHubOnline")
    cards = [
        {
            "label": "Pairing readiness",
            "value": "Ready" if ready is True else "Not ready" if ready is False else "--",
            "sub": "Both units online" if ready is True else "Waiting for both units" if ready is False else "Status unavailable",
            "tone": "success" if ready is True else "warning" if ready is False else "default",
        },
        {
            "label": "Wristband",
            "value": _online_label(wristband_online),
            "sub": f"{fmt_int(readiness.get('pairedWristbands'))} paired",
            "tone": "success" if wristband_online is True else "warning" if wristband_online is False else "default",
        },
        {
            "label": "Bedside hub",
            "value": _online_label(hub_online),
            "sub": f"{fmt_int(readiness.get('pairedBedsideHubs'))} paired",
            "tone": "success" if hub_online is True else "warning" if hub_online is False else "default",
        },
        {
            "label": "Offline threshold",
            "value": fmt_int(readiness.get("thresholdSeconds"), " s"),
            "sub": f"Server time {fmt_datetime(readiness.get('serverTime'))}",
            "tone": "default",
        },
    ]
    render_metric_grid(cards)


def _render_pair_form(api: ApiClient) -> None:
    render_section_header(
        "Pair a device",
        "Pair one wristband and one bedside hub. Device UID is required; label and firmware are optional.",
    )
    pair_error: str | None = None
    with st.form("device_pair_form", clear_on_submit=True):
        columns = st.columns([1.5, 1.1, 1.3, 1.0, 1.0], vertical_alignment="bottom")
        with columns[0]:
            device_uid = st.text_input(
                "Device UID",
                max_chars=100,
                placeholder="e.g. wristband-001",
                key="pair_device_uid",
                required=True,
            )
        with columns[1]:
            type_label = st.selectbox(
                "Device type",
                list(_PAIR_TYPE_OPTIONS.keys()),
                key="pair_device_type",
            )
        with columns[2]:
            label = st.text_input(
                "Label (optional)",
                max_chars=100,
                placeholder="e.g. Left wrist",
                key="pair_device_label",
            )
        with columns[3]:
            firmware = st.text_input(
                "Firmware (optional)",
                max_chars=50,
                placeholder="e.g. 1.0.0",
                key="pair_device_firmware",
            )
        with columns[4]:
            submitted = st.form_submit_button("Pair device", type="primary", width="stretch")
    if submitted:
        uid_value = (device_uid or "").strip()
        device_type = _PAIR_TYPE_OPTIONS.get(type_label, "WRISTBAND")
        if not uid_value:
            pair_error = "Device UID is required."
        else:
            payload: dict[str, Any] = {"deviceUid": uid_value, "deviceType": device_type}
            label_value = (label or "").strip()
            firmware_value = (firmware or "").strip()
            if label_value:
                payload["label"] = label_value
            if firmware_value:
                payload["firmwareVersion"] = firmware_value
            try:
                response = api.pair_device(payload)
            except ApiError as exc:
                if session_expired(exc):
                    st.rerun()
                pair_error = str(exc)
            else:
                response_data = response if isinstance(response, dict) else {}
                key_value = response_data.get("deviceKey")
                saved = {
                    "deviceKey": key_value,
                    "deviceUid": response_data.get("deviceUid", uid_value),
                    "deviceType": response_data.get("deviceType", device_type),
                    "label": response_data.get("label", label_value),
                }
                if key_value:
                    st.session_state["paired_device_key"] = saved
                    set_flash(
                        "device_flash",
                        "success",
                        "Device paired",
                        f"{_device_type_label(saved.get('deviceType'))} {fmt_text(saved.get('deviceUid'))} paired successfully. Copy the one-time key at the top of the page.",
                    )
                else:
                    set_flash(
                        "device_flash",
                        "warning",
                        "Device paired without a key",
                        "The backend response did not include a deviceKey. Unpair and pair the device again if you need the plaintext key.",
                    )
                st.rerun()
    if pair_error:
        render_notice("Pairing failed", pair_error, tone="danger")


def _render_device_card(api: ApiClient, device: dict[str, Any], index: int) -> None:
    device_id = _as_int(device.get("id"))
    status = device.get("status")
    type_label = _device_type_label(device.get("deviceType"))
    label = fmt_text(device.get("label"), missing="")
    title = f"{type_label} · {label}" if label else type_label
    uid = fmt_text(device.get("deviceUid"))
    container_key = f"device_card_{device_id if device_id is not None else f'missing_{index}'}"
    with st.container(border=True, key=container_key):
        st.markdown(
            f'<div class="sw-session-head"><div>'
            f'<div class="sw-session-title">{esc(title)} {status_badge_html(status)}</div>'
            f'<div class="sw-session-dates">UID {esc(uid)} · Last seen {esc(fmt_datetime(device.get("lastSeenAt")))}</div>'
            f'</div><div class="sw-session-epochs">{esc(f"Device #{device_id}" if device_id is not None else "Device")}</div></div>',
            unsafe_allow_html=True,
        )
        detail_items = [
            ("Device UID", uid),
            ("Device type", type_label),
            ("Label", fmt_text(device.get("label"))),
            ("Status", fmt_text(status)),
            ("Firmware", fmt_text(device.get("firmwareVersion"))),
            ("Battery", fmt_battery(device.get("batteryPct"))),
            ("Signal RSSI", fmt_rssi(device.get("signalRssi"))),
            ("Last seen", fmt_datetime(device.get("lastSeenAt"))),
            ("Paired at", fmt_datetime(device.get("createdAt"))),
            ("Updated", fmt_datetime(device.get("updatedAt"))),
        ]
        st.markdown(kv_grid_html(detail_items), unsafe_allow_html=True)
        if device_id is not None:
            with st.popover("Unpair device", width="stretch"):
                st.caption(f"{title} · UID {uid}")
                st.markdown("Unpairing revokes the device credential and removes it from this account. This cannot be undone.")
                if st.button(
                    "Confirm unpair",
                    key=f"device_unpair_confirm_{device_id}",
                    type="primary",
                    width="stretch",
                ):
                    try:
                        api.delete_device(device_id)
                    except ApiError as exc:
                        if session_expired(exc):
                            st.rerun()
                        render_notice("Unpair failed", str(exc), tone="danger")
                    else:
                        set_flash(
                            "device_flash",
                            "success",
                            "Device removed",
                            f"{title} (UID {uid}) was unpaired and removed.",
                        )
                        st.rerun()


def _render_devices_list(api: ApiClient, devices: list[dict[str, Any]] | None, error: str | None) -> None:
    render_section_header(
        "Paired devices",
        "Battery, signal strength, and last-seen timestamps come from the backend device registry.",
    )
    if error:
        render_notice("Devices unavailable", error, tone="warning")
        return
    if devices is None:
        render_notice("Devices unavailable", "The backend did not return a device list.", tone="warning")
        return
    if not devices:
        render_notice(
            "No devices paired",
            "Use the pairing form above to register one wristband and one bedside hub before starting a session.",
            tone="info",
        )
        return
    for index, device in enumerate(devices):
        if isinstance(device, dict):
            _render_device_card(api, device, index)


def _render_devices_page() -> None:
    render_page_header(
        "Devices",
        "Pair hardware, check live readiness, and remove devices that are no longer in use.",
        kicker="Hardware setup",
    )
    api = get_api_client()
    render_flash("device_flash")
    _render_paired_key_panel()
    controls = st.columns([1.1, 4.2], vertical_alignment="bottom")
    with controls[0]:
        st.button("Refresh", key="devices_refresh", width="stretch")
    with controls[1]:
        st.caption("Readiness uses the backend offline threshold. Missing sensor or device values appear as -- or N/A.")

    readiness: dict[str, Any] | None = None
    readiness_error: str | None = None
    readiness_connection_error = False
    try:
        response = api.get_readiness()
        if isinstance(response, dict):
            readiness = response
        else:
            readiness_error = "The backend did not return a readiness payload."
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        readiness_error = str(exc)
        readiness_connection_error = exc.connection_error

    devices: list[dict[str, Any]] | None = None
    devices_error: str | None = None
    devices_connection_error = False
    try:
        devices = api.list_devices()
    except ApiError as exc:
        if session_expired(exc):
            st.rerun()
        devices_error = str(exc)
        devices_connection_error = exc.connection_error

    if readiness_connection_error and devices_connection_error:
        render_notice(
            "Backend unavailable",
            devices_error or readiness_error or "Cannot reach the backend.",
            tone="danger",
        )
        return

    _render_readiness(readiness, readiness_error)
    _render_pair_form(api)
    _render_devices_list(api, devices, devices_error)


def main() -> None:
    st.set_page_config(
        page_title="AI Sleep Analysis",
        layout="wide",
        initial_sidebar_state="expanded",
    )
    _init_state()
    st.markdown(f"<style>{_CSS}</style>", unsafe_allow_html=True)
    if is_authenticated():
        _prepare_navigation()
    _render_sidebar()
    if not is_authenticated():
        _render_auth_screen()
        return
    page = st.session_state.get(NAV_PAGE_KEY, _NAV_PAGES[0])
    if page == "Live Monitor":
        render_live_monitor()
    elif page == "Evaluation":
        render_evaluation()
    elif page == "History & Alerts":
        render_history_alerts()
    elif page == "Devices":
        _render_devices_page()
    else:
        st.session_state[NAV_PAGE_KEY] = _NAV_PAGES[0]
        render_live_monitor()
    st.markdown(f'<div class="sw-disclaimer">{esc(_WELLNESS_FOOTER)}</div>', unsafe_allow_html=True)


main()
