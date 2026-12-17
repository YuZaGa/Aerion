"""Experiment 3: short-session sleep/wake-only fallback (separate from 4-stage model).

Because BIDSleep/Walch contain only long nights, short sessions are simulated as
deterministic contiguous windows of representative lengths 20 min (<30 threshold),
45 min (<60) and 75 min (<90) from held-out nights.  Fallback features are computed
strictly inside each session slice (session-relative context, no outside-window data).
A binary LightGBM (sqrt-balanced weights) is trained on random short-session slices
from BIDSleep training folds; BIDSleep evaluation is subject-wise OOF, Walch is zero-shot.
Outputs are restricted to Light (3) and Awake (5); four-stage estimates are marked
unavailable.  Real Redmi 28-min nap output is reported as unvalidated sanity only.
"""
import os, sys, json, time, hashlib
from pathlib import Path
import numpy as np
import lightgbm as lgb
import joblib

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
import metrics as M
from features import quantize_enmo, build_features, pair_labels_30_to_60
import fallback as FB

FEAT = EXP / 'cache' / 'features'; PRED = EXP / 'cache' / 'predictions'; RES = EXP / 'reports'; MODELS = EXP / 'models'
EVAL_LENGTHS = [20, 45, 75]   # minutes representing <30, <60, <90 thresholds
THRESHOLD_LABEL = {20: '<30 min (20-min simulated sessions)', 45: '<60 min (45-min simulated sessions)', 75: '<90 min (75-min simulated sessions)'}
TRAIN_LENGTHS = [15, 20, 25, 30, 45, 60, 75, 89]
FALLBACK_CONFIG = {'n_estimators': 120, 'learning_rate': 0.05, 'num_leaves': 15, 'min_child_samples': 30,
                   'subsample': 0.8, 'colsample': 0.8, 'reg_lambda': 1.0, 'n_jobs': 4, 'random_state': 42}
SEEDS = {'slice_seed': 123, 'lgb_seed': 42}


def hash_rng(seed, *parts):
    h = hashlib.sha256('|'.join([str(seed)] + [str(x) for x in parts]).encode()).digest()
    return np.random.default_rng(int.from_bytes(h[:8], 'little'))


def fit_binary(X, y_wake, seed=42):
    counts = np.bincount(y_wake, minlength=2).astype(np.float64)
    N = len(y_wake); wc = np.sqrt(N / (2.0 * counts))
    sw = wc[y_wake]
    model = lgb.LGBMClassifier(objective='binary', n_estimators=FALLBACK_CONFIG['n_estimators'],
                               learning_rate=FALLBACK_CONFIG['learning_rate'], num_leaves=FALLBACK_CONFIG['num_leaves'],
                               min_child_samples=FALLBACK_CONFIG['min_child_samples'], subsample=FALLBACK_CONFIG['subsample'],
                               subsample_freq=1, colsample_bytree=FALLBACK_CONFIG['colsample'],
                               reg_lambda=FALLBACK_CONFIG['reg_lambda'], n_jobs=FALLBACK_CONFIG['n_jobs'],
                               random_state=seed, verbose=-1, force_col_wise=True)
    model.fit(X, y_wake, sample_weight=sw)
    return model


def slice_features(bucket_full, y_full, hr_t, hr_v, e0, L, names_ref):
    a = e0 * 60; b = (e0 + L) * 60
    bucket_s = bucket_full[a:b]
    if len(bucket_s) < L * 60:
        bucket_s = np.r_[bucket_s, np.full(L * 60 - len(bucket_s), -1, dtype=np.int8)]
    ht = np.asarray(hr_t, dtype=np.float64); hv = np.asarray(hr_v, dtype=np.float64)
    sel = (ht >= a) & (ht < b)
    X, names = build_features(bucket_s, ht[sel] - a, hv[sel], L)
    assert names == names_ref
    y_s = y_full[e0:e0 + L]
    if len(y_s) < L:
        y_s = np.r_[y_s, np.full(L - len(y_s), -1, dtype=np.int8)]
    return X, y_s


