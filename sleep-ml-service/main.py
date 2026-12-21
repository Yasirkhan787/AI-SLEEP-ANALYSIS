import json
from pathlib import Path
from typing import Optional

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
from xgboost import XGBClassifier

from analysis import compute_sleep_report, smooth_probs
from features import build_apnea_features, build_stage_features, clean_epoch_dataframe

BASE_DIR = Path(__file__).resolve().parent
MODELS_DIR = BASE_DIR / "models"

# Load Model 1 (DREAMT: Sleep/Wake + 4-Stage)
with open(MODELS_DIR / "model1_config.json", "r", encoding="utf-8") as f:
    M1_CFG = json.load(f)

model_bin = XGBClassifier()
model_bin.load_model(str(MODELS_DIR / "model_bin_dreamt.json"))

model_4 = XGBClassifier()
model_4.load_model(str(MODELS_DIR / "model_4_dreamt.json"))

STAGE_LABELS = {int(k): v for k, v in M1_CFG["stage_labels"].items()}

# Load Model 2 (UCDB: Sleep-Apnea Risk)
with open(MODELS_DIR / "model2_config.json", "r", encoding="utf-8") as f:
    M2_CFG = json.load(f)

model_apnea = XGBClassifier()
model_apnea.load_model(str(MODELS_DIR / "model_apnea_ucdb.json"))

app = FastAPI(
    title="SleepWise AI/ML Microservice",
    version="2.0.0",
    description="Dual-model (DREAMT + UCDB) sleep staging, apnea risk, and recommendation API.",
)


class EpochReading(BaseModel):
    epochIndex: int
    hrMean: float
    hrMin: Optional[float] = None
    hrMax: Optional[float] = None
    hrStd: Optional[float] = 0.0
    spo2Mean: Optional[float] = 96.0
    spo2Min: Optional[float] = None
    spo2Max: Optional[float] = None
    spo2Std: Optional[float] = 0.0
    activityMean: float = 0.01
    activityStd: Optional[float] = 0.0
    activityMax: Optional[float] = None
    skinTemp: Optional[float] = 33.5
    skinTempStd: Optional[float] = 0.0
    roomTemp: Optional[float] = None
    humidity: Optional[float] = None
    noiseDb: Optional[float] = None
    snoreCount: Optional[int] = 0
    lightLux: Optional[float] = None


class SleepSessionRequest(BaseModel):
    sessionId: int
    epochs: list[EpochReading] = Field(..., min_length=1)


@app.get("/health")
def health():
    return {
        "status": "ok",
        "model1_dataset": M1_CFG["dataset"],
        "model2_dataset": M2_CFG["dataset"],
        "model1_features": len(M1_CFG["feature_cols"]),
        "model2_features": len(M2_CFG["feature_cols"]),
    }


@app.post("/predict")
def predict_sleep(req: SleepSessionRequest):
    if len(req.epochs) < 2:
        raise HTTPException(status_code=400, detail="At least 2 epochs are required for analysis.")

    df = clean_epoch_dataframe([e.model_dump() for e in req.epochs])

    # Model 1: Sleep/Wake + 4-Stage with 7-epoch probability smoothing
    x_stage = build_stage_features(df, M1_CFG["feature_cols"])
    bin_probs = smooth_probs(model_bin.predict_proba(x_stage), M1_CFG["smooth_window"])
    stage_probs = smooth_probs(model_4.predict_proba(x_stage), M1_CFG["smooth_window"])

    # Model 2: Apnea Risk with 3-epoch probability smoothing
    x_apnea = build_apnea_features(df, M2_CFG["feature_cols"])
    apnea_probs = smooth_probs(model_apnea.predict_proba(x_apnea)[:, 1], M2_CFG["smooth_window"])

    return compute_sleep_report(
        session_id=req.sessionId,
        df=df,
        bin_probs=bin_probs,
        stage_probs=stage_probs,
        apnea_probs=apnea_probs,
        stage_labels=STAGE_LABELS,
        apnea_threshold=M2_CFG["threshold"],
    )
