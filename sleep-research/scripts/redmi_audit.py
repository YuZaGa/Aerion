"""Redmi motion/HR signal audit for all local raw sleep files (milestone 2)."""
import sys, json, glob, os, collections
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from redmi import parse_redmi

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / 'data' / 'redmi' / 'raw'
OUT = ROOT / 'reports' / 'redmi_audit.json'

def summarize(p):
    r = parse_redmi(p)
    m = r['motion']
    valid = m[m >= 0]
    n = len(m)
    counts = {int(k): int((valid == k).sum()) for k in range(4)}
    frac = {k: round(v / max(1, len(valid)), 4) for k, v in counts.items()}
    # run lengths of raw values
    runs = {}
    if len(valid) > 0:
        change = np.flatnonzero(np.diff(valid) != 0) + 1
        starts = np.r_[0, change]
        ends = np.r_[change, len(valid)]
        lens = ends - starts
        for val in range(4):
            sel = valid[starts] == val
            if sel.any():
                L = lens[sel]
                runs[str(val)] = {
                    'count': int(len(L)),
                    'mean': round(float(L.mean()), 2),
                    'median': float(np.median(L)),
                    'p95': float(np.percentile(L, 95)),
                    'max': int(L.max()),
                }
    # transitions
    trans = {}
    if len(valid) > 1:
        a = valid[:-1]; b = valid[1:]
        for i in range(4):
            for j in range(4):
                c = int(((a == i) & (b == j)).sum())
                if c: trans[f'{i}->{j}'] = c
    # HR
    mask = (r['hr_ts'] >= r['bed_sec']) & (r['hr_ts'] < r['wake_sec'])
    hrv = r['hr_vals'][mask]
    hr_valid = hrv[(hrv > 20) & (hrv < 220)]
    # per 30s and 60s epoch counts of motion samples & HR samples
    ep30 = []
    for e in range(r['window_min'] * 2):
        s = e * 30; t = min(n, s + 30)
        seg = m[s:t] if s < n else np.array([], dtype=np.int8)
        good = seg[seg >= 0]
        ep30.append((int(len(good)), int((seg != 2).sum()) if len(good) else 0,
                     int((r['hr_ts'] >= r['bed_sec'] + s) & (r['hr_ts'] < r['bed_sec'] + t)).__int__() if False else int(np.sum((r['hr_ts'] >= r['bed_sec'] + s) & (r['hr_ts'] < r['bed_sec'] + t)))))
    motion_epoch_valid = sum(1 for a, _, _ in ep30 if a > 0)
    motion_epoch_full = sum(1 for a, _, _ in ep30 if a == 30)
    hr_epoch_present = sum(1 for _, _, c in ep30 if c > 0)
    # contiguous missing motion runs (seconds)
    miss = m < 0
    miss_runs = []
    if miss.any():
        d = np.diff(np.r_[0, miss.astype(int), 0])
        st = np.flatnonzero(d == 1); en = np.flatnonzero(d == -1)
        miss_runs = (en - st).tolist()
    # motion activity (non-still raw bucket 2) per minute vs HR
    return {
        'file': os.path.basename(p),
        'size_bytes': r['size'],
        'bed_local': str(r['motion_bed_local']),
        'wake_local': str(r['wake_local']),
        'window_min': r['window_min'],
        'is_awake_flag': r['is_awake_flag'],
        'packet_types': r['packet_types'],
        'motion_unique': r['motion_raw_unique'],
        'motion_valid_sec': int(len(valid)),
        'motion_missing_sec': int((m < 0).sum()),
        'motion_valid_frac': round(len(valid) / max(1, n), 4),
        'motion_missing_runs_sec': {
            'n': len(miss_runs), 'median': float(np.median(miss_runs)) if miss_runs else 0,
            'max': int(max(miss_runs)) if miss_runs else 0,
        },
        'bucket_counts': counts,
        'bucket_frac': frac,
        'runs': runs,
        'transitions': trans,
        'hr_count': r['hr_count'],
        'hr_unit_sec': r['hr_unit_sec'],
        'hr_in_window': int(len(hr_valid)),
        'hr_first_last': [int(r['hr_ts'].min()), int(r['hr_ts'].max())],
        'hr_stats': {
            'mean': round(float(hr_valid.mean()), 2) if len(hr_valid) else None,
            'min': float(hr_valid.min()) if len(hr_valid) else None,
            'max': float(hr_valid.max()) if len(hr_valid) else None,
            'missing_frac': round(1 - len(hr_valid) / max(1, r['window_min']), 4),
        },
        'epochs_30s': {
            'total': len(ep30),
            'motion_any': motion_epoch_valid,
            'motion_full': motion_epoch_full,
            'hr_present': hr_epoch_present,
            'hr_present_frac': round(hr_epoch_present / max(1, len(ep30)), 4),
        },
        'rr_events': len(r['rr_events']),
    }

if __name__ == '__main__':
    files = sorted(RAW.glob('*.bin'))
    rows = [summarize(p) for p in files]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    json.dump(rows, open(OUT, 'w'), indent=2)
    for r in rows:
        print(f"{r['file']}: {r['bed_local']} -> {r['wake_local']} ({r['window_min']}m), "
              f"motion valid {r['motion_valid_frac']:.3f}, buckets {r['bucket_frac']}, "
              f"HR n={r['hr_in_window']} mean={r['hr_stats']['mean']} miss={r['hr_stats']['missing_frac']}, "
              f"30s HR epochs {r['epochs_30s']['hr_present']}/{r['epochs_30s']['total']}, "
              f"RR={r['rr_events']}, types={r['packet_types']}")
    print('wrote', OUT)
