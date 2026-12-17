"""Measure frozen v1 artifacts' asset sizes / pure-Python/JSON and LightGBM inference timing (read-only)."""
import os, sys, json, time
from pathlib import Path
import numpy as np
import joblib
import math

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
RES = EXP / 'reports'


def main():
    # v1 official exported JSON / Kotlin sizes (read-only)
    v1_json = ROOT / 'models' / 'sleep_model_v1.json'
    v1_kt = ROOT / 'models' / 'SleepModelV1.kt'
    info = {
        'v1_json_asset_bytes': v1_json.stat().st_size if v1_json.exists() else None,
        'v1_kotlin_source_bytes': v1_kt.stat().st_size if v1_kt.exists() else None,
    }
    X = np.load(EXP / 'cache' / 'features' / 'walch_fixed_enmo.npy')[:300].astype(np.float32)
    model = joblib.load(ROOT / 'models' / 'final_lgbm.joblib')
    t = time.time(); model.predict_proba(X); lgb_ms = (time.time() - t) * 1000 / len(X)
    info['v1_lightgbm_python_ms_per_epoch'] = round(lgb_ms, 4)
    # v1 JSON pure-Python traversal timing (same reference traversal as export verification)
    if v1_json.exists():
        d = json.load(open(v1_json, encoding='utf-8'))
        n = d['nodes']; offs = d['tree_offsets']; tcls = d['tree_classes']
        feat = n['feature']; thr = n['threshold']; lef = n['left']; rig = n['right']
        dl = n['default_left']; val = n['value']
        def one(row):
            raw = [0.0] * 4
            for t in range(len(offs) - 1):
                node = offs[t]
                while feat[node] >= 0:
                    v = row[feat[node]]
                    go = bool(dl[node]) if math.isnan(float(v)) else float(v) <= thr[node]
                    node = lef[node] if go else rig[node]
                raw[tcls[t]] += val[node]
            m = max(raw); ex = [math.exp(r - m) for r in raw]; s = sum(ex)
            return [e / s for e in ex]
        t = time.time()
        for r in X[:50]: one(r)
        info['v1_json_pure_python_ms_per_epoch'] = round((time.time() - t) * 1000 / 50, 4)
    json.dump(info, open(RES / 'v1_perf.json', 'w'), indent=2)
    print(info)


if __name__ == '__main__':
    main()
