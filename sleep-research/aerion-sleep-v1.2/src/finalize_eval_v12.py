"""Aerion Sleep v1.2 final models and full evaluation.

- Trains final v1.2 models for both schemes (fixed_enmo/sqrt and redmi_quantile/sqrt)
  on all trimmed BIDSleep nights (copies 0-2).
- Evaluates BIDSleep CV (trimmed), Walch zero-shot (full-night and trimmed-onset),
  and real Redmi recordings (Dec 14, 15, 17, Dec 18) for both v1.2 schemes, plus
  frozen v1.1 baselines read-only.
- Produces reports/v11_vs_v12.json, reports/v11_vs_v12_table.txt and REPORT.md.
"""
import os, sys, json, time
from pathlib import Path
import numpy as np
import lightgbm as lgb
import joblib

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
import metrics as M
import eval_utils as E
from run_cv_v12 import CONFIG, SEEDS, weights_for, SCHEMES

FEAT = EXP / 'cache' / 'features'
PRED = EXP / 'cache' / 'predictions'
RES = EXP / 'reports'
MODELS = EXP / 'models'
V11 = ROOT / 'aerion-sleep-v1.1'
CLASSES = E.CLASSES


def fit_final(scheme, weight, lam, y, night, feature_names):
    t0 = time.time()
    Xs = [np.load(FEAT / f'bidsleep_{scheme}_copy{c}.npy') for c in [0, 1, 2]]
    Xtr = np.concatenate(Xs, axis=0)
    ytr = np.concatenate([y, y, y])
    t1 = time.time()
    model = lgb.LGBMClassifier(
        objective='multiclass', num_class=4, n_estimators=CONFIG['n_estimators'],
        learning_rate=CONFIG['learning_rate'], num_leaves=CONFIG['num_leaves'],
        min_child_samples=CONFIG['min_child_samples'], subsample=CONFIG['subsample'],
        subsample_freq=1, colsample_bytree=CONFIG['colsample'], reg_lambda=CONFIG['reg_lambda'],
        n_jobs=SEEDS['n_jobs'], random_state=42, verbose=-1, force_col_wise=True)
    kw = {}
    sw = weights_for(ytr, weight)
    if sw is not None:
        kw['sample_weight'] = sw
    model.fit(Xtr, ytr, **kw)
    fit_sec = time.time() - t1
    tag = f'v1_2_{scheme}_{weight}'
    joblib.dump(model, MODELS / f'{tag}_final_lgbm.joblib', compress=3)
    model.booster_.save_model(str(MODELS / f'{tag}_final_lgbm.txt'))
    T_final, counts = M.fit_transition_matrix(y, night, alpha=1.0)
    meta = {
        'pipeline_version': 'aerion-sleep-v1.2',
        'scheme': scheme, 'weighting': weight, 'lambda': lam,
        'config': CONFIG, 'seeds': SEEDS,
        'training_copies': 3, 'jitter_frac': 0.2, 'jitter_seed': 123,
        'trim_leading_presleep_wake': True,
        'classes': CLASSES,
        'class_order': {'Wake': 0, 'Light': 1, 'Deep': 2, 'REM': 3},
        'aerion_stage_codes': {'Wake': 5, 'Light': 3, 'Deep': 2, 'REM': 4},
        'feature_names': feature_names,
        'n_training_rows_augmented': int(len(ytr)),
        'n_training_epochs_nominal_trimmed': int(len(y)),
        'class_support_nominal_trimmed': {CLASSES[i]: int((y == i).sum()) for i in range(4)},
        'transition_matrix': T_final.tolist(),
        'transition_counts_laplace': counts.tolist(),
        'final_fit_seconds': round(fit_sec, 1),
        'trained_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'model_selection_source': 'BIDSleep trimmed OOF only - see reports/model_selection.json',
    }
    json.dump(meta, open(MODELS / f'{tag}_model_meta.json', 'w'), indent=2)
    print(f'final fit {tag} rows={len(ytr)} sec={fit_sec:.1f} lam={lam}', flush=True)
    return model, meta


def predict_probs(model, X):
    p = model.predict_proba(X)
    if p.shape[1] != 4:
        full = np.zeros((len(p), 4))
        for j, c in enumerate(model.classes_): full[:, int(c)] = p[:, j]
        p = full
    return np.asarray(p, dtype=np.float64)


