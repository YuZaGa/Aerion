"""Extract compact 1 Hz / sparse-HR / label caches from Walch SleepAccel (external test set).

Walch files are relative to PSG start (seconds can be negative for HR/motion before label t=0).
Labels: 0 Wake, 1 N1, 2 N2, 3 N3, 4 N4 (legacy R&K deep), 5 REM, -1 unscored.
Mapped to our 4 classes: Wake=0, Light=1 (N1/N2), Deep=2 (N3/N4), REM=3; unscored -> -1.
Motion: ENMO = max(0, |acc| - 1 g), averaged per integer second.
"""
import os, sys, json, glob, re
from pathlib import Path
import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'data' / 'raw' / 'walch' / 'extracted' / 'motion-and-heart-rate-from-a-wrist-worn-wearable-and-labeled-sleep-from-polysomnography-1.0.0'
CACHE = ROOT / 'cache' / 'walch'
CACHE.mkdir(parents=True, exist_ok=True)

MAP = {-1: -1, 0: 0, 1: 1, 2: 1, 3: 2, 4: 2, 5: 3}

def build_subject(subject):
    lab_path = SRC / 'labels' / f'{subject}_labeled_sleep.txt'
    raw_lines = [l.split() for l in open(lab_path) if l.strip()]
    times = np.array([float(x[0]) for x in raw_lines])
    stages = np.array([int(x[1]) for x in raw_lines], dtype=np.int8)
    t0 = times[0]
    # Verify 30 s grid starting at first timestamp (expected 0)
    idx = np.rint((times - t0) / 30.0).astype(int)
    n30 = int(idx.max() + 1)
    assert np.allclose(times - t0, idx * 30.0), f'{subject}: non-grid labels'
    raw30 = np.full(n30, -2, dtype=np.int8)  # -2 = missing label row
    raw30[idx] = stages
    cls30 = np.full(n30, -1, dtype=np.int8)
    for k, v in MAP.items():
        cls30[raw30 == k] = v
    # Map missing rows -> unknown (-1)
    cls30[raw30 == -2] = -1
    n_sec = n30 * 30

    # Motion
    df = pd.read_csv(SRC / 'motion' / f'{subject}_acceleration.txt', sep=' ', header=None,
                     names=['t', 'x', 'y', 'z'], dtype=np.float32)
    t = df['t'].to_numpy()
    x = df['x'].to_numpy(); y = df['y'].to_numpy(); z = df['z'].to_numpy()
    mag = np.sqrt(x * x + y * y + z * z)
    enmo = np.maximum(0.0, mag - 1.0)
    sec = np.floor(t - t0).astype(np.int64)
    ok = (sec >= 0) & (sec < n_sec)
    sec = sec[ok]; enmo = enmo[ok]
    sums = np.bincount(sec, weights=enmo, minlength=n_sec).astype(np.float64)
    cnts = np.bincount(sec, minlength=n_sec).astype(np.int32)
    enmo_1hz = np.full(n_sec, np.nan, dtype=np.float32)
    has = cnts > 0
    enmo_1hz[has] = (sums[has] / cnts[has]).astype(np.float32)
    dt = np.diff(t[:min(len(t), 5000)])
    pos_dt = dt[dt > 0]
    sample_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) else float('nan')

    # HR
    hr = pd.read_csv(SRC / 'heart_rate' / f'{subject}_heartrate.txt', sep=',', header=None,
                     names=['t', 'hr'], dtype=np.float32)
    ht = hr['t'].to_numpy() - t0
    hv = hr['hr'].to_numpy()
    okh = (ht >= 0) & (ht < n_sec) & (hv > 20) & (hv < 250)
    ht = ht[okh]; hv = hv[okh]
    order = np.argsort(ht)
    ht = ht[order]; hv = hv[order]

    meta = {
        'dataset': 'walch', 'subject': str(subject), 'night': '1',
        'n_epochs30': int(n30), 'n_sec': int(n_sec),
        'label_counts_raw': {str(int(k)): int((raw30 == k).sum()) for k in np.unique(raw30)},
        'label_counts_class': {str(int(k)): int((cls30 == k).sum()) for k in np.unique(cls30)},
        'motion_samples': int(len(df)), 'motion_sample_hz': round(sample_hz, 2),
        'motion_missing_sec': int((~has).sum()),
        'hr_samples_in_window': int(len(ht)),
        'hr_mean': round(float(hv.mean()), 2) if len(hv) else None,
        'hr_median': round(float(np.median(hv)), 2) if len(hv) else None,
        't0': float(t0),
    }
    np.savez_compressed(CACHE / f'{subject}.npz',
                        motion_enmo=enmo_1hz, motion_cnt=cnts,
                        hr_t=ht.astype(np.float32), hr_v=hv.astype(np.float32),
                        label30_raw=raw30, label30_class=cls30)
    return meta

if __name__ == '__main__':
    labels = sorted(SRC.glob('labels/*_labeled_sleep.txt'))
    subjects = [re.search(r'(\d+)_labeled', p.name).group(1) for p in labels]
    metas = []
    for s in subjects:
        m = build_subject(s)
        metas.append(m)
        print(f"{s}: n30={m['n_epochs30']} hz={m['motion_sample_hz']} miss_sec={m['motion_missing_sec']} "
              f"HR={m['hr_samples_in_window']} labels={m['label_counts_class']}", flush=True)
    json.dump(metas, open(ROOT / 'reports' / 'walch_cache_meta.json', 'w'), indent=2)
    print('built', len(metas), 'subjects')