def make_slices(dataset, scheme, names_ref):
    train_X, train_y, train_sub, train_night, train_len = [], [], [], [], []
    eval_X, eval_y, eval_sub, eval_night, eval_len = [], [], [], [], []
    if dataset == 'bidsleep':
        metas = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
        for i, m in enumerate(metas):
            subj, night = m['subject'], m['night']
            z = np.load(ROOT / 'cache' / 'bidsleep' / f'{subj}_{night}.npz')
            N = int(m['n_epochs30']) // 2
            bucket_full = quantize_enmo(z['motion_enmo'], scheme)
            y_full = pair_labels_30_to_60(z['label30_class'])
            # training pool: 4 random short windows/night (lengths 15-89 min)
            rng = hash_rng(SEEDS['slice_seed'], 'train', subj, night)
            for k in range(4):
                L = int(TRAIN_LENGTHS[int(rng.integers(0, len(TRAIN_LENGTHS)))])
                e0 = int(rng.integers(0, max(1, N - L + 1)))
                X, ys = slice_features(bucket_full, y_full, z['hr_t'], z['hr_v'], e0, L, names_ref)
                ok = ys >= 0
                if ok.any():
                    train_X.append(X[ok]); train_y.append((ys[ok] == 0).astype(np.int8))
                    train_sub.extend([subj] * int(ok.sum())); train_night.extend([night] * int(ok.sum())); train_len.extend([L] * int(ok.sum()))
            # held-out evaluation windows: 2 deterministic windows per length
            rng2 = hash_rng(SEEDS['slice_seed'], 'eval', subj, night)
            for L in EVAL_LENGTHS:
                for k in range(2):
                    e0 = int(rng2.integers(0, max(1, N - L + 1)))
                    X, ys = slice_features(bucket_full, y_full, z['hr_t'], z['hr_v'], e0, L, names_ref)
                    ok = ys >= 0
                    if ok.any():
                        eval_X.append(X[ok]); eval_y.append((ys[ok] == 0).astype(np.int8))
                        eval_sub.extend([subj] * int(ok.sum())); eval_night.extend([night] * int(ok.sum())); eval_len.extend([L] * int(ok.sum()))
            if (i + 1) % 50 == 0: print(f'  fallback slices bidsleep {i+1}/{len(metas)}', flush=True)
    else:
        metas = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
        for m in metas:
            subj = str(m['subject'])
            z = np.load(ROOT / 'cache' / 'walch' / f'{subj}.npz')
            N = int(m['n_epochs30']) // 2
            bucket_full = quantize_enmo(z['motion_enmo'], scheme)
            y_full = pair_labels_30_to_60(z['label30_class'])
            rng2 = hash_rng(SEEDS['slice_seed'], 'eval', 'walch', subj)
            for L in EVAL_LENGTHS:
                for k in range(2):
                    e0 = int(rng2.integers(0, max(1, N - L + 1)))
                    X, ys = slice_features(bucket_full, y_full, z['hr_t'], z['hr_v'], e0, L, names_ref)
                    ok = ys >= 0
                    if ok.any():
                        eval_X.append(X[ok]); eval_y.append((ys[ok] == 0).astype(np.int8))
                        eval_sub.extend([subj] * int(ok.sum())); eval_night.extend([subj] * int(ok.sum())); eval_len.extend([L] * int(ok.sum()))
    train = None
    if train_X:
        train = (np.concatenate(train_X, axis=0).astype(np.float32), np.concatenate(train_y), np.array(train_sub, dtype=object),
                 np.array(train_night, dtype=object), np.array(train_len, dtype=np.int8))
    evals = (np.concatenate(eval_X, axis=0).astype(np.float32), np.concatenate(eval_y), np.array(eval_sub, dtype=object),
             np.array(eval_night, dtype=object), np.array(eval_len, dtype=np.int8))
    return train, evals


def binary_pred_from_probs(p):
    p = np.asarray(p)
    if p.ndim == 2: p = p[:, 1]
    return (p > 0.5).astype(np.int8)