def simple_metrics(ev):
    m = ev['metrics']
    return {
        'kappa': m['kappa'], 'accuracy': m['accuracy'], 'macro_f1': m['macro_f1'],
        'weighted_f1': m['weighted_f1'], 'wake_recall': m['per_class']['Wake']['recall_sensitivity'],
        'wake_sensitivity': m['wake_sensitivity'], 'wake_f1': m['per_class']['Wake']['f1'],
        'wake_precision': m['per_class']['Wake']['precision'],
        'light_recall': m['per_class']['Light']['recall_sensitivity'],
        'deep_recall': m['per_class']['Deep']['recall_sensitivity'],
        'rem_recall': m['per_class']['REM']['recall_sensitivity'],
        'n_epochs': ev['n_epochs'], 'n_nights': ev['n_nights'], 'n_subjects': ev['n_subjects'],
        'ci': ev['ci'],
        'duration_summary': ev['duration_summary'],
    }


def load_trim_k(path):
    d = json.load(open(path))
    out = {}
    for x in d['nights']:
        key = f"{x['subject']}_{x['night']}"
        out[key] = int(x['leading_trim_epochs'])
    return out


def map_restricted(v11_night, v11_ep, v11_pred, v11_probs, meta, trim_k):
    """Restrict frozen v1.1 full-night predictions to trimmed-onset rows."""
    lookup = {}
    for i, (n, e) in enumerate(zip(v11_night, v11_ep)):
        lookup[(str(n), int(e))] = i
    idx = []
    missing = 0
    for n, e in zip(meta['night'].astype(str), meta['epoch_idx'].astype(np.int16)):
        k = trim_k[n]
        key = (str(n), int(e) + k)
        if key not in lookup:
            missing += 1
        else:
            idx.append(lookup[key])
    if missing:
        raise RuntimeError(f'missing {missing} trimmed rows in full v1.1 predictions')
    idx = np.array(idx, dtype=np.int64)
    return v11_pred[idx], v11_probs[idx]


def eval_walch_and_redmi(model, meta_model, scheme_tag, open_json):
    T = np.array(meta_model['transition_matrix'], dtype=np.float64)
    lam = float(meta_model['lambda'])
    out = {'scheme_tag': scheme_tag, 'lambda': lam}
    # Walch full and trimmed
    for trimmed in [False, True]:
        tag = 'trimmed_' if trimmed else ''
        mt = np.load(FEAT / f'walch_{tag}valid_meta.npz', allow_pickle=True)
        wy = mt['y'].astype(np.int64); wsub = mt['subject'].astype(str)
        wnight = mt['night'].astype(str); wep = mt['epoch_idx'].astype(np.int16)
        Xw = np.load(FEAT / f'walch_{tag}{meta_model["scheme"]}.npy')
        wp = predict_probs(model, Xw)
        w_pred = M.decode_dataset(np.log(np.clip(wp, M.EPS, 1.0)), wnight, T, lam=lam)
        ev = E.eval_predictions(wy, w_pred, wsub, wnight, probs=wp)
        keyname = 'walch_trimmed_onset' if trimmed else 'walch_full_night'
        out[keyname] = {'summary': simple_metrics(ev), 'full': ev}
        np.savez_compressed(PRED / f'walch_{tag}{scheme_tag}_predictions.npz',
                            probs=wp.astype(np.float32), pred=w_pred.astype(np.int8),
                            y=wy.astype(np.int8), subject=wsub.astype(str),
                            night=wnight.astype(str), epoch_idx=wep)
    # Redmi
    rmetas = json.load(open(RES / 'redmi_cache_meta.json'))
    red = {}
    for m in rmetas:
        name = m['name']
        z = np.load(EXP / 'cache' / 'redmi' / f'{name}.npz')
        N = int(m['window_min'])
        from features import build_features
        X, names = build_features(z['motion_bucket'], z['hr_t'], z['hr_v'], N)
        assert names == meta_model['feature_names']
        probs = predict_probs(model, X)
        pred = M.decode_dataset(np.log(np.clip(probs, M.EPS, 1.0)),
                                np.array([name] * N, dtype=object), T, lam=lam)
        red[name] = summarize_redmi(name, N, pred, probs, m)
    out['redmi'] = red
    open_json[scheme_tag] = out
    return out


