"""Prepare isolated v1.2 feature caches.

v1.2 change: trim leading pre-sleep epochs from every night so t=0 is sleep onset.
For BIDSleep the trim is applied before quantization and feature extraction for every
training night (copies 0 nominal + 1,2 +-20% jitter, seed 123), and before CV labels/folds.
For Walch we build both full-night and trimmed-onset feature matrices for evaluation.

Only reads shared v1/v1.1 caches read-only; writes exclusively inside
sleep-research/aerion-sleep-v1.2/.
"""
import os, sys, json, time, hashlib
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]  # sleep-research
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
from features import quantize_enmo, build_features, pair_labels_30_to_60

SEED = 123
JITTER = 0.2
SCHEMES = ['fixed_enmo', 'redmi_quantile']
FEAT = EXP / 'cache' / 'features'
RES = EXP / 'reports'


def night_rng(seed, subject, night, c):
    h = hashlib.sha256(f'{seed}|{subject}|{night}|{c}'.encode()).digest()
    return np.random.default_rng(int.from_bytes(h[:8], 'little'))


def first_sleep_epoch(y60):
    """First valid non-Wake (sleep) epoch index; leading Wake/unscored trimmed."""
    idx = np.flatnonzero(y60 > 0)
    if len(idx) == 0:
        return len(y60)
    return int(idx[0])


def subject_folds():
    """Subject -> fold assignment from frozen v1 BIDSleep CV OOF (read-only)."""
    v1 = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    sub = v1['subject'].astype(str); fold = v1['fold_id'].astype(np.int8)
    mapping = {}
    for s in sorted(set(sub.tolist())):
        f = sorted(set(fold[sub == s].tolist()))
        assert len(f) == 1, f'subject {s} has multiple folds {f}'
        mapping[s] = int(f[0])
    return mapping


def build_bidsleep(scheme, copy_idx, subj_fold):
    metas = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
    jitter = 0.0 if copy_idx == 0 else JITTER
    Xs, ys, subs, nights, epids, folds = [], [], [], [], [], []
    names = None
    trim_stats = []
    t0 = time.time()
    for i, m in enumerate(metas):
        subj, night = m['subject'], str(m['night'])
        z = np.load(ROOT / 'cache' / 'bidsleep' / f'{subj}_{night}.npz')
        N_full = int(m['n_epochs30']) // 2
        y_full = pair_labels_30_to_60(z['label30_class'])
        k = first_sleep_epoch(y_full)
        N = N_full - k
        # Slice raw 1 Hz motion and shift HR times to new t=0 (sleep onset).
        motion = np.asarray(z['motion_enmo'], dtype=np.float64)[k * 60:N_full * 60]
        hr_t = np.asarray(z['hr_t'], dtype=np.float64) - k * 60.0
        hr_v = np.asarray(z['hr_v'], dtype=np.float64)
        rng = night_rng(SEED, subj, night, copy_idx) if jitter > 0 else None
        bucket = quantize_enmo(motion, scheme, jitter=jitter, rng=rng)
        X, names_i = build_features(bucket, hr_t, hr_v, N)
        y = y_full[k:]
        valid = y >= 0
        Xs.append(X[valid].astype(np.float32))
        ys.append(y[valid].astype(np.int8))
        subs.extend([subj] * int(valid.sum()))
        nights.extend([f'{subj}_{night}'] * int(valid.sum()))
        epids.append(np.flatnonzero(valid).astype(np.int16))
        folds.extend([subj_fold[subj]] * int(valid.sum()))
        if names is None:
            names = names_i
        else:
            assert names == names_i
        if copy_idx == 0:
            trim_stats.append({
                'subject': subj, 'night': night,
                'n_epochs_full': int(N_full),
                'leading_trim_epochs': int(k),
                'leading_trim_minutes': int(k),
                'n_epochs_trimmed': int(N),
                'valid_epochs_before_trim': int((y_full >= 0).sum()),
                'valid_epochs_after_trim': int(valid.sum()),
                'first_trimmed_label': int(y[0]) if len(y) else None,
                'leading_wake_class_minutes': int((y_full[:k] == 0).sum()),
                'leading_unknown_minutes': int((y_full[:k] < 0).sum()),
            })
        if (i + 1) % 50 == 0:
            print(f'  bidsleep {scheme} copy{copy_idx} {i+1}/{len(metas)} {time.time()-t0:.1f}s', flush=True)
    return (np.concatenate(Xs, axis=0), np.concatenate(ys), np.array(subs, dtype=object),
            np.array(nights, dtype=object), np.concatenate(epids), np.array(folds, dtype=np.int8),
            names, trim_stats)


