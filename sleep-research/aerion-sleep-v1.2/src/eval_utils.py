"""Shared evaluation helpers for Aerion Sleep v1.1 experiments (isolated from v1 outputs)."""
import numpy as np
import metrics as M

CLASSES = ['Wake', 'Light', 'Deep', 'REM']


def per_stage_duration_metrics(y_true, y_pred, night_ids):
    """Per-night duration bias/MAE for TST, WASO, SE, and each of Wake/Light/Deep/REM."""
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred); night_ids = np.asarray(night_ids)
    nights = sorted(set(night_ids.tolist()))
    rows = []
    for nid in nights:
        m = night_ids == nid
        if not m.any(): continue
        t = y_true[m]; p = y_pred[m]
        t_d = M._sleep_durations(t); p_d = M._sleep_durations(p)
        row = {'night': nid, 'n_epochs': int(m.sum())}
        for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']:
            row[k + '_true'] = t_d[k]; row[k + '_pred'] = p_d[k]; row[k + '_err'] = p_d[k] - t_d[k]
        # Light duration = non-wake minutes - Deep - REM (all minutes at 60 s epochs)
        lt_true = t_d['tst'] - t_d['deep'] - t_d['rem']
        lt_pred = p_d['tst'] - p_d['deep'] - p_d['rem']
        row['light_true'] = lt_true; row['light_pred'] = lt_pred; row['light_err'] = lt_pred - lt_true
        rows.append(row)
    out = {'n_nights': len(rows)}
    for k in ['tst', 'waso', 'deep', 'light', 'rem', 'wake', 'se']:
        errs = np.array([r[k + '_err'] for r in rows], dtype=float)
        out[k] = {
            'true_mean': float(np.mean([r[k + '_true'] for r in rows])) if rows else float('nan'),
            'pred_mean': float(np.mean([r[k + '_pred'] for r in rows])) if rows else float('nan'),
            'bias_mean_err': float(np.mean(errs)) if len(errs) else float('nan'),
            'mae': float(np.mean(np.abs(errs))) if len(errs) else float('nan'),
            'rmse': float(np.sqrt(np.mean(errs ** 2))) if len(errs) else float('nan'),
            'median_abs_err': float(np.median(np.abs(errs))) if len(errs) else float('nan'),
        }
    out['per_night'] = rows
    return out