def leading_wake_run(pred):
    n = 0
    for c in pred:
        if int(c) == 0:
            n += 1
        else:
            break
    return n


def segments_of(pred):
    segs = []
    if len(pred) == 0:
        return segs
    start = 0; cur = int(pred[0])
    for i in range(1, len(pred)):
        if int(pred[i]) != cur:
            segs.append([CLASSES[cur], int(i - start), int(start)])
            start = i; cur = int(pred[i])
    segs.append([CLASSES[cur], int(len(pred) - start), int(start)])
    return segs


def summarize_redmi(name, N, pred, probs, m):
    cnt = {c: int((pred == i).sum()) for i, c in enumerate(CLASSES)}
    tst = int(N - cnt['Wake'])
    lead = leading_wake_run(pred)
    first60 = int((pred[:min(60, N)] == 0).sum())
    return {
        'in_bed_min': N, 'viterbi_minutes': cnt, 'tst_min': tst,
        'sleep_efficiency': round(tst / N if N else float('nan'), 4),
        'leading_wake_min': int(lead), 'first_hour_wake_min': first60,
        'viterbi_stage_classes': pred.tolist(),
        'segments': segments_of(pred),
        'probs_mean': probs.mean(axis=0).round(4).tolist(),
        'bed_local': m.get('bed_local'), 'wake_local': m.get('wake_local'),
    }


def fmt_dlrw(c):
    return f"{c['Deep']}/{c['Light']}/{c['REM']}/{c['Wake']}"


