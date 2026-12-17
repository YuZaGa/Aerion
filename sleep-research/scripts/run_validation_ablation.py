"""Benchmark verification, feature/decoder ablations, and per-stage error analysis.

This script is diagnostic only: it never changes the frozen primary model or its
hyperparameters/lambda.  All outputs stay under ignored sleep-research/.

Outputs
-------
reports/benchmark_audit.json
reports/ablation_results.json
reports/stage_error_analysis.json
cache/predictions/ablation_bidsleep_cv_<feature_set>_oof.npz
cache/predictions/ablation_walch_<feature_set>.npz

Protocol
--------
* BIDSleep: subject-wise 5-fold GroupKFold (same folds as train.py), selected
  `fixed_enmo` scheme + balanced LightGBM config + balanced class weights.
* Walch: frozen zero-shot evaluation; feature-ablation final models are refit on
  all BIDSleep subjects with the same 3x threshold-jitter augmentation/config/seed,
  then evaluated once on Walch.  These diagnostic models are NOT used to change the
  primary frozen model.
* Viterbi: transition matrix estimated from training labels only (CV) or all
  BIDSleep labels (final), lambda fixed at the selected 0.5.
"""
import os, sys, json, time, hashlib
from pathlib import Path
import numpy as np
from sklearn.model_selection import GroupKFold
import joblib

sys.path.insert(0, os.path.dirname(__file__))
import metrics as M
from dataset import assemble_bidsleep, assemble_walch
from features import pair_labels_30_to_60

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'; REPORTS.mkdir(exist_ok=True)
PREDDIR = ROOT / 'cache' / 'predictions'; PREDDIR.mkdir(parents=True, exist_ok=True)
MODELS = ROOT / 'models'
CLASSES = M.CLASSES
LAMBDA = 0.5

FEATURE_SETS = [
    ('all', ['mot_', 'hr_', 'ctx_'], 'Motion + HR + time context (full 127)'),
    ('motion_context', ['mot_', 'ctx_'], 'Motion + time context (no HR, 78)'),
    ('motion_only', ['mot_'], 'Strict motion only (no HR/context, 72)'),
    ('hr_context', ['hr_', 'ctx_'], 'HR + time context (no motion, 55)'),
    ('context_only', ['ctx_'], 'Time context only (6)'),
]


def json_dump(path, obj):
    tmp = str(path) + '.tmp'
    json.dump(obj, open(tmp, 'w'), indent=2)
    os.replace(tmp, path)


def rnd(x, nd=6):
    if isinstance(x, (bool, np.bool_)):
        return bool(x)
    if isinstance(x, dict):
        return {k: rnd(v, nd) for k, v in x.items()}
    if isinstance(x, (list, tuple)):
        return [rnd(v, nd) for v in x]
    if isinstance(x, (float, np.floating)):
        v = float(x)
        return v if (np.isfinite(v) and abs(v) >= 1e-12) else (0.0 if np.isfinite(v) else v)
    if isinstance(x, (int, np.integer)):
        return int(x)
    return x


def feature_indices(names, prefixes):
    return [i for i, n in enumerate(names) if any(n.startswith(p) for p in prefixes)]


def balanced_weights(y):
    y = np.asarray(y)
    counts = np.bincount(y, minlength=4).astype(float)
    counts[counts == 0] = 1.0
    return (len(y) / (4.0 * counts[y])).astype(np.float64)


def fold_info(subject, night, fold_id):
    rows = []
    all_val = []
    for f in sorted(set(fold_id.tolist())):
        m = fold_id == f
        subs = sorted(set(subject[m].tolist()))
        nids = sorted(set(night[m].tolist()))
        rows.append({
            'fold': int(f), 'n_subjects': int(len(subs)), 'n_nights': int(len(nids)),
            'n_epochs': int(m.sum()), 'subjects': subs,
        })
        all_val.extend(subs)
    return rows, all_val


def metric_subset(m):
    keys = ['n_epochs', 'accuracy', 'kappa', 'macro_f1', 'weighted_f1',
            'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity',
            'sleep_wake_accuracy', 'per_class', 'confusion_matrix']
    return {k: m[k] for k in keys}


def paired_delta_ci(y, pred_a, pred_b, subjects, n_boot=1000, seed=42):
    """Cluster bootstrap for metric(pred_b) - metric(pred_a), paired by subject."""
    y = np.asarray(y); pred_a = np.asarray(pred_a); pred_b = np.asarray(pred_b)
    subs = np.asarray(subjects)
    uniq = sorted(set(subs.tolist()))
    cms_a = np.stack([M.confusion_matrix(y[subs == s], pred_a[subs == s]) for s in uniq])
    cms_b = np.stack([M.confusion_matrix(y[subs == s], pred_b[subs == s]) for s in uniq])
    keys = ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_wake_accuracy']
    point_a = M.metrics_from_cm(cms_a.sum(axis=0)); point_b = M.metrics_from_cm(cms_b.sum(axis=0))
    rng = np.random.default_rng(seed)
    vals = {k: [] for k in keys}
    for _ in range(n_boot):
        idx = rng.integers(0, len(uniq), size=len(uniq))
        ma = M.metrics_from_cm(cms_a[idx].sum(axis=0))
        mb = M.metrics_from_cm(cms_b[idx].sum(axis=0))
        for k in keys:
            vals[k].append(mb[k] - ma[k])
    out = {'n_subjects': len(uniq), 'n_bootstrap': n_boot}
    for k in keys:
        arr = np.array(vals[k])
        out[k] = {
            'delta_point': float(point_b[k] - point_a[k]),
            'lo': float(np.nanpercentile(arr, 2.5)),
            'hi': float(np.nanpercentile(arr, 97.5)),
        }
    return out