def paired_bootstrap(y_true, pred_a, pred_b, subjects, night_ids, n_boot=1000, seed=2026):
    """Subject-cluster paired bootstrap of B - A epoch metrics and per-night duration metrics."""
    y_true = np.asarray(y_true); pa = np.asarray(pred_a); pb = np.asarray(pred_b)
    subjects = np.asarray(subjects); nights = np.asarray(night_ids)
    uniq = sorted(set(subjects.tolist()))
    cms_a = []; cms_b = []
    for s in uniq:
        m = subjects == s
        cms_a.append(M.confusion_matrix(y_true[m], pa[m]))
        cms_b.append(M.confusion_matrix(y_true[m], pb[m]))
    cms_a = np.stack(cms_a); cms_b = np.stack(cms_b)
    # per-subject night error tables for durations
    subj_dur = {}
    for s in uniq:
        ms = subjects == s
        nights_s = sorted(set(nights[ms].tolist()))
        rows = []
        for nid in nights_s:
            mn = ms & (nights == nid)
            if not mn.any(): continue
            t = M._sleep_durations(y_true[mn]); p_a = M._sleep_durations(pa[mn]); p_b = M._sleep_durations(pb[mn])
            e_a = {'tst': p_a['tst'] - t['tst'], 'waso': p_a['waso'] - t['waso'], 'deep': p_a['deep'] - t['deep'],
                   'rem': p_a['rem'] - t['rem'], 'wake': p_a['wake'] - t['wake'], 'se': p_a['se'] - t['se'],
                   'light': (p_a['tst'] - p_a['deep'] - p_a['rem']) - (t['tst'] - t['deep'] - t['rem'])}
            e_b = {'tst': p_b['tst'] - t['tst'], 'waso': p_b['waso'] - t['waso'], 'deep': p_b['deep'] - t['deep'],
                   'rem': p_b['rem'] - t['rem'], 'wake': p_b['wake'] - t['wake'], 'se': p_b['se'] - t['se'],
                   'light': (p_b['tst'] - p_b['deep'] - p_b['rem']) - (t['tst'] - t['deep'] - t['rem'])}
            rows.append((e_a, e_b))
        subj_dur[s] = rows
    rng = np.random.default_rng(seed)
    epoch_keys = ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'wake_specificity',
                  'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy',
                  'wake_recall', 'wake_precision', 'wake_f1', 'light_recall', 'light_precision', 'light_f1',
                  'deep_recall', 'deep_precision', 'deep_f1', 'rem_recall', 'rem_precision', 'rem_f1']
    vals_ep = {k: [] for k in epoch_keys}
    dur_keys = ['tst', 'waso', 'deep', 'light', 'rem', 'wake', 'se']
    vals_bias = {k: [] for k in dur_keys}; vals_mae = {k: [] for k in dur_keys}
    rng_sel = np.random.default_rng(seed)
    idx_boot = rng_sel.integers(0, len(uniq), size=(n_boot, len(uniq)))
    for idx in idx_boot:
        ra = M.metrics_from_cm(cms_a[idx].sum(axis=0)); rb = M.metrics_from_cm(cms_b[idx].sum(axis=0))
        d = _epoch_metric_vec(rb) - _epoch_metric_vec(ra)
        for k, v in zip(epoch_keys, d): vals_ep[k].append(float(v))
        err_a = {k: [] for k in dur_keys}; err_b = {k: [] for k in dur_keys}
        for si in idx:
            s = uniq[si]
            for ea, eb in subj_dur[s]:
                for k in dur_keys:
                    err_a[k].append(ea[k]); err_b[k].append(eb[k])
        for k in dur_keys:
            ea = np.array(err_a[k]); eb = np.array(err_b[k])
            vals_bias[k].append(float(np.mean(eb) - np.mean(ea)))
            vals_mae[k].append(float(np.mean(np.abs(eb)) - np.mean(np.abs(ea))))
    # point estimates
    ra = M.metrics_from_cm(cms_a.sum(axis=0)); rb = M.metrics_from_cm(cms_b.sum(axis=0))
    point_ep = _epoch_metric_vec(rb) - _epoch_metric_vec(ra)
    out = {'epoch': {}, 'duration_bias': {}, 'duration_mae': {}}
    for k, p in zip(epoch_keys, point_ep):
        arr = np.array(vals_ep[k])
        out['epoch'][k] = {'delta_point': float(p), 'lo': float(np.percentile(arr, 2.5)), 'hi': float(np.percentile(arr, 97.5))}
    # duration point totals
    for k in dur_keys:
        ea_all = [e[k] for s in uniq for e, _ in [(x[0], x[1]) for x in subj_dur[s]]]
        eb_all = [x[1][k] for s in uniq for x in subj_dur[s]]
        ea_all = [x[0][k] for s in uniq for x in subj_dur[s]]
        db = float(np.mean(eb_all) - np.mean(ea_all)) if eb_all else float('nan')
        dm = float(np.mean(np.abs(eb_all)) - np.mean(np.abs(ea_all))) if eb_all else float('nan')
        ab = np.array(vals_bias[k]); am = np.array(vals_mae[k])
        out['duration_bias'][k] = {'delta_point': db, 'lo': float(np.percentile(ab, 2.5)), 'hi': float(np.percentile(ab, 97.5))}
        out['duration_mae'][k] = {'delta_point': dm, 'lo': float(np.percentile(am, 2.5)), 'hi': float(np.percentile(am, 97.5))}
    return out


