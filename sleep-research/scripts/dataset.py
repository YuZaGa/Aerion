"""Assemble canonical feature matrices for BIDSleep, Walch and Redmi caches."""
import os, sys, json, time, hashlib
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from features import quantize_enmo, build_features, pair_labels_30_to_60

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / 'cache'


def _night_rng(seed, subject, night, j):
    h = hashlib.sha256(f'{seed}|{subject}|{night}|{j}'.encode()).digest()
    return np.random.default_rng(int.from_bytes(h[:8], 'little'))


def assemble_bidsleep(scheme='redmi_quantile', jitter=0.0, copies=1, seed=0,
                      meta_list=None, verbose=True):
    """Return dict with X, y, subject, night, epoch_idx, feature_names, offsets."""
    if meta_list is None:
        meta_list = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
    Xs, ys, subs, nights, epidx = [], [], [], [], []
    names = None
    offsets = []  # (night_key, start_row, end_row, subject, night)
    row = 0
    t0 = time.time()
    for mi, m in enumerate(meta_list):
        subj, night = m['subject'], m['night']
        z = np.load(CACHE / 'bidsleep' / f'{subj}_{night}.npz')
        enmo = z['motion_enmo']
        N = int(m['n_epochs30']) // 2
        y = pair_labels_30_to_60(z['label30_class'])
        for c in range(copies):
            jit = 0.0 if c == 0 else jitter
            rng = _night_rng(seed, subj, night, c) if jit > 0 else None
            bucket = quantize_enmo(enmo, scheme, jitter=jit, rng=rng)
            X, names = build_features(bucket, z['hr_t'], z['hr_v'], N)
            Xs.append(X); ys.append(y)
            subs.extend([subj] * N)
            nights.extend([f'{subj}_{night}'] + [''] * (N - 1))
            epidx.append(np.arange(N, dtype=np.int16))
            offsets.append((f'{subj}_{night}' + (f'_j{c}' if copies > 1 else ''), row, row + N, subj, night))
            row += N
        if verbose and (mi + 1) % 25 == 0:
            print(f'  bidsleep {mi+1}/{len(meta_list)} nights, rows={row}, {time.time()-t0:.1f}s', flush=True)
    X = np.concatenate(Xs, axis=0).astype(np.float32)
    y = np.concatenate(ys, axis=0).astype(np.int8)
    epoch_idx = np.concatenate(epidx, axis=0).astype(np.int16)
    night_ids = []
    for k, s, e, subj, night in offsets:
        night_ids.extend([k + '_'] * 0)  # placeholder
    # Build night id array directly with repeat for speed
    night_arr = np.empty(len(y), dtype=object)
    for k, s, e, subj, night in offsets:
        night_arr[s:e] = k
    return {
        'X': X, 'y': y, 'subject': np.array(subs, dtype=object),
        'night': night_arr, 'epoch_idx': epoch_idx,
        'feature_names': names, 'offsets': offsets, 'dataset': 'bidsleep',
        'scheme': scheme, 'jitter': jitter, 'copies': copies, 'seed': seed,
    }


def assemble_walch(scheme='redmi_quantile', jitter=0.0, seed=0, verbose=True):
    meta_list = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
    Xs, ys, subs, epidx = [], [], [], []
    names = None
    offsets = []
    row = 0
    t0 = time.time()
    for mi, m in enumerate(meta_list):
        subj = m['subject']
        z = np.load(CACHE / 'walch' / f'{subj}.npz')
        enmo = z['motion_enmo']
        N = int(m['n_epochs30']) // 2
        rng = _night_rng(seed, subj, '1', 0) if jitter > 0 else None
        bucket = quantize_enmo(enmo, scheme, jitter=jitter, rng=rng)
        X, names = build_features(bucket, z['hr_t'], z['hr_v'], N)
        y = pair_labels_30_to_60(z['label30_class'])
        Xs.append(X); ys.append(y)
        subs.extend([subj] * N)
        epidx.append(np.arange(N, dtype=np.int16))
        offsets.append((subj, row, row + N, subj, '1'))
        row += N
        if verbose and (mi + 1) % 10 == 365:
            pass
    X = np.concatenate(Xs, axis=0).astype(np.float32)
    y = np.concatenate(ys, axis=0).astype(np.int8)
    epoch_idx = np.concatenate(epidx, axis=0).astype(np.int16)
    night_arr = np.empty(len(y), dtype=object)
    for k, s, e, subj, night in offsets:
        night_arr[s:e] = k
    return {
        'X': X, 'y': y, 'subject': np.array(subs, dtype=object),
        'night': night_arr, 'epoch_idx': epoch_idx,
        'feature_names': names, 'offsets': offsets, 'dataset': 'walch',
        'scheme': scheme, 'jitter': jitter, 'copies': 1, 'seed': seed,
    }


def assemble_redmi(verbose=True):
    meta_list = json.load(open(ROOT / 'reports' / 'redmi_cache_meta.json'))
    Xs, subs, names, offsets = [], [], None, []
    row = 0
    for mi, m in enumerate(meta_list):
        name = m['name']
        z = np.load(CACHE / 'redmi' / f'{name}.npz')
        bucket = z['motion_bucket']
        N = int(m['window_min'])
        # truncate/pad to integer 60 s epochs (window_min is already integer)
        if len(bucket) < N * 60:
            bucket = np.r_[bucket, np.full(N * 60 - len(bucket), -1, dtype=np.int8)]
        X, names = build_features(bucket, z['hr_t'], z['hr_v'], N)
        Xs.append(X)
        subs.extend([name] * N)
        offsets.append((name, row, row + N, name, '1'))
        row += N
    X = np.concatenate(Xs, axis=0).astype(np.float32)
    night_arr = np.empty(len(X), dtype=object)
    for k, s, e, name, night in offsets:
        night_arr[s:e] = k
    return {
        'X': X, 'y': None, 'subject': np.array(subs, dtype=object),
        'night': night_arr, 'epoch_idx': np.concatenate([np.arange(e - s, dtype=np.int16) for _, s, e, _, _ in offsets]),
        'feature_names': names, 'offsets': offsets, 'dataset': 'redmi',
        'scheme': 'redmi_raw_mapping', 'jitter': 0.0, 'copies': 1, 'seed': 0,
    }


if __name__ == '__main__':
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument('dataset', choices=['bidsleep', 'walch', 'redmi'])
    ap.add_argument('--scheme', default='redmi_quantile')
    args = ap.parse_args()
    if args.dataset == 'bidsleep':
        d = assemble_bidsleep(args.scheme)
    elif args.dataset == 'walch':
        d = assemble_walch(args.scheme)
    else:
        d = assemble_redmi()
    print(args.dataset, d['X'].shape, 'labels', None if d['y'] is None else dict(zip(*np.unique(d['y'], return_counts=True))))
    print('unique subjects', len(set(d['subject'])))
