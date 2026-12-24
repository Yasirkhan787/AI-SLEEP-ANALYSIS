# AI Sleep Analysis - Streamlit Dashboard

Standalone Streamlit dashboard for the AI Sleep Analysis backend. It provides live hardware/session monitoring, ML sleep evaluation, history and alerts, recommendations, and device pairing. The UI is responsive for desktop and mobile browsers and talks only to the existing Spring Boot backend.

## Prerequisites

- The Spring Boot backend must be running (default `http://127.0.0.1:8080`).
- Python 3.14 with the Windows `py` launcher is used for the commands below.
- No frontend build is required. Streamlit calls the backend server-side, so its `/api/v1` routes are used directly.

The dashboard defaults to `http://127.0.0.1:8080`. The backend URL can be changed in the sidebar; a trailing `/api/v1` is accepted and normalized automatically.

## Setup on Windows (PowerShell)

Open PowerShell and run:

```powershell
Set-Location "D:\FYP SHIFA\AI-Sleep Analysis\tools\streamlit-dashboard"
py -3.14 -m venv .venv
& ".\.venv\Scripts\python.exe" -m pip install --upgrade pip
& ".\.venv\Scripts\python.exe" -m pip install -r requirements.txt
```

The virtual environment is local to `tools/streamlit-dashboard/.venv` and is already ignored by the repository `.gitignore`.

## Run on the same computer

Start the backend first, then run:

```powershell
Set-Location "D:\FYP SHIFA\AI-Sleep Analysis\tools\streamlit-dashboard"
& ".\.venv\Scripts\python.exe" -m streamlit run app.py --server.address 127.0.0.1 --server.port 8501
```

Open `http://127.0.0.1:8501` in the browser. Stop the server with `Ctrl+C`.

## Run for a phone or another device on the same LAN

Start the backend first, then bind Streamlit to all network interfaces:

```powershell
Set-Location "D:\FYP SHIFA\AI-Sleep Analysis\tools\streamlit-dashboard"
& ".\.venv\Scripts\python.exe" -m streamlit run app.py --server.address 0.0.0.0 --server.port 8501
```

On the computer, find its LAN IPv4 address:

```powershell
ipconfig
```

Use the IPv4 address of the active Wi-Fi or Ethernet adapter. On the phone, connected to the same LAN, open:

```text
http://<PC_IPv4>:8501
```

For example: `http://192.168.1.25:8501`. Do not use `127.0.0.1` on the phone; that points to the phone itself.

The backend calls run on the PC hosting Streamlit, so the sidebar can keep `http://127.0.0.1:8080` when the backend is on that PC. If the backend is on another machine, enter a URL that the Streamlit PC can reach.

### Windows Firewall

If the phone cannot open the dashboard, allow inbound TCP port 8501 on the PC. Run PowerShell as Administrator for a persistent rule:

```powershell
New-NetFirewallRule -DisplayName "AI Sleep Streamlit 8501" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8501 -Profile Private
```

Also confirm that:

- The phone and PC are on the same network and the network profile is Private.
- The PC's IPv4 address is used, not `127.0.0.1`.
- Port 8501 is not blocked by another security tool.
- The Streamlit window is still running and bound to `0.0.0.0`.

To remove the firewall rule later:

```powershell
Remove-NetFirewallRule -DisplayName "AI Sleep Streamlit 8501"
```

## Dashboard sections

- **Live Monitor:** hardware readiness, Start/Stop/Cancel session controls, live merged epoch readings, rolling sparklines, cardio trend, and session status. Auto-refresh can be set to 5 seconds, 3 seconds, or Off.
- **Evaluation:** session picker, sleep summary, truthfulness/data-availability metadata, hypnogram, stage distribution, cardio and environment charts, apnea indicators, recommendations, raw JSON, and reanalysis polling.
- **History & Alerts:** day/week/month summary trend, paginated stacked session cards, "Open in Evaluation" links, unread-only alert filtering with mark-as-read, and all recommendations.
- **Devices:** backend readiness, paired device cards, pairing form with a one-time `deviceKey` panel, and unpair confirmation.

## Data and behavior notes

- Missing sensor/device values are displayed as `--` or `N/A` rather than inventing data.
- `INSUFFICIENT_DATA` and `ANALYSIS_FAILED` sessions show the backend `errorMessage` with an unavailable-data notice and available truthfulness metadata. For `ANALYSIS_FAILED`, the dashboard explicitly notes that derived truthfulness metadata was removed by the backend.
- Access and refresh tokens are kept only in the Streamlit session state and are never written to disk.
- A newly paired device's `deviceKey` is shown only from the pairing response; dismiss it after copying it to the device configuration. The panel is cleared on sign-out.
- Login is required for every page. Signing out revokes the refresh token when the backend is reachable and clears local session state.

## Verification commands

```powershell
Set-Location "D:\FYP SHIFA\AI-Sleep Analysis\tools\streamlit-dashboard"
& ".\.venv\Scripts\python.exe" -m pip install -r requirements.txt
& ".\.venv\Scripts\python.exe" -m py_compile app.py api_client.py components\__init__.py components\live_monitor.py components\evaluation.py components\history_alerts.py
& ".\.venv\Scripts\python.exe" -c "import streamlit, requests, plotly, pandas, api_client, components, components.live_monitor, components.evaluation, components.history_alerts; print('imports ok')"
```

## Troubleshooting

- **API OFFLINE in the sidebar:** check that the backend is running, verify the Backend URL in the sidebar, and confirm the URL is reachable from the PC running Streamlit.
- **Session expired:** sign in again. The dashboard refreshes access tokens automatically when a valid refresh token is available.
- **Phone cannot connect:** allow TCP 8501 through Windows Firewall, verify the PC IPv4 address with `ipconfig`, and ensure both devices are on the same LAN.
- **Backend URL changed while signed in:** the dashboard signs you out and asks you to sign in again against the new backend.
