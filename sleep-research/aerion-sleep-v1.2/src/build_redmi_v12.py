"""Build isolated Redmi cache metadata and Dec 18 cache inside v1.2.

Reads the shared v1 Redmi cache metadata read-only, reuses already-copied npz caches
inside v1.2/cache/redmi, and parses the Dec 18 raw archive file pulled from the
tablet sleep archive into v1.2/data/redmi/raw (never writes outside v1.2).
"""
import json, sys
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
from redmi import parse_redmi

RAW_TO_CANON = np.array([2, 1, 0, 3], dtype=np.int8)
CACHE = EXP / 'cache' / 'redmi'
RAW = EXP / 'data' / 'redmi' / 'raw'
RES = EXP / 'reports'


def build_one(name, path):
    r = parse_redmi(path)
    rsec = r['motion_sec_start']; wsec = r['wake_sec']
    n = len(r['motion'])
    raw_m = r['motion'].copy()
    canon = np.full(n, -1, dtype=np.int8)
    ok = raw_m >= 0
    canon[ok] = RAW_TO_CANON[raw_m[ok]]
    ht = (r['hr_ts'] - rsec).astype(np.float32)
    hv = r['hr_vals'].astype(np.float32)
    okh = (ht >= 0) & (ht < n) & (hv > 20) & (hv < 250)
    np.savez_compressed(CACHE / f'{name}.npz',
                        motion_raw_1hz=raw_m, motion_bucket=canon,
                        hr_t=ht[okh], hr_v=hv[okh],
                        bed_sec=np.int64(rsec), wake_sec=np.int64(wsec))
    return {
        'name': name, 'source': path.name,
        'bed_local': str(r['motion_bed_local']), 'wake_local': str(r['wake_local']),
        'window_min': r['window_min'], 'n_sec': int(n),
        'motion_missing_sec': int((raw_m < 0).sum()),
        'hr_samples': int(okh.sum()),
        'raw_bucket_counts': {str(int(k)): int((raw_m == k).sum()) for k in np.unique(raw_m)},
        'bed_sec': int(rsec), 'wake_sec': int(wsec),
    }


def main():
    shared_meta = json.load(open(ROOT / 'reports' / 'redmi_cache_meta.json'))
    metas = list(shared_meta)
    names = {m['name'] for m in metas}
    for p in sorted(RAW.glob('*.bin')):
        name = p.stem
        if name not in names:
            m = build_one(name, p)
            metas.append(m)
            names.add(name)
            print('parsed new Redmi recording', name, m['window_min'], 'min', m['hr_samples'], 'HR')
        elif not (CACHE / f'{name}.npz').exists():
            m = build_one(name, p)
            print('rebuilt cache', name)
    # ensure all shared npz exist in v1.2 cache
    for m in metas:
        if not (CACHE / f"{m['name']}.npz").exists():
            local_raw = RAW / m['source']
            if local_raw.exists():
                build_one(m['name'], local_raw)
            else:
                raise FileNotFoundError(f"missing cache for {m['name']}")
    json.dump(metas, open(RES / 'redmi_cache_meta.json', 'w'), indent=2)
    print('wrote', RES / 'redmi_cache_meta.json', [m['name'] for m in metas])


if __name__ == '__main__':
    main()
