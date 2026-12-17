"""Build compact 1 Hz / sparse-HR / label caches from the BIDSleep 1.0.1 zip.

Reads the official zip archive directly (no 30 GB extraction needed), verifies each
member against the official SHA256SUMS.txt manifest, aligns Unix timestamps to
recStart (stored as US Eastern local time), and saves one small npz per night.

Labels: expert_label (expert-reviewed Dreem 2 EEG-derived labels) is the primary
target; raw codes 0 Wake, 1 N1, 2 N2, 3 N3, 4 REM, 5 Unknown.  Mapped to 4 classes
0 Wake, 1 Light (N1/N2), 2 Deep (N3), 3 REM; Unknown -> -1.
"""
import os, sys, json, io, zipfile, hashlib, time, re, argparse
from pathlib import Path
from datetime import datetime
from zoneinfo import ZoneInfo
import numpy as np
import pandas as pd
import scipy.io
from concurrent.futures import ThreadPoolExecutor, as_completed

ROOT = Path(__file__).resolve().parents[1]
ZIP_PATH = ROOT / 'data' / 'raw' / 'bidsleep' / 'bidsleep-dataset-1.0.1.zip'
CACHE = ROOT / 'cache' / 'bidsleep'
CACHE.mkdir(parents=True, exist_ok=True)
META_DIR = CACHE / 'meta'
META_DIR.mkdir(parents=True, exist_ok=True)
EXPECTED_ZIP_SHA256 = '861bdbf0b33a1e0266e5178d30535f24c6177e304c7cdb811f3b3a66ddb37174'
MAP = np.full(6, -1, dtype=np.int8)
MAP[0] = 0; MAP[1] = 1; MAP[2] = 1; MAP[3] = 2; MAP[4] = 3


def list_nights(zf):
    names = zf.namelist()
    nights = {}
    for nm in names:
        m = re.search(r'(Bidslab\d+)/(\d+)/(motion\.csv|hr\.csv|labels\.mat)$', nm)
        if m:
            key = (m.group(1), m.group(2))
            nights.setdefault(key, {})[m.group(3)] = nm
    return sorted(nights.items())


def load_manifest(zf):
    # locate SHA256SUMS.txt
    candidates = [n for n in zf.namelist() if n.endswith('SHA256SUMS.txt')]
    if not candidates:
        return {}
    txt = zf.read(candidates[0]).decode('utf-8', 'replace')
    manifest = {}
    for line in txt.splitlines():
        parts = line.strip().split()
        if len(parts) == 2 and re.fullmatch(r'[0-9a-fA-F]{64}', parts[0]):
            path = parts[1].lstrip('*').replace('\\', '/')
            m = re.search(r'(Bidslab\d+/\d+/[^/]+)$', path)
            key = m.group(1) if m else path
            manifest[key] = parts[0].lower()
    return manifest