def build_walch(scheme, trimmed=False):
    metas = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
    Xs, ys, subs, nights, epids = [], [], [], [], []
    names = None
    respan = []
    t0 = time.time()
    for m in metas:
        subj = str(m['subject'])
        z = np.load(ROOT / 'cache' / 'walch' / f'{subj}.npz')
        N_full = int(m['n_epochs30']) // 2
        y_full = pair_labels_30_to_60(z['label30_class'])
        if trimmed:
            k = first_sleep_epoch(y_full)
        else:
            k = 0
        N = N_full - k
        motion = np.asarray(z['motion_enmo'], dtype=np.float64)[k * 60:N_full * 60]
        hr_t = np.asarray(z['hr_t'], dtype=np.float64) - k * 60.0
        hr_v = np.asarray(z['hr_v'], dtype=np.float64)
        bucket = quantize_enmo(motion, scheme, jitter=0.0, rng=None)
        X, names_i = build_features(bucket, hr_t, hr_v, N)
        y = y_full[k:]
        valid = y >= 0
        Xs.append(X[valid].astype(np.float32))
        ys.append(y[valid].astype(np.int8))
        subs.extend([subj] * int(valid.sum()))
        nights.extend([subj] * int(valid.sum()))
        epids.append(np.flatnonzero(valid).astype(np.int16))
        if names is None:
            names = names_i
        else:
            assert names == names_i
        if trimmed:
            respan.append({'subject': subj, 'night': subj, 'n_epochs_full': int(N_full),
                           'leading_trim_epochs': int(k), 'n_epochs_trimmed': int(N),
                           'valid_epochs_after_trim': int(valid.sum())})
    tag = 'trimmed_' if trimmed else ''
    print(f'  walch {scheme} {tag}built {len(metas)} nights in {time.time()-t0:.1f}s', flush=True)
    return (np.concatenate(Xs, axis=0), np.concatenate(ys), np.array(subs, dtype=object),
            np.array(nights, dtype=object), np.concatenate(epids), names, respan)