def main():
    sel = json.load(open(RES / 'model_selection.json'))
    tmeta = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
    y = tmeta['y'].astype(np.int64); subj = tmeta['subject'].astype(str)
    night = tmeta['night'].astype(str); ep = tmeta['epoch_idx'].astype(np.int16)
    fold_id = tmeta['fold_id'].astype(np.int8)
    feature_names = json.load(open(RES / 'feature_schema.json'))['feature_names']
    trim_stats = json.load(open(RES / 'bidsleep_trim_stats.json'))
    k_b = {f"{x['subject']}_{x['night']}": int(x['leading_trim_epochs']) for x in trim_stats['nights']}
    wtrim = json.load(open(RES / 'walch_trim_stats.json'))
    # Walch has one night per subject and uses the subject id as the night id.
    k_w = {str(x['subject']): int(x['leading_trim_epochs']) for x in wtrim['nights']}
    print('trimmed BIDSleep rows', len(y), 'nights', len(set(night.tolist())),
          'subjects', len(set(subj.tolist())), 'trim removed valid rows',
          107805 - len(y))

    all_results = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'pipeline_version': 'aerion-sleep-v1.2',
        'change_from_v1_1': 'Trim leading pre-sleep Wake epochs from every BIDSleep training night '
                            '(start at first valid non-Wake 60-s epoch) before quantization/features/labels; '
                            'compare fixed_enmo/sqrt vs redmi_quantile/sqrt on exact same v1 GroupKFold folds; '
                            'lambda swept on BIDSleep OOF only.',
        'trimming': {
            'bidsleep': {k: v for k, v in trim_stats.items() if k != 'nights'},
            'walch': {k: v for k, v in wtrim.items() if k != 'nights'},
        },
        'model_selection': sel,
        'bidsleep_cv': {},
        'walch_zero_shot': {},
        'redmi_sanity_unvalidated': {},
    }

    # ---------------- BIDSleep CV ----------------
    models = {}
    meta_models = {}
    for scheme in SCHEMES:
        cv = json.load(open(RES / f'cv_{scheme}_sqrt.json'))
        lam = float(cv['best_lambda'])
        model, meta = fit_final(scheme, 'sqrt', lam, y, night, feature_names)
        models[scheme] = model; meta_models[scheme] = meta
        oo = np.load(PRED / f'oof_{scheme}_sqrt.npz', allow_pickle=True)
        oy = oo['y'].astype(np.int64); osub = oo['subject'].astype(str)
        onight = oo['night'].astype(str); oep = oo['epoch_idx'].astype(np.int16)
        ofold = oo['fold_id'].astype(np.int8)
        assert np.array_equal(oy, y) and np.array_equal(onight, night) and np.array_equal(ofold, fold_id)
        opred = oo['pred_best'].astype(np.int8); oprobs = oo['probs'].astype(np.float64)
        ev = E.eval_predictions(y, opred, subj, night, probs=oprobs)
        all_results['bidsleep_cv'][f'v1_2_{scheme}_sqrt'] = {
            'summary': simple_metrics(ev), 'full': ev,
            'best_lambda': lam, 'cv_json': f'reports/cv_{scheme}_sqrt.json',
            'unsmoothed_summary': simple_metrics({
                'metrics': cv['unsmoothed_metrics'], 'n_epochs': len(y),
                'n_nights': len(set(night.tolist())), 'n_subjects': len(set(subj.tolist())),
                'ci': cv['lambda_grid']['0.0']['ci'], 'duration_summary': cv['lambda_grid']['0.0']['duration']}),
        }
    # paired bootstrap between v1.2 schemes on trimmed BIDSleep OOF
    oo_f = np.load(PRED / 'oof_fixed_enmo_sqrt.npz', allow_pickle=True)
    oo_r = np.load(PRED / 'oof_redmi_quantile_sqrt.npz', allow_pickle=True)
    all_results['bidsleep_cv']['paired_fixed_minus_redmi'] = E.paired_bootstrap(
        y, oo_r['pred_best'].astype(np.int8), oo_f['pred_best'].astype(np.int8),
        subj, night, n_boot=1000, seed=2026)

    # frozen v1.1 baseline on full BIDSleep OOF
    v11_b = np.load(V11 / 'cache' / 'predictions' / 'oof_fixed_enmo_sqrt.npz', allow_pickle=True)
    v11_by = v11_b['y'].astype(np.int64); v11_bsub = v11_b['subject'].astype(str)
    v11_bnight = v11_b['night'].astype(str); v11_bep = v11_b['epoch_idx'].astype(np.int16)
    v11_bpred = v11_b['pred_best'].astype(np.int8); v11_bprobs = v11_b['probs'].astype(np.float64)
    ev_v11_full = E.eval_predictions(v11_by, v11_bpred, v11_bsub, v11_bnight, probs=v11_bprobs)
    all_results['bidsleep_cv']['v1_1_frozen_full_night'] = {
        'summary': simple_metrics(ev_v11_full), 'full': ev_v11_full, 'best_lambda': 0.5,
    }
    # v1.1 frozen predictions restricted to trimmed-eval epochs
    rp, rprobs = map_restricted(v11_bnight, v11_bep, v11_bpred, v11_bprobs, tmeta, k_b)
    ev_v11_trim_eval = E.eval_predictions(y, rp, subj, night, probs=rprobs)
    all_results['bidsleep_cv']['v1_1_frozen_on_trimmed_eval_subset'] = {
        'summary': simple_metrics(ev_v11_trim_eval), 'full': ev_v11_trim_eval,
        'note': 'v1.1 model/predictions trained and decoded full-night; only epochs surviving '
                'v1.2 leading-Wake trim retained for identical-row comparison.',
    }
    # paired v1.2 fixed vs v1.1 on identical trimmed rows
    all_results['bidsleep_cv']['paired_v1_2_fixed_minus_v1_1_on_trimmed_rows'] = E.paired_bootstrap(
        y, rp, oo_f['pred_best'].astype(np.int8), subj, night, n_boot=1000, seed=2026)

    # ---------------- Walch zero-shot ----------------
    # v1.1 frozen full-night saved predictions
    wv = np.load(V11 / 'cache' / 'predictions' / 'walch_v1_1_predictions.npz', allow_pickle=True)
    wy = wv['y'].astype(np.int64); wsub = wv['subject'].astype(str)
    wnight = wv['night'].astype(str); wep = wv['epoch_idx'].astype(np.int16)
    wpred = wv['pred'].astype(np.int8); wprobs = wv['probs'].astype(np.float64)
    ev_v11_w = E.eval_predictions(wy, wpred, wsub, wnight, probs=wprobs)
    all_results['walch_zero_shot']['v1_1_full_night'] = {
        'summary': simple_metrics(ev_v11_w), 'full': ev_v11_w,
    }
    # v1.1 frozen model evaluated on trimmed-onset Walch features
    v11_meta = json.load(open(V11 / 'models' / 'v1_1_model_meta.json'))
    v11_model = joblib.load(V11 / 'models' / 'v1_1_final_lgbm.joblib')
    wt = np.load(FEAT / 'walch_trimmed_valid_meta.npz', allow_pickle=True)
    wty = wt['y'].astype(np.int64); wtsub = wt['subject'].astype(str)
    wtn = wt['night'].astype(str); wtep = wt['epoch_idx'].astype(np.int16)
    Xwt_v11 = np.load(FEAT / 'walch_trimmed_fixed_enmo.npy')
    Wp_v11 = predict_probs(v11_model, Xwt_v11)
    T_v11 = np.array(v11_meta['transition_matrix'], dtype=np.float64)
    lam_v11 = float(v11_meta['lambda'])
    pred_v11_wt = M.decode_dataset(np.log(np.clip(Wp_v11, M.EPS, 1.0)), wtn, T_v11, lam=lam_v11)
    ev_v11_wt = E.eval_predictions(wty, pred_v11_wt, wtsub, wtn, probs=Wp_v11)
    all_results['walch_zero_shot']['v1_1_trimmed_onset'] = {
        'summary': simple_metrics(ev_v11_wt), 'full': ev_v11_wt,
        'note': 'Frozen v1.1 model applied to trimmed-onset Walch features (extracted from '
                'signals trimmed to first non-Wake epoch).',
    }
    np.savez_compressed(PRED / 'walch_trimmed_v1_1_predictions.npz',
                        probs=Wp_v11.astype(np.float32), pred=pred_v11_wt.astype(np.int8),
                        y=wty.astype(np.int8), subject=wtsub.astype(str),
                        night=wtn.astype(str), epoch_idx=wtep)
    # v1.1 full-night predictions restricted to trimmed-onset epochs (diagnostic)
    rwp, rwprobs = map_restricted(wnight, wep, wpred, wprobs, wt, k_w)
    ev_v11_wt_restrict = E.eval_predictions(wty, rwp, wtsub, wtn, probs=rwprobs)
    all_results['walch_zero_shot']['v1_1_full_night_preds_on_trimmed_epochs'] = {
        'summary': simple_metrics(ev_v11_wt_restrict), 'full': ev_v11_wt_restrict,
        'note': 'Frozen v1.1 full-night features/predictions; only epochs surviving trimming retained.',
    }

    v12_w = {}
    for scheme in SCHEMES:
        open_json = {}
        out = eval_walch_and_redmi(models[scheme], meta_models[scheme], f'v1_2_{scheme}', open_json)
        v12_w[scheme] = out
        all_results['walch_zero_shot'][f'v1_2_{scheme}_sqrt_full_night'] = {
            'summary': out['walch_full_night']['summary'], 'full': out['walch_full_night']['full'],
            'best_lambda': out['lambda'],
        }
        all_results['walch_zero_shot'][f'v1_2_{scheme}_sqrt_trimmed_onset'] = {
            'summary': out['walch_trimmed_onset']['summary'], 'full': out['walch_trimmed_onset']['full'],
            'best_lambda': out['lambda'],
        }
        all_results['redmi_sanity_unvalidated'][f'v1_2_{scheme}_sqrt'] = {
            'note': 'UNVALIDATED sanity check only; real Redmi recordings have no PSG ground truth. '
                    'Not used for tuning.',
            'nights': out['redmi'],
        }
    # paired v1.2 schemes on Walch full and trimmed
    for key, suffix in [('walch_full_night', ''), ('walch_trimmed_onset', 'trimmed_')]:
        pf = np.load(PRED / f'walch_{suffix}v1_2_fixed_enmo_predictions.npz', allow_pickle=True)
        pr = np.load(PRED / f'walch_{suffix}v1_2_redmi_quantile_predictions.npz', allow_pickle=True)
        all_results['walch_zero_shot'][f'paired_fixed_minus_redmi_{key}'] = E.paired_bootstrap(
            pf['y'].astype(np.int64), pr['pred'].astype(np.int8), pf['pred'].astype(np.int8),
            pf['subject'].astype(str), pf['night'].astype(str), n_boot=1000, seed=2026)
    # paired v1.1 trimmed-feature baseline vs v1.2 fixed trimmed-onset
    pf_t = np.load(PRED / 'walch_trimmed_v1_2_fixed_enmo_predictions.npz', allow_pickle=True)
    all_results['walch_zero_shot']['paired_v1_2_fixed_trimmed_minus_v1_1_trimmed'] = E.paired_bootstrap(
        wty, pred_v11_wt, pf_t['pred'].astype(np.int8), wtsub, wtn, n_boot=1000, seed=2026)

    # ---------------- v1.1 Redmi frozen recomputation ----------------
    rmetas = json.load(open(RES / 'redmi_cache_meta.json'))
    v11_red = {}
    for m in rmetas:
        name = m['name']
        z = np.load(EXP / 'cache' / 'redmi' / f'{name}.npz')
        N = int(m['window_min'])
        from features import build_features
        X, names = build_features(z['motion_bucket'], z['hr_t'], z['hr_v'], N)
        assert names == v11_meta['feature_names']
        probs = predict_probs(v11_model, X)
        pred = M.decode_dataset(np.log(np.clip(probs, M.EPS, 1.0)),
                                np.array([name] * N, dtype=object), T_v11, lam=lam_v11)
        v11_red[name] = summarize_redmi(name, N, pred, probs, m)
        # verify frozen v1.1 sanity counts for the five original recordings
        sanity_path = V11 / 'reports' / 'redmi_sanity_v1_1.json'
        if sanity_path.exists():
            s11 = json.load(open(sanity_path))
            if name in s11.get('nights', {}):
                expected = s11['nights'][name]['viterbi_minutes']
                assert expected == v11_red[name]['viterbi_minutes'], (name, expected, v11_red[name]['viterbi_minutes'])
    all_results['redmi_sanity_unvalidated']['v1_1_frozen'] = {
        'note': 'Recomputed frozen v1.1 model for direct comparison; matches v1.1 saved Redmi sanity counts.',
        'nights': v11_red,
    }

    # ---------------- Save JSON ----------------
    json.dump(all_results, open(RES / 'v11_vs_v12.json', 'w'), indent=2)

    # ---------------- Build tables ----------------
    lines = []
    def add(s=''):
        lines.append(s)
        print(s)

    add('=' * 118)
    add('Aerion Sleep v1.1 vs v1.2 - side-by-side comparison (v1.2 = trimmed sleep-onset BIDSleep)')
    add('=' * 118)
    add()
    add('BIDSleep 5-fold subject-wise GroupKFold CV (exact same v1/v1.1 subject folds)')
    add(f"v1.2 trimmed rows: {len(y)} across {len(set(night.tolist()))} nights / {len(set(subj.tolist()))} subjects "
        f"(trim removed {107805 - len(y)} valid leading-Wake rows; {trim_stats['total_leading_trim_minutes']} min total, "
        f"{trim_stats['n_nights_trimmed']}/{trim_stats['n_nights']} nights trimmed)")
    add(f"{'model / eval set':46s} {'kappa':>8s} {'accuracy':>9s} {'Wake recall':>12s} {'macro F1':>9s} {'epochs':>8s}")
    add('-' * 100)
    table_bidsleep_rows = []
    def row_bs(label, s):
        table_bidsleep_rows.append({'label': label, **s})
        add(f"{label:46s} {s['kappa']:8.4f} {s['accuracy']:9.4f} {s['wake_recall']:12.4f} {s['macro_f1']:9.4f} {s['n_epochs']:8d}")
    row_bs('v1.1 full-night (frozen, full 107,805 epochs)', all_results['bidsleep_cv']['v1_1_frozen_full_night']['summary'])
    row_bs('v1.1 frozen preds on trimmed-eval subset', all_results['bidsleep_cv']['v1_1_frozen_on_trimmed_eval_subset']['summary'])
    row_bs('v1.2 fixed_enmo/sqrt (trimmed train+eval)', all_results['bidsleep_cv']['v1_2_fixed_enmo_sqrt']['summary'])
    row_bs('v1.2 redmi_quantile/sqrt (trimmed train+eval)', all_results['bidsleep_cv']['v1_2_redmi_quantile_sqrt']['summary'])
    add()
    add(f"Selected v1.2 condition (BIDSleep OOF only): {sel['selected_condition']} lambda={sel['selected_lambda']} "
        f"(fixed lam={all_results['bidsleep_cv']['v1_2_fixed_enmo_sqrt']['best_lambda']}, "
        f"redmi lam={all_results['bidsleep_cv']['v1_2_redmi_quantile_sqrt']['best_lambda']})")
    add()
    add('Walch SleepAccel zero-shot (31 subjects / 31 nights; evaluation only)')
    add(f"{'model / eval set':46s} {'kappa':>8s} {'accuracy':>9s} {'Wake recall':>12s} {'macro F1':>9s} {'epochs':>8s}")
    add('-' * 100)
    table_walch_rows = []
    def row_w(label, s):
        table_walch_rows.append({'label': label, **s})
        add(f"{label:46s} {s['kappa']:8.4f} {s['accuracy']:9.4f} {s['wake_recall']:12.4f} {s['macro_f1']:9.4f} {s['n_epochs']:8d}")
    row_w('v1.1 full-night (frozen, 13,369 epochs)', all_results['walch_zero_shot']['v1_1_full_night']['summary'])
    row_w('v1.2 fixed_enmo/sqrt full-night', all_results['walch_zero_shot']['v1_2_fixed_enmo_sqrt_full_night']['summary'])
    row_w('v1.2 redmi_quantile/sqrt full-night', all_results['walch_zero_shot']['v1_2_redmi_quantile_sqrt_full_night']['summary'])
    row_w('v1.1 frozen on trimmed-onset features', all_results['walch_zero_shot']['v1_1_trimmed_onset']['summary'])
    row_w('v1.1 full-night preds on trimmed epochs', all_results['walch_zero_shot']['v1_1_full_night_preds_on_trimmed_epochs']['summary'])
    row_w('v1.2 fixed_enmo/sqrt trimmed-onset', all_results['walch_zero_shot']['v1_2_fixed_enmo_sqrt_trimmed_onset']['summary'])
    row_w('v1.2 redmi_quantile/sqrt trimmed-onset', all_results['walch_zero_shot']['v1_2_redmi_quantile_sqrt_trimmed_onset']['summary'])
    add(f"Walch trimmed rows: {len(wty)} across 31 nights (trim removed {13369 - len(wty)} valid leading-Wake rows; "
        f"{wtrim['total_leading_trim_minutes']} min total, {wtrim['n_nights_trimmed']}/31 nights trimmed)")
    add()
    add('Real Redmi recordings (UNVALIDATED - no PSG ground truth; minutes Deep/Light/REM/Wake)')
    add(f"{'recording':24s} {'in-bed':>6s} {'v1.1 D/L/R/W':>17s} {'v1.2 fixed D/L/R/W':>21s} "
        f"{'v1.2 redmi D/L/R/W':>21s} {'leadWake v1.1/fix/red':>24s} {'1hWake v1.1/fix/red':>21s}")
    add('-' * 140)
    table_redmi_rows = []
    for m in rmetas:
        name = m['name']
        a = v11_red[name]
        b = v12_w['fixed_enmo']['redmi'][name]
        c = v12_w['redmi_quantile']['redmi'][name]
        lead = f"{a['leading_wake_min']}/{b['leading_wake_min']}/{c['leading_wake_min']}"
        h1 = f"{a['first_hour_wake_min']}/{b['first_hour_wake_min']}/{c['first_hour_wake_min']}"
        add(f"{name:24s} {a['in_bed_min']:6d} {fmt_dlrw(a['viterbi_minutes']):>17s} "
            f"{fmt_dlrw(b['viterbi_minutes']):>21s} {fmt_dlrw(c['viterbi_minutes']):>21s} "
            f"{lead:>24s} {h1:>21s}")
        table_redmi_rows.append({
            'name': name, 'in_bed_min': a['in_bed_min'],
            'v1_1_minutes': a['viterbi_minutes'],
            'v1_2_fixed_enmo_sqrt_minutes': b['viterbi_minutes'],
            'v1_2_redmi_quantile_sqrt_minutes': c['viterbi_minutes'],
            'v1_1_leading_wake_min': a['leading_wake_min'],
            'v1_2_fixed_leading_wake_min': b['leading_wake_min'],
            'v1_2_redmi_leading_wake_min': c['leading_wake_min'],
            'v1_1_first_hour_wake_min': a['first_hour_wake_min'],
            'v1_2_fixed_first_hour_wake_min': b['first_hour_wake_min'],
            'v1_2_redmi_first_hour_wake_min': c['first_hour_wake_min'],
        })
    add()
    add('Dec 18 opening Wake-block check:')
    day18 = 'redmi_dec18_night' if 'redmi_dec18_night' in v11_red else None
    if day18:
        a = v11_red[day18]; b = v12_w['fixed_enmo']['redmi'][day18]; c = v12_w['redmi_quantile']['redmi'][day18]
        add(f"  v1.1:   leading Wake block = {a['leading_wake_min']} min; Wake in first hour = {a['first_hour_wake_min']} min; "
            f"total D/L/R/W = {fmt_dlrw(a['viterbi_minutes'])}")
        add(f"  v1.2 fixed_enmo/sqrt: leading Wake block = {b['leading_wake_min']} min; Wake in first hour = {b['first_hour_wake_min']} min; "
            f"total D/L/R/W = {fmt_dlrw(b['viterbi_minutes'])}")
        add(f"  v1.2 redmi_quantile/sqrt: leading Wake block = {c['leading_wake_min']} min; Wake in first hour = {c['first_hour_wake_min']} min; "
            f"total D/L/R/W = {fmt_dlrw(c['viterbi_minutes'])}")
        resolved_fixed = b['first_hour_wake_min'] < a['first_hour_wake_min'] / 2
        resolved_redmi = c['first_hour_wake_min'] < a['first_hour_wake_min'] / 2
        add(f"  Opening 1-hour Wake block resolved? fixed_enmo={'YES' if resolved_fixed else 'NO'}, "
            f"redmi_quantile={'YES' if resolved_redmi else 'NO'} "
            f"(criterion: first-hour Wake reduced by more than half vs v1.1)")
    else:
        add('  Dec 18 recording not found in available logs/caches.')
    add()
    add('Redmi outputs are unvalidated sanity checks with no PSG ground truth and were not used for tuning.')
    add('=' * 118)
    table_text = '\n'.join(lines) + '\n'
    open(RES / 'v11_vs_v12_table.txt', 'w', encoding='utf-8').write(table_text)
    json.dump({
        'bidsleep_cv_rows': table_bidsleep_rows,
        'walch_rows': table_walch_rows,
        'redmi_rows': table_redmi_rows,
        'dec18_resolved': {
            'fixed_enmo': bool(b['first_hour_wake_min'] < a['first_hour_wake_min'] / 2) if day18 else None,
            'redmi_quantile': bool(c['first_hour_wake_min'] < a['first_hour_wake_min'] / 2) if day18 else None,
        } if day18 else None,
        'trim_stats': {
            'bidsleep': {k: v for k, v in trim_stats.items() if k != 'nights'},
            'walch': {k: v for k, v in wtrim.items() if k != 'nights'},
        },
    }, open(RES / 'v11_vs_v12_table.json', 'w'), indent=2)

    # REPORT.md concise writeup
    report = ['# Aerion Sleep v1.2 Experiment', '',
              'Isolated experiment under `sleep-research/aerion-sleep-v1.2/`. Frozen v1, v1.1 and `aerion/app/src/main/**` were not modified.', '',
              '## Change from v1.1',
              '1. Trim leading pre-sleep Wake (and any leading unscored) 60-s epochs from every night so `t = 0` is the first valid non-Wake (sleep) epoch, matching how Redmi Watch `type-2` sleep clips start at sleep onset. Trimmed before quantization, feature extraction and labels.',
              '2. Compare `fixed_enmo / sqrt` vs `redmi_quantile / sqrt` on the exact same v1/v1.1 5-fold subject-wise GroupKFold BIDSleep splits; Viterbi lambda swept on BIDSleep OOF only.',
              '3. Evaluate BIDSleep CV, Walch zero-shot (full-night and trimmed-onset), and real Redmi recordings (Dec 14, 15, 17, Dec 18).', '',
              '## Results table', '', '```', table_text.rstrip(), '```', '']
    open(EXP / 'REPORT.md', 'w', encoding='utf-8').write('\n'.join(report))
    print('wrote', RES / 'v11_vs_v12.json')
    print('wrote', RES / 'v11_vs_v12_table.txt')
    print('wrote', EXP / 'REPORT.md')


if __name__ == '__main__':
    main()