def process_night(args):
    zip_path, subject, night, files, manifest = args
    out_path = CACHE / f'{subject}_{night}.npz'
    meta_path = META_DIR / f'{subject}_{night}.json'
    if out_path.exists() and meta_path.exists():
        try:
            meta = json.load(open(meta_path))
            if meta.get('verified_sha256') and meta.get('n_epochs30', 0) > 0:
                return meta, True
        except Exception:
            pass
    # read members and verify sha
    raw = {}
    zf = zipfile.ZipFile(zip_path)
    try:
        for fname, member in files.items():
            data = zf.read(member)
            key = f'{subject}/{night}/{fname}'
            sha = hashlib.sha256(data).hexdigest()
            exp = manifest.get(key)
            if exp is None:
                raise RuntimeError(f'Manifest entry missing for {key}')
            if sha != exp:
                raise RuntimeError(f'SHA256 mismatch for {key}: {sha} != {exp}')
            raw[fname] = data
    finally:
        zf.close()

    # labels
    mat = scipy.io.loadmat(io.BytesIO(raw['labels.mat']))
    rec_str = str(mat['recStart'][0])
    dt = datetime.strptime(rec_str, '%Y-%m-%d %H:%M:%S').replace(tzinfo=ZoneInfo('America/New_York'))
    rec_start = dt.timestamp()
    exp_raw = np.asarray(mat['expert_label']).ravel().astype(np.int8)
    dreem_raw = np.asarray(mat['dreem_label']).ravel().astype(np.int8)
    n30 = len(exp_raw)
    n_sec = n30 * 30
    cls30 = np.where((exp_raw >= 0) & (exp_raw <= 5), MAP[np.clip(exp_raw, 0, 5)], -1).astype(np.int8)
    cls30[exp_raw == 5] = -1

    # HR: absolute Unix timestamps need float64 (float32 loses ~128 s precision at 1.6e9)
    hr = pd.read_csv(io.BytesIO(raw['hr.csv']), sep=',', header=None, names=['t', 'hr'],
                     dtype={'t': np.float64, 'hr': np.float32})
    ht = (hr['t'].to_numpy() - rec_start)
    hv = hr['hr'].to_numpy()
    okh = (ht >= 0) & (ht < n_sec) & (hv > 20) & (hv < 250)
    ht = ht[okh].astype(np.float32); hv = hv[okh].astype(np.float32)
    order = np.argsort(ht)
    ht = ht[order]; hv = hv[order]

    # Motion: read header first so Timestamp is float64 and x/y/z stay float32
    hdr = pd.read_csv(io.BytesIO(raw['motion.csv']), nrows=0)
    colmap = {str(c).strip().lower(): c for c in hdr.columns}
    tcol = hdr.columns[0]
    cx = colmap.get('x', hdr.columns[1])
    cy = colmap.get('y', hdr.columns[2])
    cz = colmap.get('z', hdr.columns[3])
    mot = pd.read_csv(io.BytesIO(raw['motion.csv']),
                      dtype={tcol: np.float64, cx: np.float32, cy: np.float32, cz: np.float32})
    t = mot[tcol].to_numpy() - rec_start
    x = mot[cx].to_numpy(); y = mot[cy].to_numpy(); z = mot[cz].to_numpy()
    mag = np.sqrt(x * x + y * y + z * z)
    enmo = np.maximum(0.0, mag - 1.0)
    sec = np.floor(t).astype(np.int64)
    ok = (sec >= 0) & (sec < n_sec)
    sec = sec[ok]; enmo = enmo[ok]
    sums = np.bincount(sec, weights=enmo, minlength=n_sec).astype(np.float64)
    cnts = np.bincount(sec, minlength=n_sec).astype(np.int32)
    enmo_1hz = np.full(n_sec, np.nan, dtype=np.float32)
    has = cnts > 0
    enmo_1hz[has] = (sums[has] / cnts[has]).astype(np.float32)
    dt_raw = np.diff(t[:min(len(t), 5000)])
    pos_dt = dt_raw[dt_raw > 0]
    sample_hz = float(1.0 / np.median(pos_dt)) if len(pos_dt) else float('nan')

    np.savez_compressed(out_path,
                        motion_enmo=enmo_1hz, motion_cnt=cnts,
                        hr_t=ht, hr_v=hv,
                        label30_raw_expert=exp_raw, label30_dreem_raw=dreem_raw,
                        label30_class=cls30,
                        rec_start_unix=np.float64(rec_start))
    meta = {
        'dataset': 'bidsleep', 'subject': subject, 'night': night,
        'zip_members': files,
        'rec_start_local': rec_str, 'rec_start_unix': rec_start,
        'n_epochs30': int(n30), 'n_sec': int(n_sec),
        'label_field': 'expert_label',
        'label_counts_raw': {str(int(k)): int((exp_raw == k).sum()) for k in np.unique(exp_raw)},
        'label_counts_class': {str(int(k)): int((cls30 == k).sum()) for k in np.unique(cls30)},
        'dreem_expert_agreement': (round(float((exp_raw == dreem_raw[:len(exp_raw)]).mean()), 4)
                                    if len(exp_raw) == len(dreem_raw) else None),
        'dreem_label_length_mismatch': (len(dreem_raw) != len(exp_raw)),
        'motion_samples': int(len(mot)), 'motion_sample_hz': round(sample_hz, 2),
        'motion_t_min_rel': round(float(t.min()), 3) if len(t) else None,
        'motion_t_max_rel': round(float(t.max()), 3) if len(t) else None,
        'motion_missing_sec': int((~has).sum()),
        'hr_samples': int(len(ht)),
        'hr_t_min_rel': round(float(ht.min()), 3) if len(ht) else None,
        'hr_t_max_rel': round(float(ht.max()), 3) if len(ht) else None,
        'hr_mean': round(float(hv.mean()), 2) if len(hv) else None,
        'verified_sha256': True,
        'source_file_sha256': {k: hashlib.sha256(v).hexdigest() for k, v in raw.items()},
    }
    json.dump(meta, open(meta_path, 'w'), indent=2)
    return meta, False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--workers', type=int, default=4)
    ap.add_argument('--limit', type=int, default=0)
    args = ap.parse_args()
    print('opening', ZIP_PATH, 'size', ZIP_PATH.stat().st_size, flush=True)
    zf = zipfile.ZipFile(ZIP_PATH)
    nights = list_nights(zf)
    manifest = load_manifest(zf)
    zf.close()
    print('nights', len(nights), 'manifest entries', len(manifest), flush=True)
    tasks = [(str(ZIP_PATH), s, n, files, manifest) for (s, n), files in nights]
    if args.limit:
        tasks = tasks[:args.limit]
    metas = []
    t0 = time.time()
    if args.workers <= 1:
        for i, t in enumerate(tasks):
            m, skipped = process_night(t)
            metas.append(m)
            print(f"[{i+1}/{len(tasks)}] {m['subject']}/{m['night']} {'skip' if skipped else 'ok'} "
                  f"n30={m['n_epochs30']} hz={m['motion_sample_hz']} miss={m['motion_missing_sec']}s "
                  f"HR={m['hr_samples']} {time.time()-t0:.0f}s", flush=True)
    else:
        with ThreadPoolExecutor(args.workers) as ex:
            futs = {ex.submit(process_night, t): t for t in tasks}
            for i, fut in enumerate(as_completed(futs)):
                t = futs[fut]
                try:
                    m, skipped = fut.result()
                    metas.append(m)
                    print(f"[{i+1}/{len(tasks)}] {m['subject']}/{m['night']} {'skip' if skipped else 'ok'} "
                          f"n30={m['n_epochs30']} hz={m['motion_sample_hz']} miss={m['motion_missing_sec']}s "
                          f"HR={m['hr_samples']} {time.time()-t0:.0f}s", flush=True)
                except Exception as e:
                    print(f"ERROR {t[1]}/{t[2]}: {e}", flush=True)
                    raise
    metas.sort(key=lambda m: (int(m['subject'].replace('Bidslab', '')), int(m['night'])))
    json.dump(metas, open(ROOT / 'reports' / 'bidsleep_cache_meta.json', 'w'), indent=2)
    print('DONE', len(metas), 'nights in', round(time.time() - t0, 1), 's', flush=True)


if __name__ == '__main__':
    main()