def _epoch_metric_vec(m):
    pc = m['per_class']
    vals = [m['accuracy'], m['kappa'], m['macro_f1'], m['weighted_f1'], m['wake_sensitivity'],
            pc['Wake']['specificity'], m['sleep_sensitivity'], m['sleep_specificity'], m['sleep_wake_accuracy'],
            pc['Wake']['recall_sensitivity'], pc['Wake']['precision'], pc['Wake']['f1'],
            pc['Light']['recall_sensitivity'], pc['Light']['precision'], pc['Light']['f1'],
            pc['Deep']['recall_sensitivity'], pc['Deep']['precision'], pc['Deep']['f1'],
            pc['REM']['recall_sensitivity'], pc['REM']['precision'], pc['REM']['f1']]
    return np.array([float(x) for x in vals])


def bootstrap_duration_ci(y_true, y_pred, subjects, night_ids, n_boot=1000, seed=43):
    """Subject-cluster bootstrap CI of per-night duration bias and MAE for TST/WASO/stages/SE."""
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred)
    subjects = np.asarray(subjects); night_ids = np.asarray(night_ids)
    uniq = sorted(set(subjects.tolist()))
    keys = ['tst', 'waso', 'deep', 'light', 'rem', 'wake', 'se']
    subj_errors = {}
    all_errors = {k: [] for k in keys}
    for s in uniq:
        ms = subjects == s
        errs = {k: [] for k in keys}
        for nid in sorted(set(night_ids[ms].tolist())):
            mn = ms & (night_ids == nid)
            if not mn.any(): continue
            t = M._sleep_durations(y_true[mn]); p = M._sleep_durations(y_pred[mn])
            vals = {'tst': p['tst'] - t['tst'], 'waso': p['waso'] - t['waso'], 'deep': p['deep'] - t['deep'],
                    'rem': p['rem'] - t['rem'], 'wake': p['wake'] - t['wake'], 'se': p['se'] - t['se'],
                    'light': (p['tst'] - p['deep'] - p['rem']) - (t['tst'] - t['deep'] - t['rem'])}
            for k in keys: errs[k].append(vals[k]); all_errors[k].append(vals[k])
        subj_errors[s] = errs
    rng = np.random.default_rng(seed)
    boot_bias = {k: [] for k in keys}; boot_mae = {k: [] for k in keys}
    for _ in range(n_boot):
        idx = rng.integers(0, len(uniq), size=len(uniq))
        acc = {k: [] for k in keys}
        for si in idx:
            for k in keys: acc[k].extend(subj_errors[uniq[si]][k])
        for k in keys:
            a = np.array(acc[k], dtype=float)
            if len(a):
                boot_bias[k].append(float(a.mean())); boot_mae[k].append(float(np.abs(a).mean()))
    out = {}
    for k in keys:
        arr = np.array(all_errors[k], dtype=float)
        out[k] = {
            'bias': [float(np.mean(arr)), float(np.percentile(boot_bias[k], 2.5)), float(np.percentile(boot_bias[k], 97.5))],
            'mae': [float(np.mean(np.abs(arr))), float(np.percentile(boot_mae[k], 2.5)), float(np.percentile(boot_mae[k], 97.5))],
        }
    return out


def eval_predictions(y, pred, subjects, nights, probs=None):
    """Standard evaluation dictionary used for every v1 / v1.1 comparison row."""
    y = np.asarray(y); pred = np.asarray(pred); subjects = np.asarray(subjects); nights = np.asarray(nights)
    out = {
        'n_epochs': int(len(y)),
        'n_nights': int(len(set(nights.tolist()))),
        'n_subjects': int(len(set(subjects.tolist()))),
        'metrics': M.basic_metrics(y, pred),
        'ci': M.bootstrap_ci(y, pred, subjects, n_boot=1000, seed=42),
        'duration': per_stage_duration_metrics(y, pred, nights),
        'duration_ci': bootstrap_duration_ci(y, pred, subjects, nights, n_boot=1000, seed=43),
    }
    out['duration_summary'] = {k: v for k, v in out['duration'].items() if k not in ('per_night', 'n_nights')}
    del out['duration']['per_night']
    if probs is not None:
        out['prob'] = M.prob_metrics(y, probs)
    return out


def paired_duration_ci_from_eval(res_a, res_b):
    """Not used directly; kept for API symmetry (paired_bootstrap computes durations jointly)."""
    return {}
