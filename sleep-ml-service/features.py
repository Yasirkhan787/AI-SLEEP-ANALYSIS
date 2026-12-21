import numpy as np
import pandas as pd


def clean_epoch_dataframe(epochs: list[dict]) -> pd.DataFrame:
    """Convert raw incoming epoch dicts into a cleaned, sorted DataFrame."""
    df = pd.DataFrame(epochs).sort_values("epochIndex").reset_index(drop=True)

    # Rename incoming camelCase fields to internal snake_case
    rename_map = {
        "hrMean": "hr_mean",
        "hrMin": "hr_min",
        "hrMax": "hr_max",
        "hrStd": "hr_std",
        "spo2Mean": "spo2_mean",
        "spo2Min": "spo2_min",
        "spo2Max": "spo2_max",
        "spo2Std": "spo2_std",
        "activityMean": "activity_mean",
        "activityStd": "activity_std",
        "activityMax": "activity_max",
        "skinTemp": "skin_temp_mean",
        "skinTempStd": "skin_temp_std",
        "roomTemp": "room_temp",
        "humidity": "humidity",
        "noiseDb": "noise_db",
        "snoreCount": "snore_count",
        "lightLux": "light_lux",
    }
    df = df.rename(columns=rename_map)

    # Ensure required columns exist
    for col in rename_map.values():
        if col not in df.columns:
            df[col] = np.nan

    # Remove physically impossible sensor glitches
    df.loc[(df["hr_mean"] < 30) | (df["hr_mean"] > 200), "hr_mean"] = np.nan
    df.loc[(df["spo2_mean"] < 50) | (df["spo2_mean"] > 100), "spo2_mean"] = np.nan
    df.loc[(df["spo2_min"] < 50) | (df["spo2_min"] > 100), "spo2_min"] = np.nan
    df.loc[(df["skin_temp_mean"] < 20) | (df["skin_temp_mean"] > 42), "skin_temp_mean"] = np.nan

    # Interpolate short gaps (up to 2 epochs), then fill remaining edges with safe defaults
    defaults = {
        "hr_mean": 65.0,
        "spo2_mean": 96.0,
        "activity_mean": 0.01,
        "skin_temp_mean": 33.5,
        "hr_std": 0.0,
        "spo2_std": 0.0,
        "activity_std": 0.0,
        "skin_temp_std": 0.0,
        "snore_count": 0.0,
    }
    for col in ["hr_mean", "spo2_mean", "activity_mean", "skin_temp_mean"]:
        df[col] = df[col].interpolate(limit=2).ffill().bfill().fillna(defaults[col])

    df["hr_min"] = df["hr_min"].fillna(df["hr_mean"] - 2.0)
    df["hr_max"] = df["hr_max"].fillna(df["hr_mean"] + 2.0)
    df["spo2_min"] = df["spo2_min"].fillna(df["spo2_mean"] - 1.0)
    df["spo2_max"] = df["spo2_max"].fillna(df["spo2_mean"] + 0.5)
    df["activity_max"] = df["activity_max"].fillna(df["activity_mean"] * 1.5)

    for col in ["hr_std", "spo2_std", "activity_std", "skin_temp_std", "snore_count"]:
        df[col] = df[col].fillna(defaults[col])

    return df


