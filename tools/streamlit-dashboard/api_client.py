from __future__ import annotations

from typing import Any, Callable
import requests

DEFAULT_BASE_URL = "http://127.0.0.1:8080"
API_PREFIX = "/api/v1"
DEFAULT_TIMEOUT = (5, 30)

TokenGetter = Callable[[], str | None]
TokenUpdater = Callable[[dict[str, Any]], None]


class ApiError(Exception):
    def __init__(
        self,
        message: str,
        *,
        status_code: int | None = None,
        title: str | None = None,
        detail: str | None = None,
        errors: dict[str, str] | None = None,
        payload: Any = None,
        connection_error: bool = False,
    ) -> None:
        super().__init__(message)
        self.message = message
        self.status_code = status_code
        self.title = title
        self.detail = detail
        self.errors = errors or {}
        self.payload = payload
        self.connection_error = connection_error


def _clean_params(params: dict[str, Any] | None) -> dict[str, Any] | None:
    if not params:
        return None
    cleaned: dict[str, Any] = {}
    for key, value in params.items():
        if value is None:
            continue
        if value is True:
            cleaned[key] = "true"
        elif value is False:
            cleaned[key] = "false"
        else:
            cleaned[key] = value
    return cleaned or None


def _decode_response(response: requests.Response) -> Any:
    if response.status_code == 204 or not response.content:
        return None
    try:
        return response.json()
    except ValueError:
        text = response.text.strip()
        return text or None


def _problem_fields(payload: Any, status_code: int) -> tuple[str | None, str | None, dict[str, str], str]:
    title: str | None = None
    detail: str | None = None
    errors: dict[str, str] = {}
    if isinstance(payload, dict):
        if isinstance(payload.get("title"), str):
            title = payload["title"]
        if isinstance(payload.get("detail"), str):
            detail = payload["detail"]
        raw_errors = payload.get("errors")
        if isinstance(raw_errors, dict):
            errors = {str(key): str(value) for key, value in raw_errors.items()}
        base = detail or title or f"Request failed with HTTP {status_code}."
        if errors:
            message = f"{base} " + "; ".join(f"{key}: {value}" for key, value in errors.items())
        else:
            message = base
        return title, detail, errors, message
    if isinstance(payload, str) and payload.strip():
        message = payload.strip()[:1000]
        return title, detail, errors, message
    return title, detail, errors, f"Request failed with HTTP {status_code}."


def _error_from_response(response: requests.Response, payload: Any) -> ApiError:
    title, detail, errors, message = _problem_fields(payload, response.status_code)
    return ApiError(
        message,
        status_code=response.status_code,
        title=title,
        detail=detail,
        errors=errors,
        payload=payload,
    )