def main():
    t_start = time.time()
    res = json.load(open(REPORTS / 'experiment_results.json'))
    meta = json.load(open(MODELS / 'model_meta.json'))
    cfg = res['selected_config']
    lam = float(meta['lambda'])
    assert abs(lam - LAMBDA) < 1e-12, (lam, LAMBDA)
    assert meta['scheme'] == res['selected_scheme'] == 'fixed_enmo'
    assert bool(meta['balanced']) is True

    # ------------------------------------------------------------------ data
    print('=== assembling BIDSleep fixed_enmo', flush=True)
    t0 = time.time()
    bdata = assemble_bidsleep(scheme='fixed_enmo', jitter=0.0, copies=1)
    print(f'  BIDSleep {bdata["X"].shape} in {time.time()-t0:.1f}s', flush=True)
    bvalid = bdata['y'] >= 0
    Xb = bdata['X'][bvalid]
    yb = bdata['y'][bvalid].astype(np.int64)
    sb = bdata['subject'][bvalid]
    nb = bdata['night'][bvalid]
    eb = bdata['epoch_idx'][bvalid]
    fnames = list(bdata['feature_names'])

    print('=== assembling Walch fixed_enmo', flush=True)
    t0 = time.time()
    wdata = assemble_walch(scheme='fixed_enmo', jitter=0.0)
    print(f'  Walch {wdata["X"].shape} in {time.time()-t0:.1f}s', flush=True)
    wvalid = wdata['y'] >= 0
    Xw = wdata['X'][wvalid]
    yw = wdata['y'][wvalid].astype(np.int64)
    sw = wdata['subject'][wvalid]
    nw = wdata['night'][wvalid]
    ew = wdata['epoch_idx'][wvalid]
    assert fnames == list(wdata['feature_names'])

    # ------------------------------------------------------- benchmark audit
    print('=== benchmark audit', flush=True)
    audit = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'pipeline_version': meta.get('pipeline_version'),
        'primary_model': {
            'scheme': meta['scheme'], 'config_name': res['selected_config_name'],
            'config': meta['config'], 'balanced': bool(meta['balanced']),
            'lambda': lam, 'n_features': len(fnames), 'epoch_seconds': meta['epoch_seconds'],
            'classes': CLASSES,
        },
        'feature_groups': {
            'motion': len(feature_indices(fnames, ['mot_'])),
            'hr': len(feature_indices(fnames, ['hr_'])),
            'context': len(feature_indices(fnames, ['ctx_'])),
            'total': len(fnames),
            'identical_feature_names_bidsleep_walch': bool(fnames == list(wdata['feature_names'])),
        },
        'bidsleep_splits': {},
        'walch_holdout': {},
        'epoch_label_audit': {},
        'metric_reproduction': {},
        'metric_definitions': {
            'accuracy': 'trace(cm) / N (pooled 60-s epochs)',
            'kappa': "Cohen's unweighted kappa = (po - pe)/(1 - pe), pe = sum_c row_c*col_c / N^2",
            'macro_f1': 'unweighted mean over 4 classes of F1_c = 2*TP_c/(2*TP_c+FP_c+FN_c)',
            'weighted_f1': 'support-weighted mean of per-class F1',
            'wake_sensitivity': 'recall of Wake = TP_Wake / true Wake',
            'sleep_sensitivity': 'P(pred any sleep class | true sleep) = sum(cm[1:,1:]) / sum(cm[1:,:])',
            'sleep_specificity': 'P(pred Wake | true Wake) = cm[0,0] / sum(cm[0,:]) (identical to wake_sensitivity)',
            'sleep_wake_accuracy': '(correct sleep-vs-wake epochs)/N = (cm[0,0] + sum(cm[1:,1:]))/N; any sleep class counts as sleep',
            'class_precision': 'TP_c / predicted_c',
            'class_recall': 'TP_c / true_c',
            'class_specificity': 'TN_c / (TN_c + FP_c)',
            'bootstrap_ci': 'subject-cluster bootstrap: resample subjects with replacement, sum their CMs, recompute metric',
            'duration_bias': 'per-night pred minutes - reference minutes; mean across nights',
            'waso': 'predicted Wake epochs between first and last predicted sleep epoch of that night (valid rows; gaps collapsed)',
        },
    }

    # GroupKFold splits on BIDSleep valid epochs (same as train.py)
    gkf = GroupKFold(n_splits=5)
    splits = list(gkf.split(Xb, yb, groups=sb))
    fold_id = np.full(len(yb), -1, dtype=np.int8)
    fold_subjects_out = {}
    fold_rows = []
    for f, (tr, va) in enumerate(splits):
        fold_id[va] = f
        train_subs = set(sb[tr].tolist()); val_subs = set(sb[va].tolist())
        assert not (train_subs & val_subs), f'subject leakage in fold {f}'
        fold_subjects_out[str(f)] = sorted(val_subs)
        fold_rows.append({
            'fold': f, 'n_subjects': len(val_subs), 'n_nights': len(set(nb[va].tolist())),
            'n_epochs': int(len(va)), 'subjects': sorted(val_subs),
            'train_subjects': len(train_subs), 'subject_overlap': 0,
        })
    all_val_subs = [s for r in fold_rows for s in r['subjects']]
    assert len(all_val_subs) == len(set(all_val_subs)) == 47
    for s in sorted(set(sb.tolist())):
        assert len(set(fold_id[sb == s].tolist())) == 1, f'subject {s} spans folds'
        assert len(set(nb[sb == s].tolist())) == len(set(nb[sb == s].tolist()))
    bal_oof = np.load(PREDDIR / 'bidsleep_cv_balanced_oof.npz')
    assert np.array_equal(yb, bal_oof['y'].astype(np.int64))
    assert np.array_equal(sb.astype(str), bal_oof['subject'].astype(str))
    assert np.array_equal(nb.astype(str), bal_oof['night'].astype(str))
    assert np.array_equal(eb, bal_oof['epoch_idx'])
    assert np.array_equal(fold_id, bal_oof['fold_id'])
    saved_balanced = res['configs']['balanced']
    assert fold_subjects_out == saved_balanced['fold_subjects'], 'fold subject mismatch vs saved result'
    audit['bidsleep_splits'] = {
        'method': "sklearn GroupKFold(n_splits=5), groups=subject (BidslabXX), no shuffle",
        'n_subjects': int(len(set(sb.tolist()))), 'n_nights': int(len(set(nb.tolist()))),
        'n_valid_epochs': int(len(yb)), 'subject_in_multiple_val_folds': 0,
        'all_subjects_in_exactly_one_val_fold': True,
        'saved_oof_arrays_match_reconstructed': True,
        'fold_subjects_match_experiment_results_json': True,
        'folds': fold_rows,
    }

    # Recompute fold transition matrices from training labels only and verify Viterbi metrics
    fold_T = {}
    for f, (tr, va) in enumerate(splits):
        T, _ = M.fit_transition_matrix(yb[tr], nb[tr], alpha=1.0)
        fold_T[f] = T
    nid_to_T = {nid: fold_T[int(f)] for nid, f in zip(nb, fold_id)}
    probs_bal = bal_oof['probs'].astype(np.float64)
    pred_bal_arg = probs_bal.argmax(axis=1).astype(np.int8)
    pred_bal_vit = M.decode_dataset(np.log(np.clip(probs_bal, M.EPS, 1.0)), nb, nid_to_T, lam=lam)
    m_b_arg = M.basic_metrics(yb, pred_bal_arg)
    m_b_vit = M.basic_metrics(yb, pred_bal_vit)
    assert np.array_equal(np.array(m_b_arg['confusion_matrix']), np.array(saved_balanced['unsmoothed']['confusion_matrix']))
    assert np.array_equal(np.array(m_b_vit['confusion_matrix']), np.array(saved_balanced['best_lambda_metrics']['confusion_matrix']))
    assert np.allclose([m_b_arg['accuracy'], m_b_arg['kappa'], m_b_arg['macro_f1']],
                       [saved_balanced['unsmoothed'][k] for k in ['accuracy', 'kappa', 'macro_f1']], atol=1e-12)
    assert np.allclose([m_b_vit['accuracy'], m_b_vit['kappa'], m_b_vit['macro_f1']],
                       [saved_balanced['best_lambda_metrics'][k] for k in ['accuracy', 'kappa', 'macro_f1']], atol=1e-12)

    # ---------------------------------------------------- Walch holdout audit
    print('=== Walch holdout verification', flush=True)
    model = joblib.load(MODELS / 'final_lgbm.joblib')
    T_final = np.array(meta['transition_matrix'], dtype=np.float64)
    probs_w_model = model.predict_proba(Xw).astype(np.float64)
    if probs_w_model.shape[1] != 4:
        full = np.zeros((len(probs_w_model), 4))
        for j, c in enumerate(model.classes_):
            full[:, int(c)] = probs_w_model[:, j]
        probs_w_model = full
    saved_wv = np.load(PREDDIR / 'walch_viterbi.npz')
    saved_wu = np.load(PREDDIR / 'walch_unsmoothed.npz')
    assert np.array_equal(yw, saved_wv['y'].astype(np.int64))
    assert np.array_equal(sw.astype(str), saved_wv['subject'].astype(str))
    assert np.array_equal(nw.astype(str), saved_wv['night'].astype(str))
    assert np.array_equal(ew, saved_wv['epoch_idx'])
    max_prob_diff = float(np.max(np.abs(probs_w_model.astype(np.float32) - saved_wv['probs'])))
    pred_w_arg = probs_w_model.argmax(axis=1).astype(np.int8)
    pred_w_vit = M.decode_dataset(np.log(np.clip(probs_w_model, M.EPS, 1.0)), nw, T_final, lam=lam)
    assert np.array_equal(pred_w_arg, saved_wu['pred'])
    assert np.array_equal(pred_w_vit, saved_wv['pred'])
    assert max_prob_diff == 0.0, max_prob_diff
    m_w_arg = M.basic_metrics(yw, pred_w_arg)
    m_w_vit = M.basic_metrics(yw, pred_w_vit)
    wu_saved = res['final']['walch']['unsmoothed']; wv_saved = res['final']['walch']['viterbi']
    assert np.array_equal(np.array(m_w_vit['confusion_matrix']), np.array(wv_saved['metrics']['confusion_matrix']))
    assert np.array_equal(np.array(m_w_arg['confusion_matrix']), np.array(wu_saved['metrics']['confusion_matrix']))
    for m_here, m_saved in [(m_w_arg, wu_saved['metrics']), (m_w_vit, wv_saved['metrics'])]:
        for k in ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']:
            assert abs(m_here[k] - m_saved[k]) < 1e-12, (k, m_here[k], m_saved[k])
    assert int(meta['n_training_rows_including_aug']) == 3 * len(yb) == 323415
    assert res['final']['trained']['n_training_rows_augmented'] == 3 * len(yb)
    bmeta = json.load(open(REPORTS / 'bidsleep_cache_meta.json'))
    wmeta = json.load(open(REPORTS / 'walch_cache_meta.json'))
    b_subs_raw = sorted(set(m['subject'] for m in bmeta))
    w_subs_raw = sorted(set(m['subject'] for m in wmeta))
    assert not (set(b_subs_raw) & set(w_subs_raw))
    mtimes = {}
    for label, p in [('bidsleep_cache_meta', REPORTS / 'bidsleep_cache_meta.json'),
                     ('walch_cache_meta', REPORTS / 'walch_cache_meta.json'),
                     ('balanced_tune_oof', PREDDIR / 'bidsleep_cv_balanced_oof.npz'),
                     ('model_meta', MODELS / 'model_meta.json'),
                     ('final_model', MODELS / 'final_lgbm.joblib'),
                     ('walch_unsmoothed_npz', PREDDIR / 'walch_unsmoothed.npz'),
                     ('walch_viterbi_npz', PREDDIR / 'walch_viterbi.npz')]:
        mtimes[label] = time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(p.stat().st_mtime))
    audit['walch_holdout'] = {
        'frozen_model_reproduces_saved_walch_predictions_exactly': True,
        'max_abs_prob_diff_vs_saved_float32': max_prob_diff,
        'probabilities_and_viterbi_path_identical': True,
        'saved_walch_y_subject_night_epoch_match_fresh_assembly': True,
        'metrics_match_experiment_results_json': True,
        'final_training_rows': int(meta['n_training_rows_including_aug']),
        'expected_3x_bidsleep_valid_rows': int(3 * len(yb)),
        'all_final_training_rows_from_bidsleep': bool(int(meta['n_training_rows_including_aug']) == 3 * len(yb)),
        'bidsleep_subjects': len(b_subs_raw), 'walch_subjects': len(w_subs_raw),
        'subject_id_overlap': 0,
        'selection_uses_only_bidsleep_csv': 'train.py: schemes/logreg/tune/final call assemble_bidsleep only; assemble_walch is called only in stage walch after final model exists',
        'frozen_artifact_timestamps': mtimes,
        'note': 'Artifacts, code path and exact reproduction confirm the frozen model was evaluated zero-shot on Walch. Historical absence of manual inspection cannot be proven cryptographically; the ablation models in this script are diagnostic and do not alter the primary frozen model.',
    }

    # ------------------------------------------- epoch selection / label mapping
    print('=== epoch selection & label mapping audit', flush=True)
    def dataset_epoch_audit(meta_list, cache_dir, dataset):
        n30_total = 0; n60_total = 0; n_trailing = 0; n_odd_nights = 0
        n_valid = 0; n_disagree = 0; n_unknown_pair = 0
        cls_acc = np.zeros(4, dtype=np.int64)
        raw30_count = {}; first_raw_valid = {}; pair_direction = {}
        if dataset == 'bidsleep':
            raw_name = {0: 'Wake', 1: 'N1', 2: 'N2', 3: 'N3', 4: 'REM', 5: 'Unknown', -1: 'Unknown'}
        else:
            raw_name = {-1: 'Unscored', 0: 'Wake', 1: 'N1', 2: 'N2', 3: 'N3', 4: 'N4', 5: 'REM'}
        for m in meta_list:
            if dataset == 'bidsleep':
                key = f"{m['subject']}_{m['night']}"
                z = np.load(cache_dir / f'{key}.npz')
                raw30 = z['label30_raw_expert'].astype(np.int16)
                raw30_known = raw30[(raw30 >= 0) & (raw30 <= 4)]
            else:
                key = str(m['subject'])
                z = np.load(cache_dir / f'{key}.npz')
                raw30 = z['label30_raw'].astype(np.int16)
                raw30_known = raw30[raw30 >= 0]
                if (raw30 == -1).any():
                    raw30_count['Unscored'] = raw30_count.get('Unscored', 0) + int((raw30 == -1).sum())
                if (raw30 == -2).any():
                    raw30_count['MissingRow'] = raw30_count.get('MissingRow', 0) + int((raw30 == -2).sum())
            n30 = len(raw30); N = int(m['n_epochs30']) // 2
            n30_total += int(m['n_epochs30']); n60_total += N
            n_trailing += int(m['n_epochs30']) - 2 * N
            if int(m['n_epochs30']) % 2:
                n_odd_nights += 1
            for k, v in zip(*np.unique(raw30_known, return_counts=True)):
                nm = raw_name[int(k)]
                raw30_count[nm] = raw30_count.get(nm, 0) + int(v)
            y = pair_labels_30_to_60(z['label30_class'])
            a = z['label30_class'][0:2 * N:2]; b = z['label30_class'][1:2 * N:2]
            # independent reimplementation of documented pairing rule
            ref = np.full(N, -1, dtype=np.int8)
            for i in range(N):
                if a[i] >= 0 and b[i] >= 0:
                    ref[i] = a[i]  # first half kept, including disagreement
            assert np.array_equal(ref, y), f'{dataset} pair function mismatch {key}'
            ok = y >= 0; n_valid += int(ok.sum())
            cls_acc += np.bincount(y[ok], minlength=4)
            if dataset == 'bidsleep':
                ra = raw30[0:2 * N:2].copy(); rb = raw30[1:2 * N:2].copy()
                ra[ra == 5] = -1; rb[rb == 5] = -1
            else:
                ra = raw30[0:2 * N:2].copy(); rb = raw30[1:2 * N:2].copy()
            okraw = (ra >= 0) & (rb >= 0)
            assert np.array_equal(ok, okraw)
            n_disagree += int((okraw & (ra != rb)).sum())
            n_unknown_pair += int((~okraw).sum())
            for k, v in zip(*np.unique(ra[okraw], return_counts=True)):
                nm = raw_name[int(k)]; first_raw_valid[nm] = first_raw_valid.get(nm, 0) + int(v)
            for x, y2 in zip(ra[okraw & (ra != rb)], rb[okraw & (ra != rb)]):
                key2 = f'{raw_name[int(x)]}->{raw_name[int(y2)]}'
                pair_direction[key2] = pair_direction.get(key2, 0) + 1
        cls_counts = {CLASSES[c]: int(cls_acc[c]) for c in range(4)}
        assert sum(cls_counts.values()) == n_valid
        return {
            'nights': len(meta_list), 'subjects': len(set(str(m['subject']) for m in meta_list)),
            'n_30s_epochs_total': n30_total, 'n_60s_epoch_slots': n60_total,
            'trailing_30s_epochs_dropped': n_trailing, 'nights_with_odd_30s_count': n_odd_nights,
            'n_60s_epochs_excluded_unknown_half': n_unknown_pair,
            'n_60s_valid': n_valid, 'valid_class_counts': cls_counts,
            'valid_60s_halves_disagree': n_disagree,
            'valid_60s_halves_disagree_pct': round(100.0 * n_disagree / n_valid, 4),
            'pairing_rule': '60-s epoch uses two consecutive 30-s labels; excluded if either half unknown/unscored; on disagreement the FIRST (earlier) half label is kept (not majority/tie-break)',
            'raw_30s_class_counts_all': dict(sorted(raw30_count.items())),
            'first_half_raw_counts_on_valid_60s': dict(sorted(first_raw_valid.items())),
            'disagreement_directions_top15': dict(sorted(pair_direction.items(), key=lambda kv: -kv[1])[:15]),
        }

    audit['epoch_label_audit'] = {
        'bidsleep': dataset_epoch_audit(bmeta, ROOT / 'cache' / 'bidsleep', 'bidsleep'),
        'walch': dataset_epoch_audit(wmeta, ROOT / 'cache' / 'walch', 'walch'),
        'label_mapping': {
            'bidsleep': {'source': 'expert_label (Dreem 2 EEG-derived, expert-reviewed)', 'raw_to_4class': {'0': 'Wake', '1': 'Light (N1)', '2': 'Light (N2)', '3': 'Deep (N3)', '4': 'REM', '5': 'excluded Unknown'}},
            'walch': {'source': 'PSG labels (R&K; laboratory)', 'raw_to_4class': {'-1': 'excluded Unscored', '0': 'Wake', '1': 'Light (N1)', '2': 'Light (N2)', '3': 'Deep (N3)', '4': 'Deep (N4 equivalent)', '5': 'REM'}},
            'shared_target_order': CLASSES,
            'semantic_note': 'Both datasets use identical 4-class mapping code semantics: Wake, Light=N1+N2, Deep=N3 (Walch also N4), REM. BIDSleep labels are EEG-derived expert-reviewed, Walch are PSG R&K; not identical label sources.',
        },
        'feature_pipeline': {
            'identical_code_path': 'features.build_features called by both dataset.assemble_bidsleep and assemble_walch',
            'identical_feature_names': True, 'n_features': len(fnames),
            'quantization': 'fixed_enmo thresholds [0.02, 0.06, 0.15] g; per-second ENMO = max(0, |acc|-1g) mean per integer second; jitter=0 at evaluation',
            'epoch_filter': 'all valid labeled 60-s epochs kept (y>=0); missing motion/HR are NOT excluded, carried as NaN/missing features',
            'clock_features': 'session-relative only; no absolute clock in either dataset',
        },
    }

    # -------------------------------------------------- metric reproduction
    # Recompute metrics manually from saved confusion matrices as an independent formula check.
    def manual_from_cm(cm):
        cm = np.asarray(cm, dtype=float)
        n = cm.sum(); tp = np.diag(cm); row = cm.sum(1); col = cm.sum(0)
        po = tp.sum() / n; pe = (row * col).sum() / n ** 2
        kappa = (po - pe) / (1 - pe)
        prec = np.divide(tp, col, out=np.zeros(4), where=col > 0)
        rec = np.divide(tp, row, out=np.zeros(4), where=row > 0)
        f1 = np.divide(2 * prec * rec, prec + rec, out=np.zeros(4), where=(prec + rec) > 0)
        return {'accuracy': po, 'kappa': kappa, 'macro_f1': f1.mean(), 'weighted_f1': (f1 * row).sum() / n,
                'sleep_wake_accuracy': (cm[0, 0] + cm[1:, 1:].sum()) / n,
                'wake_sensitivity': rec[0], 'sleep_sensitivity': cm[1:, 1:].sum() / cm[1:, :].sum(),
                'sleep_specificity': cm[0, 0] / cm[0, :].sum()}
    for tag, m in [('bidsleep_unsmoothed', m_b_arg), ('bidsleep_viterbi', m_b_vit),
                   ('walch_unsmoothed', m_w_arg), ('walch_viterbi', m_w_vit)]:
        chk = manual_from_cm(m['confusion_matrix'])
        for k, v in chk.items():
            assert abs(v - m[k]) < 1e-12, (tag, k, v, m[k])
        assert abs(m['sleep_specificity'] - m['wake_sensitivity']) < 1e-12
    audit['metric_reproduction'] = {
        'bidsleep_balanced_oof_unsmoothed': {k: m_b_arg[k] for k in ['n_epochs', 'accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_wake_accuracy']},
        'bidsleep_balanced_oof_viterbi_lam0.5': {k: m_b_vit[k] for k in ['n_epochs', 'accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_wake_accuracy']},
        'walch_zero_shot_unsmoothed': {k: m_w_arg[k] for k in ['n_epochs', 'accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_wake_accuracy']},
        'walch_zero_shot_viterbi_lam0.5': {k: m_w_vit[k] for k in ['n_epochs', 'accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_wake_accuracy']},
        'confusion_matrices_exact_match_saved_results': True,
        'independent_manual_formula_check_passed': True,
        'sleep_specificity_equals_wake_sensitivity_by_definition': True,
        'all_saved_metric_fields_verified': True,
    }
    json_dump(REPORTS / 'benchmark_audit.json', rnd(audit))
    print('  wrote benchmark_audit.json', flush=True)

    # ----------------------------------------------------------- ABLATION
    print('=== ablation: BIDSleep CV', flush=True)
    ablation = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'protocol': {
            'bidsleep': 'subject-wise 5-fold GroupKFold, same folds/seed/config as train.py; balanced class weights; Viterbi uses fold-training transition matrix and lambda=0.5',
            'walch': 'zero-shot after refit on all 47 BIDSleep subjects with identical 3x threshold-jitter augmentation/config/seed; frozen transition matrix; lambda=0.5. Diagnostic only; primary frozen model unchanged.',
            'decoder_note': 'LightGBM alone = argmax of class probabilities; +Viterbi = lambda=0.5 sequence decoding with BIDSleep transition matrix',
            'motion_only_definition': 'Primary motion-only row = motion features + shared time-context (no HR), so the HR comparison changes only HR columns. Strict motion-only (no context), HR+context (no motion), and context-only rows separate those factors.',
            'config': cfg, 'feature_names_count': len(fnames), 'lambda': lam,
        },
        'feature_sets': {},
        'bidsleep_cv': {},
        'walch_zero_shot': {},
        'paired_deltas': {},
    }
    for name, prefixes, desc in FEATURE_SETS:
        idx = feature_indices(fnames, prefixes)
        ablation['feature_sets'][name] = {'description': desc, 'n_features': len(idx), 'prefixes': prefixes,
                                          'feature_names': [fnames[i] for i in idx]}
        assert len(idx) > 0

    # BIDSleep CV
    ablation['bidsleep_cv'][ 'all' ] = {
        'source': 'existing saved balanced OOF predictions (verified exact)',
        'n_features': len(fnames),
        'n_rows': int(len(yb)), 'n_subjects': int(len(set(sb.tolist()))),
        'argmax': metric_subset(m_b_arg),
        'viterbi': metric_subset(m_b_vit),
        'viterbi_lambda': lam,
    }
    preds_b = {'all': {'argmax': pred_bal_arg, 'viterbi': pred_bal_vit}}
    # save feature-set ablation CV predictions (all can reuse existing file, no duplicate)
    # Fit the other feature sets using identical fold indices, weights, seeds.
    from train import make_lgb, sample_weights_balanced
    yb_int = yb.astype(np.int64)
    for name, prefixes, desc in FEATURE_SETS:
        if name == 'all':
            continue
        t0 = time.time()
        idx = feature_indices(fnames, prefixes)
        oof = np.zeros((len(yb), 4), dtype=np.float64)
        for f, (tr, va) in enumerate(splits):
            model_f = make_lgb(cfg, seed=42 + f)
            model_f.fit(Xb[tr][:, idx], yb_int[tr], sample_weight=sample_weights_balanced(yb_int[tr]))
            p = model_f.predict_proba(Xb[va][:, idx])
            if p.shape[1] != 4:
                full = np.zeros((len(p), 4))
                for j, c in enumerate(model_f.classes_):
                    full[:, int(c)] = p[:, j]
                p = full
            oof[va] = p
            print(f'  [{name}] fold {f+1}/5 done {time.time()-t0:.1f}s', flush=True)
        pred_arg = oof.argmax(axis=1).astype(np.int8)
        pred_vit = M.decode_dataset(np.log(np.clip(oof, M.EPS, 1.0)), nb, nid_to_T, lam=lam)
        mA = M.basic_metrics(yb, pred_arg); mV = M.basic_metrics(yb, pred_vit)
        ablation['bidsleep_cv'][name] = {
            'source': 'new diagnostic CV run in run_validation_ablation.py',
            'n_features': len(idx), 'n_rows': int(len(yb)),
            'n_subjects': int(len(set(sb.tolist()))),
            'argmax': metric_subset(mA), 'viterbi': metric_subset(mV),
            'viterbi_lambda': lam,
            'fit_seconds': round(time.time() - t0, 1),
        }
        preds_b[name] = {'argmax': pred_arg, 'viterbi': pred_vit}
        np.savez_compressed(PREDDIR / f'ablation_bidsleep_cv_{name}_oof.npz',
                            probs=oof.astype(np.float32), y=yb.astype(np.int8),
                            subject=sb.astype(str), night=nb.astype(str),
                            epoch_idx=eb.astype(np.int16), fold_id=fold_id)

    # Walch zero-shot: all uses frozen saved predictions; other feature sets refit final diagnostic model
    print('=== ablation: refit final diagnostic models for Walch', flush=True)
    ablation['walch_zero_shot']['all'] = {
        'source': 'frozen primary final model (verified exact vs saved predictions)',
        'n_features': len(fnames), 'n_rows': int(len(yw)), 'n_subjects': int(len(set(sw.tolist()))),
        'argmax': metric_subset(m_w_arg), 'viterbi': metric_subset(m_w_vit),
        'viterbi_lambda': lam,
    }
    preds_w = {'all': {'argmax': pred_w_arg, 'viterbi': pred_w_vit}}
    t0 = time.time()
    print('  assembling augmented BIDSleep training data (3 copies, jitter 0.2, seed 123)', flush=True)
    b_aug = assemble_bidsleep(scheme='fixed_enmo', jitter=0.2, copies=3, seed=123,
                              verbose=False)
    print(f'  augmented assembly done in {time.time()-t0:.1f}s, rows={len(b_aug["y"])}', flush=True)
    assert np.array_equal(list(b_aug['feature_names']), fnames)
    maug = b_aug['y'] >= 0
    Xaug = b_aug['X'][maug]
    yaug = b_aug['y'][maug].astype(np.int64)
    assert len(yaug) == 323415
    for name, prefixes, desc in FEATURE_SETS:
        if name == 'all':
            continue
        t0 = time.time()
        idx = feature_indices(fnames, prefixes)
        model_f = make_lgb(cfg, seed=42)
        model_f.fit(Xaug[:, idx], yaug, sample_weight=sample_weights_balanced(yaug))
        probs = model_f.predict_proba(Xw[:, idx]).astype(np.float64)
        if probs.shape[1] != 4:
            full = np.zeros((len(probs), 4))
            for j, c in enumerate(model_f.classes_):
                full[:, int(c)] = probs[:, j]
            probs = full
        pred_arg = probs.argmax(axis=1).astype(np.int8)
        pred_vit = M.decode_dataset(np.log(np.clip(probs, M.EPS, 1.0)), nw, T_final, lam=lam)
        mA = M.basic_metrics(yw, pred_arg); mV = M.basic_metrics(yw, pred_vit)
        ablation['walch_zero_shot'][name] = {
            'source': 'diagnostic final model refit on all BIDSleep augmented rows (primary model unchanged)',
            'n_features': len(idx), 'n_rows': int(len(yw)), 'n_subjects': int(len(set(sw.tolist()))),
            'argmax': metric_subset(mA), 'viterbi': metric_subset(mV),
            'viterbi_lambda': lam, 'fit_predict_seconds': round(time.time() - t0, 1),
        }
        preds_w[name] = {'argmax': pred_arg, 'viterbi': pred_vit}
        np.savez_compressed(PREDDIR / f'ablation_walch_{name}.npz',
                            probs=probs.astype(np.float32), y=yw.astype(np.int8),
                            pred_argmax=pred_arg, pred_viterbi=pred_vit,
                            subject=sw.astype(str), night=nw.astype(str),
                            epoch_idx=ew.astype(np.int16))
        print(f'  [{name}] final fit+predict done in {time.time()-t0:.1f}s '
              f'argmax k={mA["kappa"]:.4f} vit k={mV["kappa"]:.4f}', flush=True)

    # Paired subject-cluster bootstrap delta CIs for key component comparisons.
    pair_defs = [
        ('bidsleep', 'viterbi_minus_argmax_all', 'all', 'argmax', 'all', 'viterbi'),
        ('bidsleep', 'viterbi_minus_argmax_motion_context', 'motion_context', 'argmax', 'motion_context', 'viterbi'),
        ('bidsleep', 'hr_plus_motion_minus_motion_only_viterbi', 'motion_context', 'viterbi', 'all', 'viterbi'),
        ('bidsleep', 'hr_plus_motion_minus_motion_only_argmax', 'motion_context', 'argmax', 'all', 'argmax'),
        ('walch', 'viterbi_minus_argmax_all', 'all', 'argmax', 'all', 'viterbi'),
        ('walch', 'viterbi_minus_argmax_motion_context', 'motion_context', 'argmax', 'motion_context', 'viterbi'),
        ('walch', 'hr_plus_motion_minus_motion_only_viterbi', 'motion_context', 'viterbi', 'all', 'viterbi'),
        ('walch', 'hr_plus_motion_minus_motion_only_argmax', 'motion_context', 'argmax', 'all', 'argmax'),
    ]
    for ds, key, fsa, da, fsb, db in pair_defs:
        if ds == 'bidsleep':
            yy, ss, pp = yb, sb, preds_b
        else:
            yy, ss, pp = yw, sw, preds_w
        ablation['paired_deltas'][f'{ds}_{key}'] = paired_delta_ci(
            yy, pp[fsa][da], pp[fsb][db], ss, n_boot=1000, seed=42)
    json_dump(REPORTS / 'ablation_results.json', rnd(ablation))
    print('  wrote ablation_results.json', flush=True)

    # ---------------------------------------------------- STAGE ERROR ANALYSIS
    print('=== per-stage error analysis', flush=True)
    def stage_analysis(yy, pred_arg, pred_vit, subjects, name, raw_labels=None, raw_names=None):
        out = {}
        for dec, pp in [('argmax', pred_arg), ('viterbi', pred_vit)]:
            cm = M.confusion_matrix(yy, pp).astype(np.int64)
            met = M.metrics_from_cm(cm)
            true_counts = cm.sum(1); pred_counts = cm.sum(0)
            true_frac = true_counts / true_counts.sum(); pred_frac = pred_counts / pred_counts.sum()
            per_class = {}
            flows = {}
            fp_sources = {}
            for c, cn in enumerate(CLASSES):
                pc = met['per_class'][cn]
                per_class[cn] = {
                    **pc,
                    'true_count': int(true_counts[c]), 'predicted_count': int(pred_counts[c]),
                    'count_bias_pred_minus_true': int(pred_counts[c] - true_counts[c]),
                    'relative_count_bias_pct': float(100.0 * (pred_counts[c] / true_counts[c] - 1.0)),
                    'true_share_pct': float(100.0 * true_frac[c]),
                    'pred_share_pct': float(100.0 * pred_frac[c]),
                    'share_diff_pp': float(100.0 * (pred_frac[c] - true_frac[c])),
                }
                # row-normalized error flows from true class c
                flows[cn] = {f'to_{CLASSES[j]}': float(cm[c, j] / true_counts[c]) for j in range(4)}
                # composition of predictions of class c
                fp_sources[cn] = {f'from_{CLASSES[j]}': int(cm[j, c]) for j in range(4) if j != c}
            # per-subject systematic direction
            subj_bias = {}
            uq = sorted(set(np.asarray(subjects).tolist()))
            for c, cn in enumerate(CLASSES):
                diffs = np.array([int((pp[subjects == s] == c).sum() - (yy[subjects == s] == c).sum()) for s in uq])
                subj_bias[cn] = {
                    'n_subjects': int(len(diffs)),
                    'median_diff_epochs': float(np.median(diffs)),
                    'n_subjects_pred_below_true': int((diffs < 0).sum()),
                    'n_subjects_pred_above_true': int((diffs > 0).sum()),
                    'n_subjects_tied': int((diffs == 0).sum()),
                    'pct_subjects_pred_below_true': float(100.0 * (diffs < 0).mean()),
                    'pct_subjects_pred_above_true': float(100.0 * (diffs > 0).mean()),
                }
            out[dec] = {
                **metric_subset(met),
                'true_counts': [int(x) for x in true_counts],
                'predicted_counts': [int(x) for x in pred_counts],
                'per_class_extended': per_class,
                'true_to_pred_flow_row_normalized': flows,
                'false_positive_sources_for_predicted_class': fp_sources,
                'per_subject_count_bias_direction': subj_bias,
            }
        return out

    stage = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'note': 'Primary decoder is Viterbi lambda=0.5; argmax included for comparison. Counts are valid 60-s epochs.',
        'bidsleep': stage_analysis(yb, pred_bal_arg, pred_bal_vit, sb, 'bidsleep'),
        'walch': stage_analysis(yw, pred_w_arg, pred_w_vit, sw, 'walch'),
        'class_weight_diagnostic': {},
        'raw_stage_breakdown': {},
        'duration_bias_primary': {
            'bidsleep_viterbi': {k: v for k, v in res['configs']['balanced']['best_lambda_duration'].items() if k != 'per_night'},
            'walch_viterbi': {k: v for k, v in res['final']['walch']['viterbi']['duration'].items() if k != 'per_night'},
        },
    }
    # Compare selected balanced model vs unweighted default config (same fixed_enmo folds) to isolate class weighting.
    default_oof = np.load(PREDDIR / 'bidsleep_cv_default_oof.npz')
    assert np.array_equal(yb, default_oof['y'].astype(np.int64))
    assert np.array_equal(sb.astype(str), default_oof['subject'].astype(str))
    p_def = default_oof['probs'].astype(np.float64).argmax(axis=1).astype(np.int8)
    cm_def = M.confusion_matrix(yb, p_def); cm_bal = M.confusion_matrix(yb, pred_bal_arg)
    def counts_metrics(cm):
        return {
            'accuracy': float(np.trace(cm) / cm.sum()),
            'kappa': float(M.metrics_from_cm(cm)['kappa']),
            'macro_f1': float(M.metrics_from_cm(cm)['macro_f1']),
            'true_counts': [int(x) for x in cm.sum(1)],
            'pred_counts': [int(x) for x in cm.sum(0)],
            'pred_over_true_ratio': {CLASSES[c]: float(cm.sum(0)[c] / cm.sum(1)[c]) for c in range(4)},
            'recall': {CLASSES[c]: float(cm[c, c] / cm.sum(1)[c]) for c in range(4)},
            'precision': {CLASSES[c]: float(cm[c, c] / cm.sum(0)[c]) for c in range(4)},
        }
    stage['class_weight_diagnostic'] = {
        'note': 'Compare unsmoothed OOF predictions of unweighted `default` config vs selected balanced-weighted `balanced` config; same fixed_enmo scheme, folds, features and seed scheme. Isolates class-weighting effect from Viterbi.',
        'default_unweighted': counts_metrics(cm_def),
        'selected_balanced': counts_metrics(cm_bal),
        'default_best_lambda_metrics': {k: res['configs']['default']['best_lambda_metrics'][k] for k in ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity']},
        'balanced_best_lambda_metrics': {k: res['configs']['balanced']['best_lambda_metrics'][k] for k in ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity']},
    }

    # Raw 30s-stage breakdown aligned to valid 60-s epochs (first-half raw label since pairing keeps first half)
    def raw_breakdown(dataset, meta_list, cache_dir, pred_vit, y_ref):
        raw_concat = []
        if dataset == 'bidsleep':
            names = {0: 'Wake', 1: 'N1', 2: 'N2', 3: 'N3', 4: 'REM'}
        else:
            names = {0: 'Wake', 1: 'N1', 2: 'N2', 3: 'N3', 4: 'N4', 5: 'REM'}
        for m in meta_list:
            if dataset == 'bidsleep':
                z = np.load(cache_dir / f"{m['subject']}_{m['night']}.npz")
                raw = z['label30_raw_expert'].astype(np.int16).copy(); raw[raw == 5] = -1
            else:
                z = np.load(cache_dir / f"{m['subject']}.npz")
                raw = z['label30_raw'].astype(np.int16).copy()
            N = int(m['n_epochs30']) // 2
            a = raw[0:2 * N:2]
            y60 = pair_labels_30_to_60(z['label30_class'])
            ok = y60 >= 0
            raw_concat.append(a[ok])
        raw_concat = np.concatenate(raw_concat)
        assert len(raw_concat) == len(y_ref)
        rows = {}
        for k in sorted(set(raw_concat.tolist())):
            if k < 0:
                continue
            m = raw_concat == k
            rows[names[int(k)]] = {
                'n': int(m.sum()),
                'pred_counts': [int(x) for x in np.bincount(pred_vit[m], minlength=4)],
                'pred_fractions': [float(x) for x in np.bincount(pred_vit[m], minlength=4) / m.sum()],
                'recall_exact_4class': float(np.mean(pred_vit[m] == y_ref[m])),
            }
        return rows
    stage['raw_stage_breakdown'] = {
        'note': 'Raw first-half stage for valid 60-s epochs (pairing keeps first half on disagreement, so this is the exact raw stage behind the 60-s target). BIDSleep raw 5=REM, 1=N1, 2=N2; Walch raw 1=N1,2=N2,3=N3,4=N4,5=REM.',
        'bidsleep_viterbi': raw_breakdown('bidsleep', bmeta, ROOT / 'cache' / 'bidsleep', pred_bal_vit, yb),
        'walch_viterbi': raw_breakdown('walch', wmeta, ROOT / 'cache' / 'walch', pred_w_vit, yw),
    }
    json_dump(REPORTS / 'stage_error_analysis.json', rnd(stage))
    print('  wrote stage_error_analysis.json', flush=True)
    print(f'DONE in {time.time()-t_start:.1f}s', flush=True)


if __name__ == '__main__':
    main()
