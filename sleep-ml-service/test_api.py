import json
import math
import random
import urllib.request

BASE_URL = "http://127.0.0.1:8000"


def post_json(path: str, payload: dict) -> dict:
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        f"{BASE_URL}{path}",
        data=data,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def make_healthy_night(n_epochs: int = 900) -> dict:
    """7.5-hour healthy night: quick sleep onset, stable SpO2, optimal room."""
    random.seed(42)
    epochs = []
    for i in range(n_epochs):
        awake = i < 16 or i > n_epochs - 14
        cycle = math.sin((i / 180.0) * 2 * math.pi)  # 90-min sleep cycle
        hr_mean = (76.0 if awake else 60.0 + 4.0 * cycle) + random.uniform(-1.5, 1.5)
        act_mean = (0.09 if awake else 0.008) + random.uniform(0.0, 0.005)
        spo2_mean = 97.0 + random.uniform(-0.5, 0.5)
        skin_temp = (32.8 if i < 20 else 33.9) + random.uniform(-0.1, 0.1)

        epochs.append({
            "epochIndex": i,
            "hrMean": round(hr_mean, 2),
            "hrMin": round(hr_mean - 2.0, 2),
            "hrMax": round(hr_mean + 2.5, 2),
            "hrStd": round(random.uniform(0.6, 1.8), 2),
            "spo2Mean": round(spo2_mean, 2),
            "spo2Min": round(spo2_mean - 0.8, 2),
            "spo2Max": round(min(100.0, spo2_mean + 0.4), 2),
            "spo2Std": round(random.uniform(0.1, 0.4), 2),
            "activityMean": round(act_mean, 4),
            "activityStd": round(act_mean * 0.3, 4),
            "activityMax": round(act_mean * 2.0, 4),
            "skinTemp": round(skin_temp, 2),
            "skinTempStd": 0.03,
            "roomTemp": 20.5,
            "humidity": 48.0,
            "noiseDb": 30.0,
            "snoreCount": 0,
            "lightLux": 2.0,
        })
    return {"sessionId": 101, "epochs": epochs}


def make_apnea_disturbed_night(n_epochs: int = 900) -> dict:
    """7.5-hour disturbed night: slow onset, periodic SpO2 drops, snoring, warm/noisy room."""
    random.seed(99)
    epochs = []
    for i in range(n_epochs):
        awake = i < 70 or (300 <= i <= 325) or (600 <= i <= 620) or i > n_epochs - 25
        # Simulate periodic apnea/desaturation episodes every ~25 epochs during sleep
        apnea_ep = (not awake) and (i % 25 in (0, 1))

        hr_mean = (84.0 if awake else 71.0) + (9.0 if apnea_ep else 0.0) + random.uniform(-2.0, 2.0)
        act_mean = (0.14 if awake else (0.07 if i % 10 == 0 else 0.02)) + random.uniform(0.0, 0.01)
        spo2_mean = (88.0 if apnea_ep else 95.0) + random.uniform(-0.8, 0.5)
        spo2_min = (84.5 if apnea_ep else 93.8) + random.uniform(-0.5, 0.5)
        skin_temp = (32.5 if awake else 33.4) + random.uniform(-0.2, 0.2)

        epochs.append({
            "epochIndex": i,
            "hrMean": round(hr_mean, 2),
            "hrMin": round(hr_mean - 4.0, 2),
            "hrMax": round(hr_mean + (11.0 if apnea_ep else 3.5), 2),
            "hrStd": round(random.uniform(3.5, 6.5) if apnea_ep else random.uniform(1.0, 2.5), 2),
            "spo2Mean": round(spo2_mean, 2),
            "spo2Min": round(spo2_min, 2),
            "spo2Max": round(min(100.0, spo2_mean + 2.0), 2),
            "spo2Std": round(random.uniform(1.8, 3.2) if apnea_ep else random.uniform(0.2, 0.6), 2),
            "activityMean": round(act_mean, 4),
            "activityStd": round(act_mean * 0.4, 4),
            "activityMax": round(act_mean * 2.5, 4),
            "skinTemp": round(skin_temp, 2),
            "skinTempStd": 0.05,
            "roomTemp": 27.0,
            "humidity": 65.0,
            "noiseDb": 48.0,
            "snoreCount": 2 if apnea_ep else 0,
            "lightLux": 25.0,
        })
    return {"sessionId": 102, "epochs": epochs}


def print_summary(title: str, res: dict):
    print(f"\n{'=' * 60}\n{title}\n{'=' * 60}")
    print(f"Sleep Score       : {res['sleepScore']}/100 ({res['qualityLabel']}, {res['starRating']}★)")
    print(f"Efficiency        : {res['sleepEfficiency']}% | Sleep: {res['totalSleepMinutes']}m / In Bed: {res['timeInBedMinutes']}m")
    print(f"Onset / Awakenings: {res['sleepOnsetMinutes']}m onset | {res['awakenings']} awakening(s)")
    print(f"Stage Minutes     : {res['stageMinutes']}")
    print(f"Vitals            : Avg HR {res['avgHeartRate']} bpm | Avg SpO2 {res['avgSpo2']}% (Min {res['minSpo2']}%)")
    print(f"Stress (Est.)     : {res['stressScore']} ({res['stressLevel']} / {res['emotionalState']})")
    print(f"Apnea Analysis    : {res['apneaAnalysis']}")
    print(f"Pattern Summary   : {res['patternSummary']}")
    print(f"Alerts ({len(res['alerts'])})        :")
    for a in res["alerts"]:
        print(f"  - [{a['riskLevel']}] {a['alertType']}: {a['message']}")
    print(f"Recommendations ({len(res['recommendations'])}):")
    for r in res["recommendations"]:
        print(f"  - [{r['category']}] {r['title']}: {r['message']}")
    print(f"Sample Epochs     : {res['epochPredictions'][:3]}")


if __name__ == "__main__":
    print("Testing /predict with 2 simulated 7.5-hour nights...")
    res_healthy = post_json("/predict", make_healthy_night())
    print_summary("SCENARIO A: HEALTHY NIGHT (Session 101)", res_healthy)

    res_apnea = post_json("/predict", make_apnea_disturbed_night())
    print_summary("SCENARIO B: APNEA + POOR ROOM NIGHT (Session 102)", res_apnea)