def eval_eval_set(X, y_wake, sub, night, lengths, model):
    probs = model.predict_proba(X)
    if probs.shape[1] == 2: p1 = probs[:, 1]
    else: p1 = probs[:, 0]
    pred = binary_pred_from_probs(p1)
    # contract check: fallback outputs only Light/Awake and marks unavailable
    out_contract = FB.fallback_output_from_probabilities(np.stack([1 - p1, p1], axis=1))
    assert set(out_contract['stages']).issubset({3, 5}) and out_contract['stage_estimates_available'] is False
    res = {}
    for L in lengths:
        m = lengths == L
        if not m.any(): continue
        yb = y_wake[m]; pb = pred[m]; sb = sub[m]; nb = night[m]
        met = FB.binary_metrics(yb, pb)
        ci = FB.binary_bootstrap_ci(yb, pb, sb, n_boot=1000, seed=42)
        res[str(L)] = {
            'threshold': THRESHOLD_LABEL[L], 'n_sessions_unique_nights': int(len(set(nb.tolist()))),
            'n_epochs': int(m.sum()), 'n_subjects': int(len(set(sb.tolist()))),
            'sleep_epochs': int((yb == 0).sum()), 'wake_epochs': int((yb == 1).sum()),
            'metrics': met, 'ci': ci,
            'output_contract': {'stage_estimates_available': False, 'fallback_used': True,
                                'emitted_stages': sorted(set(out_contract['stages'])),
                                'never_emits_deep_or_rem': True},
        }
    return res, probs


