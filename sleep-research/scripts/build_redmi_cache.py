"""Extract compact caches from local Redmi Watch 2 Lite raw sleep files (sanity check only)."""
import os, sys, json, shutil
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from redmi import parse_redmi

ROOT = Path(__file__).resolve().parents[1]
RAW = ROOT / 'data' / 'redmi' / 'raw'
CACHE = ROOT / 'cache' / 'redmi'
CACHE.mkdir(parents=True, exist_ok=True)

# Raw bucket semantics audit: 2 is still (~97% of seconds, longest runs), 1 = brief
# low-motion blips (mean run ~1.3 s), 0 = longer motion bursts (mean run ~3-5 s),
# 3 unobserved. Map raw -> canonical {0 still, 1 low, 2 medium, 3 high}.
RAW_TO_CANON = np.array([2, 1, 0, 3], dtype=np.int8)

FILES = {
    'redmi_dec14_night': 'redmi_dec14_night.bin',
    'redmi_dec15_night': 'redmi_dec15_night.bin',
    'redmi_dec17_night': 'redmi_dec17_night_snapshot.bin',
    'redmi_dec17_nap_sync': 'redmi_dec17_nap.bin',
    'redmi_dec17_nap_tablet': 'tablet_1797483720_22_t0_s8_d0_v2.bin',
}

if __name__ == '__main__':
    metas = []
    for name, fn in FILES.items():
        p = RAW / fn
        r = parse_redmi(p)
        rsec = r['motion_sec_start']; wsec = r['wake_sec']
        n = len(r['motion'])
        n30 = r['window_min'] * 2
        # canonical bucket 1 Hz
        raw_m = r['motion'].copy()
        canon = np.full(n, -1, dtype=np.int8)
        ok = raw_m >= 0
        canon[ok] = RAW_TO_CANON[raw_m[ok]]
        # HR offsets relative to bed start, clipped to window, valid range
        ht = (r['hr_ts'] - rsec).astype(np.float32)
        hv = r['hr_vals'].astype(np.float32)
        okh = (ht >= 0) & (ht < n) & (hv > 20) & (hv < 250)
        np.savez_compressed(CACHE / f'{name}.npz',
                            motion_raw_1hz=raw_m, motion_bucket=canon,
                            hr_t=ht[okh], hr_v=hv[okh],
                            bed_sec=np.int64(rsec), wake_sec=np.int64(wsec))
        metas.append({
            'name': name, 'source': fn, 'bed_local': str(r['motion_bed_local']),
            'wake_local': str(r['wake_local']), 'window_min': r['window_min'],
            'n_sec': int(n), 'motion_missing_sec': int((raw_m < 0).sum()),
            'hr_samples': int(okh.sum()),
            'raw_bucket_counts': {str(int(k)): int((raw_m == k).sum()) for k in np.unique(raw_m)},
            'bed_sec': int(rsec), 'wake_sec': int(wsec),
        })
        print(name, metas[-1]['window_min'], 'm HR', int(okh.sum()), flush=True)
    json.dump(metas, open(ROOT / 'reports' / 'redmi_cache_meta.json', 'w'), indent=2)