if __name__ == '__main__':
    FEAT.mkdir(parents=True, exist_ok=True)
    subj_fold = subject_folds()
    print('subject folds', len(subj_fold), sorted(set(subj_fold.values())))
    v1 = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    v1_sub = v1['subject'].astype(str); v1_fold = v1['fold_id'].astype(np.int8)
    ref_meta = None
    all_names = None
    trim_stats = None
    for scheme in SCHEMES:
        for c in [0, 1, 2]:
            out_npy = FEAT / f'bidsleep_{scheme}_copy{c}.npy'
            if out_npy.exists():
                print('exists', out_npy.name)
                if c == 0 and trim_stats is None and (RES / 'bidsleep_trim_stats.json').exists():
                    trim_stats = json.load(open(RES / 'bidsleep_trim_stats.json'))['nights']
                continue
            X, y, sub, night, ep, fold, names, ts = build_bidsleep(scheme, c, subj_fold)
            if c == 0:
                if trim_stats is None:
                    trim_stats = ts
                    json.dump({
                        'selection_data': 'BIDSleep only',
                        'trim_rule': 'start each night at first valid non-Wake (sleep class 1/2/3) 60-s epoch; trim leading Wake (and any leading unscored) epochs before quantization/features/labels',
                        'n_nights': len(ts),
                        'n_nights_trimmed': int(sum(1 for x in ts if x['leading_trim_epochs'] > 0)),
                        'total_leading_trim_minutes': int(sum(x['leading_trim_epochs'] for x in ts)),
                        'mean_leading_trim_minutes_all_nights': float(np.mean([x['leading_trim_epochs'] for x in ts])),
                        'max_leading_trim_minutes': int(max(x['leading_trim_epochs'] for x in ts)),
                        'nights': ts,
                    }, open(RES / 'bidsleep_trim_stats.json', 'w'), indent=2)
            if ref_meta is None:
                all_names = names
                json.dump({'feature_names': names, 'n_features': len(names),
                           'bidsleep_valid_rows_trimmed': int(len(y))},
                          open(RES / 'feature_schema.json', 'w'), indent=2)
                ref_meta = True
            # verify fold assignment per subject matches frozen v1 exactly on surviving subjects
            for s in sorted(set(sub.tolist())):
                assert subj_fold[s] == int(fold[sub == s][0])
                assert np.all(v1_fold[v1_sub == s] == subj_fold[s])
            # shared trimmed metadata should be identical across schemes/copies
            if scheme == SCHEMES[0] and c == 0:
                np.savez_compressed(FEAT / 'bidsleep_valid_meta.npz', y=y, subject=sub, night=night,
                                    epoch_idx=ep, fold_id=fold)
            else:
                meta = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
                assert np.array_equal(y, meta['y']) and np.array_equal(sub, meta['subject'].astype(str))
                assert np.array_equal(night, meta['night'].astype(str)) and np.array_equal(ep, meta['epoch_idx'])
                assert np.array_equal(fold, meta['fold_id'])
            assert names == all_names
            np.save(out_npy, X)
            print('saved', out_npy.name, X.shape, 'time', time.strftime('%H:%M:%S'), flush=True)

    # Walch full-night reference (verify ordering identical to frozen v1 valid rows)
    v1w = np.load(ROOT / 'cache' / 'predictions' / 'walch_unsmoothed.npz', allow_pickle=True)
    v1w_y = v1w['y'].astype(np.int8); v1w_sub = v1w['subject'].astype(str)
    v1w_night = v1w['night'].astype(str); v1w_ep = v1w['epoch_idx'].astype(np.int16)
    v1w_ok = v1w_y >= 0
    for scheme in SCHEMES:
        for trimmed in [False, True]:
            tag = 'trimmed_' if trimmed else ''
            out_npy = FEAT / f'walch_{tag}{scheme}.npy'
            meta_path = FEAT / f'walch_{tag}valid_meta.npz'
            if out_npy.exists() and meta_path.exists():
                print('exists', out_npy.name); continue
            X, y, sub, night, ep, names, respan = build_walch(scheme, trimmed=trimmed)
            meta_existing = meta_path.exists()
            if not meta_existing:
                if not trimmed:
                    assert np.array_equal(y, v1w_y[v1w_ok]), 'Walch full y ordering differs from v1'
                    assert np.array_equal(sub, v1w_sub[v1w_ok])
                    assert np.array_equal(night, v1w_night[v1w_ok])
                    assert np.array_equal(ep, v1w_ep[v1w_ok])
                np.savez_compressed(meta_path, y=y, subject=sub, night=night, epoch_idx=ep)
                if trimmed:
                    json.dump({
                        'trim_rule': 'start each night at first valid non-Wake (sleep class 1/2/3) 60-s epoch; trim leading Wake (and any leading unscored) epochs before quantization/features/labels',
                        'n_nights': len(respan),
                        'n_nights_trimmed': int(sum(1 for x in respan if x['leading_trim_epochs'] > 0)),
                        'total_leading_trim_minutes': int(sum(x['leading_trim_epochs'] for x in respan)),
                        'mean_leading_trim_minutes_all_nights': float(np.mean([x['leading_trim_epochs'] for x in respan])),
                        'max_leading_trim_minutes': int(max(x['leading_trim_epochs'] for x in respan)),
                        'nights': respan,
                    }, open(RES / 'walch_trim_stats.json', 'w'), indent=2)
            else:
                meta = np.load(meta_path, allow_pickle=True)
                assert np.array_equal(y, meta['y']) and np.array_equal(sub, meta['subject'].astype(str))
                assert np.array_equal(night, meta['night'].astype(str)) and np.array_equal(ep, meta['epoch_idx'])
            np.save(out_npy, X)
            print('saved', out_npy.name, X.shape, flush=True)
    print('PREP_DONE')