def main():
    sel = json.load(open(RES / 'model_selection.json'))
    scheme = sel['selected_scheme']
    names_ref = json.load(open(RES / 'feature_schema.json'))['feature_names']
    print('fallback scheme', scheme, flush=True)
    tr, ev_b = make_slices('bidsleep', scheme, names_ref)
    _, ev_w = make_slices('walch', scheme, names_ref)
    Xtr_all, ytr_all, str_all, ntr_all, ltr_all = tr
    meta = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
    subj_fold = {}
    for s, f in zip(meta['subject'].astype(str), meta['fold_id'].astype(int)):
        subj_fold[s] = int(f)
    Xb, yb, sb, nb, lb = ev_b
    oof_p = np.zeros(len(yb), dtype=np.float64)
    fold_times = []
    for f in range(5):
        t0 = time.time()
        tr_mask = np.array([subj_fold.get(s, -1) != f for s in str_all])
        va_mask = np.array([subj_fold.get(s, -1) == f for s in sb])
        model_f = fit_binary(Xtr_all[tr_mask], ytr_all[tr_mask], seed=SEEDS['lgb_seed'] + f)
        p = model_f.predict_proba(Xb[va_mask])
        oof_p[va_mask] = p[:, 1] if p.shape[1] == 2 else p[:, 0]
        dt = time.time() - t0; fold_times.append(round(dt, 1))
        print(f'  fallback fold {f+1}/5 train_rows={int(tr_mask.sum())} val_rows={int(va_mask.sum())} {dt:.1f}s', flush=True)
    oof_wake = binary_pred_from_probs(oof_p)
    assert set(np.where(oof_wake == 1, 5, 3).tolist()).issubset({3, 5})
    bidsleep_res = {}
    for L in EVAL_LENGTHS:
        m = lb == L
        y_l = yb[m]; p_l = oof_wake[m]; s_l = sb[m]; n_l = nb[m]
        bidsleep_res[str(L)] = {
            'threshold': THRESHOLD_LABEL[L], 'n_epochs': int(m.sum()), 'n_subjects': int(len(set(s_l.tolist()))),
            'n_nights': int(len(set(zip(s_l.tolist(), n_l.tolist())))), 'sleep_epochs': int((y_l == 0).sum()), 'wake_epochs': int((y_l == 1).sum()),
            'metrics': FB.binary_metrics(y_l, p_l), 'ci': FB.binary_bootstrap_ci(y_l, p_l, s_l, n_boot=1000, seed=42),
            'output_contract': {'stage_estimates_available': False, 'fallback_used': True,
                                'emitted_stages': sorted(set(np.where(oof_wake[m] == 1, 5, 3).tolist())),
                                'never_emits_deep_or_rem': True},
        }
    # final fallback model trained on all BIDSleep short-slice pool; Walch zero-shot
    final_model = fit_binary(Xtr_all, ytr_all, seed=SEEDS['lgb_seed'])
    joblib.dump(final_model, MODELS / 'fallback_sleep_wake_lgbm.joblib', compress=3)
    final_model.booster_.save_model(str(MODELS / 'fallback_sleep_wake_lgbm.txt'))
    walch_res, walch_probs = eval_eval_set(ev_w[0], ev_w[1], ev_w[2], ev_w[3], ev_w[4], final_model)
    # contract on Walch full predictions saved for audit
    walch_out_contract = FB.fallback_output_from_probabilities(np.stack([1 - walch_probs[:, 1], walch_probs[:, 1]], axis=1))
    assert set(walch_out_contract['stages']).issubset({3, 5})
    # Real Redmi 28-min nap fallback sanity (unvalidated)
    redmi_nap = None
    try:
        zr = np.load(ROOT / 'cache' / 'redmi' / 'redmi_dec17_nap_tablet.npz')
        Nr = int(round((int(zr['wake_sec']) - int(zr['bed_sec'])) / 60))
        Xr, names_r = build_features(zr['motion_bucket'], zr['hr_t'], zr['hr_v'], Nr)
        pr = final_model.predict_proba(Xr)
        p1 = pr[:, 1] if pr.shape[1] == 2 else pr[:, 0]
        out_r = FB.fallback_output_from_probabilities(np.stack([1 - p1, p1], axis=1))
        redmi_nap = {'file': 'redmi_dec17_nap_tablet', 'success_required': False, 'window_min': Nr,
                     'unvalidated_sanity_only': True,
                     'stages': out_r['stages'], 'stage_estimates_available': False,
                     'light_min': int(np.sum(np.array(out_r['stages']) == 3)),
                     'awake_min': int(np.sum(np.array(out_r['stages']) == 5)),
                     'note': 'No PSG/labels on Redmi; unvalidated sanity only.'}
    except Exception as e:
        redmi_nap = {'error': str(e)}
    out = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'experiment': 'short_session_sleep_wake_fallback',
        'scheme_for_features': scheme,
        'note': 'BIDSleep/Walch have only long nights; short sessions simulated as deterministic contiguous 20/45/75-min windows from held-out nights. '
                'Fallback is evaluated separately from the 4-stage model. It outputs only Light (3) or Awake (5), marks four-stage estimates unavailable, and never emits Deep/REM. '
                'No claim of clinical validation; metrics below are sleep/wake metrics on simulated short sessions.',
        'config': FALLBACK_CONFIG, 'seeds': SEEDS, 'eval_lengths_min': EVAL_LENGTHS,
        'threshold_mapping': {str(k): v for k, v in THRESHOLD_LABEL.items()},
        'bidsleep_oof': bidsleep_res, 'walch_zero_shot': walch_res,
        'fallback_training': {'n_training_epoch_rows': int(len(ytr_all)), 'n_training_slices_epochs_note': 'windows sampled per BIDSleep night',
                              'fold_times_sec': fold_times, 'final_model': 'models/fallback_sleep_wake_lgbm.joblib'},
        'real_redmi_nap_unvalidated': redmi_nap,
        'walch_output_contract': {'stage_estimates_available': False, 'fallback_used': True,
                                  'emitted_stage_values': sorted(set(walch_out_contract['stages'])),
                                  'never_emits_deep_or_rem': True},
    }
    json.dump(out, open(RES / 'fallback_results.json', 'w'), indent=2)
    print('WROTE fallback_results.json')
    for L in EVAL_LENGTHS:
        b = bidsleep_res[str(L)]['metrics']; w = walch_res[str(L)]['metrics']
        print(f'  L={L}min BIDSleep acc={b["accuracy"]:.3f} kappa={b["kappa"]:.3f} wakeSens={b["wake_sensitivity"]:.3f} '
              f'| Walch acc={w["accuracy"]:.3f} kappa={w["kappa"]:.3f} wakeSens={w["wake_sensitivity"]:.3f}')


if __name__ == '__main__':
    main()