def build_stage_features(df: pd.DataFrame, feature_cols: list[str]) -> np.ndarray:
    """Build the 31 DREAMT V2 features for Model 1 (Sleep/Wake & 4-Stage)."""
    g = df.copy()

    g["hr_range"] = (g["hr_max"] - g["hr_min"]).clip(lower=0)
    g["is_still"] = (g["activity_mean"] < 0.015).astype(np.float32)

    g["hr_smooth"] = g["hr_mean"].rolling(3, center=True, min_periods=1).median()
    g["act_smooth"] = g["activity_mean"].rolling(3, center=True, min_periods=1).median()
    g["temp_smooth"] = g["skin_temp_mean"].rolling(3, center=True, min_periods=1).median()

    hr_med = g["hr_smooth"].median()
    hr_iqr = max(g["hr_smooth"].quantile(0.75) - g["hr_smooth"].quantile(0.25), 1.0)
    g["hr_rel"] = (g["hr_smooth"] - hr_med) / hr_iqr

    act_med = g["act_smooth"].median()
    act_iqr = max(g["act_smooth"].quantile(0.75) - g["act_smooth"].quantile(0.25), 1e-4)
    g["act_rel"] = (g["act_smooth"] - act_med) / act_iqr

    temp_med = g["temp_smooth"].median()
    temp_iqr = max(g["temp_smooth"].quantile(0.75) - g["temp_smooth"].quantile(0.25), 0.1)
    g["temp_rel"] = (g["temp_smooth"] - temp_med) / temp_iqr
    g["temp_from_start"] = g["temp_smooth"] - g["temp_smooth"].iloc[:5].median()

    for w in [5, 21, 61]:
        g[f"hr_mean_{w}"] = g["hr_rel"].rolling(w, center=True, min_periods=1).mean()
        g[f"hr_std_{w}"] = g["hr_rel"].rolling(w, center=True, min_periods=1).std().fillna(0)
        g[f"act_sum_{w}"] = g["act_smooth"].rolling(w, center=True, min_periods=1).sum()
        g[f"act_max_{w}"] = g["activity_max"].rolling(w, center=True, min_periods=1).max()
        g[f"still_pct_{w}"] = g["is_still"].rolling(w, center=True, min_periods=1).mean()
        g[f"temp_mean_{w}"] = g["temp_rel"].rolling(w, center=True, min_periods=1).mean()

    g["hr_slope_10"] = g["hr_rel"].diff(10).fillna(0)
    g["temp_slope_10"] = g["temp_rel"].diff(10).fillna(0)
    g["night_progress"] = np.linspace(0, 1, len(g))
    g["minutes_elapsed"] = np.arange(len(g)) * 0.5

    return g[feature_cols].fillna(0).to_numpy(dtype=np.float32)


def build_apnea_features(df: pd.DataFrame, feature_cols: list[str]) -> np.ndarray:
    """Build the 33 UCDB features for Model 2 (Sleep-Apnea Risk)."""
    g = df.copy()

    spo2_local_base = g["spo2_mean"].rolling(21, center=True, min_periods=1).quantile(0.90)
    spo2_night_med = g["spo2_mean"].median()

    g["spo2_drop_local"] = (spo2_local_base - g["spo2_min"]).clip(lower=0)
    g["spo2_drop_night"] = (spo2_night_med - g["spo2_min"]).clip(lower=0)
    g["spo2_range"] = (g["spo2_max"] - g["spo2_min"]).clip(lower=0)
    g["spo2_dip_3pct"] = (g["spo2_drop_local"] >= 3.0).astype(np.float32)
    g["spo2_dip_4pct"] = (g["spo2_drop_local"] >= 4.0).astype(np.float32)
    g["spo2_under_90"] = (g["spo2_min"] < 90.0).astype(np.float32)

    g["spo2_drop_prev1"] = g["spo2_drop_local"].shift(1).fillna(0)
    g["spo2_drop_next1"] = g["spo2_drop_local"].shift(-1).fillna(0)
    g["spo2_drop_next2"] = g["spo2_drop_local"].shift(-2).fillna(0)
    g["spo2_delta_next"] = (g["spo2_min"].shift(-1) - g["spo2_min"]).fillna(0)

    hr_med = g["hr_mean"].median()
    hr_iqr = max(g["hr_mean"].quantile(0.75) - g["hr_mean"].quantile(0.25), 1.0)
    g["hr_rel"] = (g["hr_mean"] - hr_med) / hr_iqr
    g["hr_range"] = (g["hr_max"] - g["hr_min"]).clip(lower=0)
    g["hr_surge_next1"] = (g["hr_max"].shift(-1) - g["hr_min"]).fillna(0)

    for w in [5, 11, 21]:
        g[f"spo2_drop_mean_{w}"] = g["spo2_drop_local"].rolling(w, center=True, min_periods=1).mean()
        g[f"spo2_drop_max_{w}"] = g["spo2_drop_local"].rolling(w, center=True, min_periods=1).max()
        g[f"spo2_std_mean_{w}"] = g["spo2_std"].rolling(w, center=True, min_periods=1).mean()
        g[f"dip3_rate_{w}"] = g["spo2_dip_3pct"].rolling(w, center=True, min_periods=1).mean()
        g[f"hr_std_mean_{w}"] = g["hr_std"].rolling(w, center=True, min_periods=1).mean()
        g[f"hr_range_mean_{w}"] = g["hr_range"].rolling(w, center=True, min_periods=1).mean()

    return g[feature_cols].fillna(0).to_numpy(dtype=np.float32)
