import numpy as np
import pandas as pd

DISCLAIMER = (
    "For wellness awareness only; not intended for medical diagnosis or clinical treatment."
)

# Mild prior-calibration multipliers to offset DREAMT's clinical class imbalance
# (Wake: 25%, Light: 61%, Deep: 3.4%, REM: 10.5%) while staying driven by Model 1 probabilities
STAGE_CALIBRATION = np.array([1.0, 1.0, 2.6, 1.7], dtype=np.float32)


def smooth_probs(probs: np.ndarray, window: int) -> np.ndarray:
    """Apply centered moving-average smoothing to epoch probabilities."""
    if probs.ndim == 1:
        return pd.Series(probs).rolling(window, center=True, min_periods=1).mean().to_numpy()
    return pd.DataFrame(probs).rolling(window, center=True, min_periods=1).mean().to_numpy()


def _count_clusters(binary_flags: np.ndarray) -> int:
    """Count distinct contiguous runs of 1s in a binary array."""
    if len(binary_flags) == 0:
        return 0
    return int(np.sum(np.diff(np.concatenate(([0], binary_flags.astype(int)))) == 1))


def compute_sleep_report(
    session_id: int,
    df: pd.DataFrame,
    bin_probs: np.ndarray,
    stage_probs: np.ndarray,
    apnea_probs: np.ndarray,
    stage_labels: dict[int, str],
    apnea_threshold: float = 0.50,
) -> dict:
    n_epochs = len(df)
    time_in_bed_min = round(n_epochs * 0.5, 1)

    # 1. Final epoch-level stage predictions (prior-calibrated 4-stage + binary consistency)
    is_sleep = (bin_probs[:, 1] >= 0.50).astype(int)
    cal_probs = stage_probs * STAGE_CALIBRATION
    cal_probs = cal_probs / np.clip(cal_probs.sum(axis=1, keepdims=True), 1e-6, None)
    raw_stage = cal_probs.argmax(axis=1)
    final_stage = np.where(is_sleep == 0, 0, np.where(raw_stage == 0, 1, raw_stage))

    confidences = cal_probs[np.arange(n_epochs), final_stage]

    # 2. Core sleep timing metrics
    sleep_epochs = int(np.sum(final_stage > 0))
    wake_epochs = n_epochs - sleep_epochs
    total_sleep_min = round(sleep_epochs * 0.5, 1)
    awake_min = round(wake_epochs * 0.5, 1)
    sleep_efficiency = round((sleep_epochs / max(n_epochs, 1)) * 100.0, 1)

    sleep_indices = np.where(final_stage > 0)[0]
    onset_epochs = int(sleep_indices[0]) if len(sleep_indices) > 0 else n_epochs
    sleep_onset_min = round(onset_epochs * 0.5, 1)

    awakenings = 0
    if len(sleep_indices) > 0:
        after_onset = final_stage[sleep_indices[0]:]
        awakenings = int(np.sum((after_onset[:-1] > 0) & (after_onset[1:] == 0)))

    stage_minutes = {}
    stage_percentages = {}
    for code, name in stage_labels.items():
        cnt = int(np.sum(final_stage == code))
        stage_minutes[name] = round(cnt * 0.5, 1)
        stage_percentages[name] = round((cnt / max(n_epochs, 1)) * 100.0, 1)

    # 3. Sleep Score (0-100)
    duration_pts = min(total_sleep_min / 450.0, 1.0) * 45.0
    efficiency_pts = min(sleep_efficiency / 92.0, 1.0) * 35.0
    continuity_pts = max(0.0, 20.0 - awakenings * 2.5)
    sleep_score = round(min(100.0, max(0.0, duration_pts + efficiency_pts + continuity_pts)), 1)

    if sleep_score >= 85:
        quality_label = "Optimal"
    elif sleep_score >= 70:
        quality_label = "Good"
    elif sleep_score >= 55:
        quality_label = "Fair"
    else:
        quality_label = "Poor"

    star_rating = round(max(1.0, min(5.0, (sleep_score / 100.0) * 5.0)), 1)

    # 4. Vitals & Estimated Stress / Emotional State
    avg_hr = round(float(df["hr_mean"].mean()), 1)
    min_hr = round(float(df["hr_min"].min()), 1)
    max_hr = round(float(df["hr_max"].max()), 1)
    avg_spo2 = round(float(df["spo2_mean"].mean()), 1)
    min_spo2 = round(float(df["spo2_min"].min()), 1)

    hr_elev_component = np.clip((avg_hr - 55.0) / 35.0, 0.0, 1.0) * 45.0
    restless_rate = float((df["activity_mean"] > 0.05).mean())
    restless_component = np.clip(restless_rate / 0.25, 0.0, 1.0) * 35.0
    frag_component = np.clip(awakenings / 6.0, 0.0, 1.0) * 20.0
    stress_score = round(float(hr_elev_component + restless_component + frag_component), 1)

    if stress_score < 35:
        stress_level, emotional_state = "Low", "Calm"
    elif stress_score < 65:
        stress_level, emotional_state = "Medium", "Restful"
    else:
        stress_level, emotional_state = "High", "Restless"

    # 5. Model 2 (UCDB) Apnea Analysis + Clinical ODI Desaturation Events
    ml_flags = (apnea_probs >= apnea_threshold).astype(int)
    spo2_base = df["spo2_mean"].rolling(21, center=True, min_periods=1).quantile(0.90)
    desat_flags = (((spo2_base - df["spo2_min"]) >= 3.0) | (df["spo2_min"] < 90.0)).astype(int)

    # Combine ML-detected apnea epochs with clinical >=3% SpO2 desaturation dips during sleep
    sleep_mask = (final_stage > 0).astype(int)
    combined_flags = ((ml_flags == 1) | (desat_flags == 1)) & (sleep_mask == 1)

    apnea_sleep_epochs = int(np.sum(combined_flags))
    apnea_events = _count_clusters(combined_flags.to_numpy())
    sleep_hours = max(total_sleep_min / 60.0, 0.25)
    estimated_ahi = round(apnea_events / sleep_hours, 1)

    spo2_under_90_epochs = int(np.sum(df["spo2_min"] < 90.0))
    total_snores = int(df["snore_count"].sum())

    if estimated_ahi >= 15.0 or (apnea_sleep_epochs >= 12 and spo2_under_90_epochs >= 6):
        apnea_risk = "HIGH"
    elif estimated_ahi >= 5.0 or apnea_sleep_epochs >= 4 or (spo2_under_90_epochs >= 2 and total_snores >= 5):
        apnea_risk = "MEDIUM"
    else:
        apnea_risk = "LOW"

    alerts = []

    if apnea_risk in ("MEDIUM", "HIGH"):
        alerts.append({
            "alertType": "SLEEP_APNEA_RISK",
            "riskLevel": apnea_risk,
            "title": "Sleep-Apnea Risk Indicator",
            "message": (
                f"Detected {apnea_events} potential breathing/oxygen dip episode(s) "
                f"(est. {estimated_ahi}/hr, min SpO2 {min_spo2}%). "
                "Awareness indicator only; consult a clinician if persistent."
            ),
        })

    if sleep_onset_min >= 30.0 or (time_in_bed_min >= 60.0 and sleep_efficiency < 80.0):
        insomnia_risk = "HIGH" if sleep_efficiency < 70.0 else "MEDIUM"
        alerts.append({
            "alertType": "INSOMNIA_INDICATOR",
            "riskLevel": insomnia_risk,
            "title": "Potential Insomnia Symptoms",
            "message": (
                f"Sleep onset took {sleep_onset_min} min with {sleep_efficiency}% sleep efficiency. "
                "Difficulty falling or staying asleep was detected."
            ),
        })

    if restless_rate >= 0.18 or awakenings >= 5:
        restless_risk = "HIGH" if (restless_rate >= 0.30 or awakenings >= 8) else "MEDIUM"
        alerts.append({
            "alertType": "RESTLESS_SLEEP",
            "riskLevel": restless_risk,
            "title": "Restless Sleep Pattern",
            "message": (
                f"Elevated body movement ({round(restless_rate * 100, 1)}% of night) "
                f"and {awakenings} awakenings were detected."
            ),
        })

    if stress_level == "High":
        alerts.append({
            "alertType": "HIGH_STRESS",
            "riskLevel": "MEDIUM",
            "title": "Elevated Nighttime Stress (Estimated)",
            "message": (
                f"Average heart rate ({avg_hr} bpm) and restlessness indicate elevated "
                "autonomic activity during sleep."
            ),
        })

    # 6. Personalized Recommendations (Module M06 Rule Engine)
    recommendations = []

    if total_sleep_min < 420.0:
        recommendations.append({
            "category": "Sleep",
            "title": "Aim for 7–8 Hours of Sleep",
            "message": (
                f"You slept {round(total_sleep_min / 60.0, 1)} hours. "
                "Try moving bedtime 30 minutes earlier to support full recovery."
            ),
        })

    if sleep_efficiency < 85.0:
        recommendations.append({
            "category": "Lifestyle",
            "title": "Strengthen Your Bedtime Wind-Down",
            "message": (
                "Avoid screens, caffeine, and heavy meals 2–3 hours before bed "
                "to reduce time spent awake in bed."
            ),
        })

    avg_room_temp = df["room_temp"].dropna().mean() if df["room_temp"].notna().any() else None
    avg_noise = df["noise_db"].dropna().mean() if df["noise_db"].notna().any() else None
    avg_light = df["light_lux"].dropna().mean() if df["light_lux"].notna().any() else None

    if avg_room_temp is not None and avg_room_temp > 24.0:
        recommendations.append({
            "category": "Environment",
            "title": "Cool Down Your Bedroom",
            "message": (
                f"Your room averaged {round(float(avg_room_temp), 1)}°C. "
                "A cooler room (18–22°C) supports deeper sleep."
            ),
        })
    elif avg_room_temp is not None and avg_room_temp < 16.0:
        recommendations.append({
            "category": "Environment",
            "title": "Warm Up Your Bedroom Slightly",
            "message": (
                f"Your room averaged {round(float(avg_room_temp), 1)}°C. "
                "Keeping the room between 18–22°C improves comfort."
            ),
        })

    if avg_noise is not None and avg_noise > 40.0:
        recommendations.append({
            "category": "Environment",
            "title": "Reduce Bedroom Noise",
            "message": (
                f"Ambient noise averaged {round(float(avg_noise), 1)} dB. "
                "Consider reducing noise sources or using gentle white noise."
            ),
        })

    if avg_light is not None and avg_light > 15.0:
        recommendations.append({
            "category": "Environment",
            "title": "Keep Your Room Darker",
            "message": (
                f"Light levels averaged {round(float(avg_light), 1)} lux. "
                "Dimming lights or using blackout curtains protects melatonin release."
            ),
        })

    if stress_level in ("Medium", "High"):
        recommendations.append({
            "category": "Health Awareness",
            "title": "Practice Pre-Sleep Relaxation",
            "message": (
                "Try 5 minutes of slow breathing (4-7-8 technique) before bed "
                "to lower your resting heart rate."
            ),
        })

    if not recommendations:
        recommendations.append({
            "category": "Sleep",
            "title": "Keep Up Your Routine",
            "message": (
                "Your sleep duration, efficiency, and bedroom environment were well balanced. "
                "Maintain a consistent sleep and wake schedule."
            ),
        })

    # 7. Pattern Summary Text
    hrs = int(total_sleep_min // 60)
    mins = int(round(total_sleep_min % 60))
    pattern_summary = (
        f"You logged {hrs}h {mins}m of sleep ({sleep_efficiency}% efficiency) "
        f"with {awakenings} awakening(s) and an average heart rate of {avg_hr} bpm. "
        f"Overall sleep quality was rated {quality_label} ({sleep_score}/100)."
    )

    epoch_predictions = [
        {
            "epochIndex": int(df.loc[i, "epochIndex"]),
            "stage": stage_labels[int(final_stage[i])],
            "confidence": round(float(confidences[i]), 3),
            "apneaProbability": round(float(apnea_probs[i]), 3),
        }
        for i in range(n_epochs)
    ]

    return {
        "sessionId": session_id,
        "sleepScore": sleep_score,
        "qualityLabel": quality_label,
        "starRating": star_rating,
        "sleepEfficiency": sleep_efficiency,
        "timeInBedMinutes": time_in_bed_min,
        "totalSleepMinutes": total_sleep_min,
        "awakeMinutes": awake_min,
        "sleepOnsetMinutes": sleep_onset_min,
        "awakenings": awakenings,
        "avgHeartRate": avg_hr,
        "minHeartRate": min_hr,
        "maxHeartRate": max_hr,
        "avgSpo2": avg_spo2,
        "minSpo2": min_spo2,
        "stageMinutes": stage_minutes,
        "stagePercentages": stage_percentages,
        "stressScore": stress_score,
        "stressLevel": stress_level,
        "emotionalState": emotional_state,
        "stressIsEstimated": True,
        "apneaAnalysis": {
            "riskLevel": apnea_risk,
            "estimatedAhi": estimated_ahi,
            "apneaEvents": apnea_events,
            "apneaEpochs": apnea_sleep_epochs,
            "avgProbability": round(float(apnea_probs.mean()), 3),
        },
        "patternSummary": pattern_summary,
        "disclaimer": DISCLAIMER,
        "alerts": alerts,
        "recommendations": recommendations,
        "epochPredictions": epoch_predictions,
    }