class ApiClient:
    def __init__(
        self,
        base_url: str = DEFAULT_BASE_URL,
        *,
        access_token_getter: TokenGetter | None = None,
        refresh_token_getter: TokenGetter | None = None,
        token_updater: TokenUpdater | None = None,
        on_auth_expired: Callable[[], None] | None = None,
        timeout: tuple[float, float] = DEFAULT_TIMEOUT,
    ) -> None:
        self.base_url = self.normalize_base_url(base_url)
        self._get_access_token = access_token_getter or (lambda: None)
        self._get_refresh_token = refresh_token_getter or (lambda: None)
        self._token_updater = token_updater or (lambda payload: None)
        self._on_auth_expired = on_auth_expired or (lambda: None)
        self._timeout = timeout
        self._session = requests.Session()

    @staticmethod
    def normalize_base_url(base_url: str | None) -> str:
        value = (base_url or "").strip()
        if not value:
            return DEFAULT_BASE_URL
        if not value.lower().startswith(("http://", "https://")):
            value = f"http://{value}"
        value = value.rstrip("/")
        if value.lower().endswith(API_PREFIX):
            value = value[: -len(API_PREFIX)].rstrip("/")
        return value or DEFAULT_BASE_URL

    def close(self) -> None:
        self._session.close()

    def request(
        self,
        method: str,
        path: str,
        *,
        params: dict[str, Any] | None = None,
        json_body: Any = None,
        auth: bool = True,
        allow_refresh: bool = True,
        timeout: tuple[float, float] | float | None = None,
    ) -> Any:
        url = f"{self.base_url}{API_PREFIX}{path}"
        headers = {"Accept": "application/json"}
        if auth:
            token = self._get_access_token()
            if token:
                headers["Authorization"] = f"Bearer {token}"
        try:
            response = self._session.request(
                method,
                url,
                headers=headers,
                params=_clean_params(params),
                json=json_body,
                timeout=timeout or self._timeout,
            )
        except requests.Timeout as exc:
            raise ApiError(
                "The backend request timed out. Check that the service is running and try again.",
                connection_error=True,
            ) from exc
        except requests.RequestException as exc:
            raise ApiError(
                f"Cannot reach the backend at {self.base_url}. Check that it is running and that the URL is correct.",
                connection_error=True,
            ) from exc

        payload = _decode_response(response)
        if 200 <= response.status_code < 300:
            return payload

        if response.status_code == 401 and auth and allow_refresh:
            if self._try_refresh():
                return self.request(
                    method,
                    path,
                    params=params,
                    json_body=json_body,
                    auth=True,
                    allow_refresh=False,
                    timeout=timeout,
                )
            self._on_auth_expired()
            raise ApiError(
                "Your session has expired. Please sign in again.",
                status_code=401,
                title="Unauthorized",
                detail="Your session has expired. Please sign in again.",
                payload=payload,
            )

        raise _error_from_response(response, payload)

    def _try_refresh(self) -> bool:
        refresh_token = self._get_refresh_token()
        if not refresh_token:
            return False
        try:
            payload = self.request(
                "POST",
                "/auth/refresh",
                json_body={"refreshToken": refresh_token},
                auth=False,
                allow_refresh=False,
            )
        except ApiError as exc:
            if exc.connection_error:
                raise
            return False
        if not isinstance(payload, dict) or not payload.get("accessToken"):
            return False
        self._token_updater(payload)
        return True

    def health(self) -> tuple[dict[str, Any], int]:
        try:
            payload = self.request("GET", "/system/health", auth=False)
            return payload if isinstance(payload, dict) else {"status": "UNKNOWN"}, 200
        except ApiError as exc:
            if exc.status_code == 503 and isinstance(exc.payload, dict):
                return exc.payload, 503
            raise

    def register(self, payload: dict[str, Any]) -> dict[str, Any]:
        return self.request("POST", "/auth/register", json_body=payload, auth=False)

    def login(self, email: str, password: str) -> dict[str, Any]:
        return self.request(
            "POST",
            "/auth/login",
            json_body={"email": email, "password": password},
            auth=False,
        )

    def refresh(self, refresh_token: str) -> dict[str, Any]:
        return self.request(
            "POST",
            "/auth/refresh",
            json_body={"refreshToken": refresh_token},
            auth=False,
            allow_refresh=False,
        )

    def logout(self, refresh_token: str | None = None) -> None:
        body = {"refreshToken": refresh_token} if refresh_token else None
        self.request(
            "POST",
            "/auth/logout",
            json_body=body,
            auth=True,
            allow_refresh=False,
        )

    def get_readiness(self) -> dict[str, Any]:
        return self.request("GET", "/devices/readiness")

    def list_devices(self) -> list[dict[str, Any]]:
        payload = self.request("GET", "/devices")
        return payload if isinstance(payload, list) else []

    def pair_device(self, payload: dict[str, Any]) -> dict[str, Any]:
        return self.request("POST", "/devices/pair", json_body=payload)

    def delete_device(self, device_id: int) -> None:
        self.request("DELETE", f"/devices/{int(device_id)}")

    def start_session(self) -> dict[str, Any]:
        return self.request("POST", "/sessions/start")

    def get_active_session(self) -> dict[str, Any] | None:
        return self.request("GET", "/sessions/active")

    def get_session_status(self, session_id: int) -> dict[str, Any]:
        return self.request("GET", f"/sessions/{int(session_id)}/status")

    def get_live_latest(self, session_id: int) -> dict[str, Any]:
        return self.request("GET", f"/sessions/{int(session_id)}/live-latest")

    def stop_session(self, session_id: int) -> dict[str, Any]:
        return self.request("POST", f"/sessions/{int(session_id)}/stop")

    def cancel_session(self, session_id: int) -> dict[str, Any]:
        return self.request("POST", f"/sessions/{int(session_id)}/cancel")

    def reanalyze_session(self, session_id: int) -> dict[str, Any]:
        return self.request("POST", f"/sessions/{int(session_id)}/reanalyze")

    def get_latest_report(self) -> dict[str, Any]:
        return self.request("GET", "/reports/latest")

    def get_session_report(self, session_id: int) -> dict[str, Any]:
        return self.request("GET", f"/reports/sessions/{int(session_id)}")

    def get_hypnogram(self, session_id: int) -> dict[str, Any]:
        return self.request("GET", f"/reports/sessions/{int(session_id)}/hypnogram")

    def list_recommendations(self, session_id: int | None = None) -> list[dict[str, Any]]:
        params = {"sessionId": session_id} if session_id is not None else None
        payload = self.request("GET", "/recommendations", params=params)
        return payload if isinstance(payload, list) else []

    def get_history_sessions(self, page: int = 0, size: int = 20) -> dict[str, Any]:
        return self.request("GET", "/history/sessions", params={"page": page, "size": size})

    def get_history_summary(self, range_name: str) -> dict[str, Any]:
        return self.request("GET", "/history/summary", params={"range": range_name})

    def list_alerts(self, unread_only: bool = False) -> list[dict[str, Any]]:
        params = {"unread": True} if unread_only else None
        payload = self.request("GET", "/alerts", params=params)
        return payload if isinstance(payload, list) else []

    def mark_alert_read(self, alert_id: int) -> dict[str, Any]:
        return self.request("PATCH", f"/alerts/{int(alert_id)}/read")
