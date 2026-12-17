"""Prepare isolated v1.1 feature caches (read-only from shared v1 data caches).

Creates caches only inside sleep-research/aerion-sleep-v1.1/cache/features/.
BIDSleep: fixed_enmo & redmi_quantile x copies 0 (nominal),1,2 (+-20% jitter, seed 123).
Walch: fixed_enmo & redmi_quantile nominal (copy0).
Valid-epoch rows only (y>=0), identical ordering to v1 OOF npz; fold ids copied/verified from v1 OOF.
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


def night_rng(seed, subject, night, c):
    h = hashlib.sha256(f'{seed}|{subject}|{night}|{c}'.encode()).digest()
    return np.random.default_rng(int.from_bytes(h[:8], 'little'))


def build_bidsleep(scheme, copy_idx):
    metas = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
    jitter = 0.0 if copy_idx == 0 else JITTER
    Xs, ys, subs, nights, epids = [], [], [], [], []
    names = None
    t0 = time.time()
    for i, m in enumerate(metas):
        subj, night = m['subject'], m['night']
        z = np.load(ROOT / 'cache' / 'bidsleep' / f'{subj}_{night}.npz')
        N = int(m['n_epochs30']) // 2
        rng = night_rng(SEED, subj, night, copy_idx) if jitter > 0 else None
        bucket = quantize_enmo(z['motion_enmo'], scheme, jitter=jitter, rng=rng)
        X, names_i = build_features(bucket, z['hr_t'], z['hr_v'], N)
        y = pair_labels_30_to_60(z['label30_class'])
        valid = y >= 0
        Xs.append(X[valid].astype(np.float32))
        ys.append(y[valid].astype(np.int8))
        subs.extend([subj] * int(valid.sum()))
        nights.extend([f'{subj}_{night}'] * int(valid.sum()))
        epids.append(np.flatnonzero(valid).astype(np.int16))
        if names is None: names = names_i
        else: assert names == names_i
        if (i + 1) % 50 == 0:
            print(f'  bidsleep {scheme} copy{copy_idx} {i+1}/{len(metas)} {time.time()-t0:.1f}s', flush=True)
    return (np.concatenate(Xs, axis=0), np.concatenate(ys), np.array(subs, dtype=object),
            np.array(nights, dtype=object), np.concatenate(epids), names)


def build_walch(scheme):
    metas = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
    Xs, ys, subs, nights, epids = [], [], [], [], []
    names = None
    t0 = time.time()
    for m in metas:
        subj = str(m['subject'])
        z = np.load(ROOT / 'cache' / 'walch' / f'{subj}.npz')
        N = int(m['n_epochs30']) // 2
        bucket = quantize_enmo(z['motion_enmo'], scheme, jitter=0.0, rng=None)
        X, names_i = build_features(bucket, z['hr_t'], z['hr_v'], N)
        y = pair_labels_30_to_60(z['label30_class'])
        valid = y >= 0
        Xs.append(X[valid].astype(np.float32))
        ys.append(y[valid].astype(np.int8))
        subs.extend([subj] * int(valid.sum()))
        nights.extend([subj] * int(valid.sum()))
        epids.append(np.flatnonzero(valid).astype(np.int16))
        if names is None: names = names_i
        else: assert names == names_i
    print(f'  walch {scheme} built {len(metas)} nights in {time.time()-t0:.1f}s', flush=True)
    return (np.concatenate(Xs, axis=0), np.concatenate(ys), np.array(subs, dtype=object),
            np.array(nights, dtype=object), np.concatenate(epids), names)


if __name__ == '__main__':
    feat_dir = EXP / 'cache' / 'features'
    feat_dir.mkdir(parents=True, exist_ok=True)
    # Reference v1 OOF metadata/order/folds
    v1 = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    v1_y = v1['y'].astype(np.int8); v1_sub = v1['subject'].astype(str); v1_night = v1['night'].astype(str)
    v1_ep = v1['epoch_idx'].astype(np.int16); v1_fold = v1['fold_id'].astype(np.int8)
    ref_meta = None
    all_names = None
    for scheme in SCHEMES:
        for c in [0, 1, 2]:
            out_npy = feat_dir / f'bidsleep_{scheme}_copy{c}.npy'
            if out_npy.exists():
                print('exists', out_npy.name); continue
            X, y, sub, night, ep, names = build_bidsleep(scheme, c)
            if ref_meta is None:
                assert len(y) == len(v1_y), (len(y), len(v1_y))
                assert np.array_equal(y, v1_y), 'BIDSleep y ordering differs from v1 OOF'
                assert np.array_equal(sub, v1_sub), 'BIDSleep subject ordering differs from v1 OOF'
                assert np.array_equal(night, v1_night), 'BIDSleep night ordering differs from v1 OOF'
                assert np.array_equal(ep, v1_ep), 'BIDSleep epoch ordering differs from v1 OOF'
                ref_meta = True
                np.savez_compressed(feat_dir / 'bidsleep_valid_meta.npz', y=y, subject=sub, night=night,
                                    epoch_idx=ep, fold_id=v1_fold)
                all_names = names
                json.dump({'feature_names': names, 'n_features': len(names), 'bidsleep_valid_rows': int(len(y))},
                          open(EXP / 'reports' / 'feature_schema.json', 'w'), indent=2)
            else:
                assert np.array_equal(sub, v1_sub) and np.array_equal(night, v1_night) and np.array_equal(ep, v1_ep)
            np.save(out_npy, X)
            print('saved', out_npy.name, X.shape, 'time', time.strftime('%H:%M:%S'), flush=True)
    # Walch
    v1w = np.load(ROOT / 'cache' / 'predictions' / 'walch_unsmoothed.npz', allow_pickle=True)
    w_ref = None
    for scheme in SCHEMES:
        out_npy = feat_dir / f'walch_{scheme}.npy'
        if out_npy.exists():
            print('exists', out_npy.name); continue
        X, y, sub, night, ep, names = build_walch(scheme)
        assert names == all_names, 'feature order mismatch vs BIDSleep'
        if w_ref is None:
            # v1 Walch npz may include all labels; verify our valid ordering matches v1 y valid rows
            v1w_y = v1w['y'].astype(np.int8); v1w_sub = v1w['subject'].astype(str); v1w_night = v1w['night'].astype(str)
            v1w_ep = v1w['epoch_idx'].astype(np.int16); v1w_ok = v1w_y >= 0
            assert int(len(y)) == int(v1w_ok.sum()), (len(y), int(v1w_ok.sum()))
            assert np.array_equal(y, v1w_y[v1w_ok]), 'Walch y ordering differs from v1 saved predictions'
            assert np.array_equal(sub, v1w_sub[v1w_ok])
            assert np.array_equal(night, v1w_night[v1w_ok])
            assert np.array_equal(ep, v1w_ep[v1w_ok])
            w_ref = True
            np.savez_compressed(feat_dir / 'walch_valid_meta.npz', y=y, subject=sub, night=night, epoch_idx=ep)
        np.save(out_npy, X)
        print('saved', out_npy.name, X.shape, flush=True)
    print('PREP_DONE')
