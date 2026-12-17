"""Metrics, clustered bootstrap CIs, transition-matrix fitting and Viterbi decoding."""
import numpy as np

CLASSES = ['Wake', 'Light', 'Deep', 'REM']
NCLASS = 4
EPS = 1e-12


def confusion_matrix(y_true, y_pred, n=NCLASS):
    cm = np.zeros((n, n), dtype=np.int64)
    for t, p in zip(np.asarray(y_true), np.asarray(y_pred)):
        if 0 <= t < n and 0 <= p < n:
            cm[t, p] += 1
    return cm


def metrics_from_cm(cm):
    cm = np.asarray(cm, dtype=np.float64)
    total = cm.sum()
    if total == 0:
        return {k: float('nan') for k in ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']}
    tp = np.diag(cm)
    row = cm.sum(axis=1)  # support true
    col = cm.sum(axis=0)  # pred count
    po = tp.sum() / total
    pe = float((row * col).sum() / (total * total))
    kappa = (po - pe) / (1 - pe) if abs(1 - pe) > EPS else 0.0
    rec = np.divide(tp, row, out=np.zeros_like(tp), where=row > 0)
    prec = np.divide(tp, col, out=np.zeros_like(tp), where=col > 0)
    f1 = np.divide(2 * prec * rec, prec + rec, out=np.zeros_like(tp), where=(prec + rec) > 0)
    spec = np.divide(total - row - col + tp, total - row, out=np.zeros_like(tp), where=(total - row) > 0)
    sleep_tp = cm[1:, 1:].sum(); sleep_fn = cm[1:, 0].sum(); sleep_fp = cm[0, 1:].sum(); wake_tn = cm[0, 0]
    sleep_rec = sleep_tp / (sleep_tp + sleep_fn) if (sleep_tp + sleep_fn) > 0 else np.nan
    sleep_spec = wake_tn / (wake_tn + sleep_fp) if (wake_tn + sleep_fp) > 0 else np.nan
    res = {
        'n_epochs': int(total),
        'accuracy': float(po),
        'kappa': float(kappa),
        'macro_f1': float(np.mean(f1)),
        'weighted_f1': float(np.sum(f1 * row) / total),
        'wake_sensitivity': float(rec[0]),
        'sleep_sensitivity': float(sleep_rec),
        'sleep_specificity': float(sleep_spec),
        'sleep_wake_accuracy': float((sleep_tp + wake_tn) / total),
        'per_class': {
            CLASSES[i]: {
                'precision': float(prec[i]), 'recall_sensitivity': float(rec[i]),
                'specificity': float(spec[i]), 'f1': float(f1[i]),
                'support': int(row[i]),
            } for i in range(NCLASS)
        },
        'confusion_matrix': cm.astype(int).tolist(),
    }
    return res


def basic_metrics(y_true, y_pred):
    return metrics_from_cm(confusion_matrix(y_true, y_pred))


def per_subject_metrics(y_true, y_pred, subjects):
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred); subjects = np.asarray(subjects)
    rows = {}
    for s in sorted(set(subjects.tolist())):
        m = subjects == s
        rows[str(s)] = metrics_from_cm(confusion_matrix(y_true[m], y_pred[m]))
    return rows


def bootstrap_ci(y_true, y_pred, subjects, n_boot=1000, seed=42, alpha=0.05):
    """Cluster bootstrap over subjects (resample subjects with replacement)."""
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred); subjects = np.asarray(subjects)
    uniq = sorted(set(subjects.tolist()))
    cms = []
    for s in uniq:
        m = subjects == s
        cms.append(confusion_matrix(y_true[m], y_pred[m]))
    cms = np.stack(cms, axis=0)
    n_sub = len(uniq)
    rng = np.random.default_rng(seed)
    keys = ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']
    vals = {k: [] for k in keys}
    for _ in range(n_boot):
        idx = rng.integers(0, n_sub, size=n_sub)
        cm = cms[idx].sum(axis=0)
        r = metrics_from_cm(cm)
        for k in keys:
            vals[k].append(r[k])
    point = metrics_from_cm(cms.sum(axis=0))
    out = {}
    lo_q = 100 * alpha / 2; hi_q = 100 * (1 - alpha / 2)
    for k in keys:
        arr = np.array(vals[k])
        out[k] = {'point': point[k], 'lo': float(np.nanpercentile(arr, lo_q)), 'hi': float(np.nanpercentile(arr, hi_q))}
    out['n_subjects'] = n_sub
    out['n_bootstrap'] = n_boot
    return out


def _sleep_durations(y):
    y = np.asarray(y)
    n = len(y)
    tst = int(np.sum(y != 0))
    deep = int(np.sum(y == 2))
    rem = int(np.sum(y == 3))
    wake = int(np.sum(y == 0))
    sleep_idx = np.flatnonzero(y != 0)
    if len(sleep_idx) >= 2:
        first, last = sleep_idx[0], sleep_idx[-1]
        waso = int(np.sum(y[first + 1:last] == 0))
    else:
        waso = 0
    eff = tst / n if n > 0 else np.nan
    return {'tst': float(tst), 'waso': float(waso), 'deep': float(deep), 'rem': float(rem),
            'wake': float(wake), 'se': float(eff), 'recording_min': float(n)}


def duration_metrics(y_true, y_pred, night_ids):
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred); night_ids = np.asarray(night_ids)
    per_night = []
    for nid in sorted(set(night_ids.tolist())):
        m = night_ids == nid
        if not m.any():
            continue
        t = _sleep_durations(y_true[m]); p = _sleep_durations(y_pred[m])
        row = {'night': nid, 'recording_min': t['recording_min']}
        for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']:
            row[f'{k}_true'] = t[k]; row[f'{k}_pred'] = p[k]; row[f'{k}_err'] = p[k] - t[k]
        per_night.append(row)
    out = {'n_nights': len(per_night)}
    for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']:
        errs = np.array([r[f'{k}_err'] for r in per_night], dtype=float)
        out[k] = {
            'true_mean': float(np.mean([r[f'{k}_true'] for r in per_night])) if per_night else float('nan'),
            'pred_mean': float(np.mean([r[f'{k}_pred'] for r in per_night])) if per_night else float('nan'),
            'bias_mean_err': float(np.mean(errs)) if len(errs) else float('nan'),
            'mae': float(np.mean(np.abs(errs))) if len(errs) else float('nan'),
            'rmse': float(np.sqrt(np.mean(errs ** 2))) if len(errs) else float('nan'),
            'median_abs_err': float(np.median(np.abs(errs))) if len(errs) else float('nan'),
        }
    out['per_night'] = per_night
    return out


def bootstrap_duration_ci(y_true, y_pred, night_ids, subjects, n_boot=1000, seed=43):
    """Bootstrap nights clustered by subject for TST/WASO/Deep/REM MAE and bias."""
    y_true = np.asarray(y_true); y_pred = np.asarray(y_pred)
    night_ids = np.asarray(night_ids); subjects = np.asarray(subjects)
    night_rows = []
    for nid in sorted(set(night_ids.tolist())):
        m = night_ids == nid
        if not m.any(): continue
        subj = subjects[m][0]
        t = _sleep_durations(y_true[m]); p = _sleep_durations(y_pred[m])
        night_rows.append((subj, nid, {k: p[k] - t[k] for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']}))
    by_subj = {}
    for subj, nid, errs in night_rows:
        by_subj.setdefault(subj, []).append(errs)
    subj_keys = sorted(by_subj.keys())
    rng = np.random.default_rng(seed)
    vals = {k: {'bias': [], 'mae': []} for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']}
    for _ in range(n_boot):
        chosen = rng.integers(0, len(subj_keys), size=len(subj_keys))
        errs_by_k = {k: [] for k in vals}
        for ci in chosen:
            for e in by_subj[subj_keys[ci]]:
                for k in vals: errs_by_k[k].append(e[k])
        for k in vals:
            arr = np.array(errs_by_k[k]); vals[k]['bias'].append(arr.mean()); vals[k]['mae'].append(np.abs(arr).mean())
    out = {}
    for k in vals:
        out[k] = {}
        for stat in ['bias', 'mae']:
            arr = np.array(vals[k][stat])
            out[k][stat] = [float(np.percentile(arr, 2.5)), float(np.percentile(arr, 97.5))]
    return out


def prob_metrics(y_true, probs, n_bins=10):
    y_true = np.asarray(y_true); probs = np.asarray(probs, dtype=np.float64)
    mask = (y_true >= 0) & (y_true < NCLASS) & np.all(np.isfinite(probs), axis=1)
    y_true = y_true[mask]; probs = probs[mask]
    if len(y_true) == 0:
        return {}
    p = np.clip(probs, EPS, 1.0)
    p = p / p.sum(axis=1, keepdims=True)
    n = len(y_true)
    onehot = np.zeros_like(p); onehot[np.arange(n), y_true] = 1.0
    nll = float(-np.mean(np.log(p[np.arange(n), y_true])))
    brier = float(np.mean(np.sum((p - onehot) ** 2, axis=1)))
    conf = p.max(axis=1); pred = p.argmax(axis=1); correct = (pred == y_true).astype(float)
    ece = 0.0
    bins_out = []
    edges = np.linspace(0, 1, n_bins + 1)
    for b in range(n_bins):
        if b == n_bins - 1:
            m = (conf >= edges[b]) & (conf <= edges[b + 1])
        else:
            m = (conf >= edges[b]) & (conf < edges[b + 1])
        if m.any():
            acc = correct[m].mean(); avg_conf = conf[m].mean()
            ece += (m.sum() / n) * abs(acc - avg_conf)
            bins_out.append({'bin_lo': float(edges[b]), 'bin_hi': float(edges[b + 1]), 'n': int(m.sum()), 'accuracy': float(acc), 'confidence': float(avg_conf)})
    return {
        'nll_log_loss': nll, 'brier_multiclass': brier, 'ece_toplabel_10bin': float(ece),
        'mean_max_prob': float(conf.mean()), 'reliability_bins': bins_out,
    }


def fit_transition_matrix(y, night_ids, alpha=1.0):
    y = np.asarray(y); night_ids = np.asarray(night_ids)
    counts = np.full((NCLASS, NCLASS), float(alpha), dtype=np.float64)
    for nid in sorted(set(night_ids.tolist())):
        m = night_ids == nid
        yk = y[m]
        for a, b in zip(yk[:-1], yk[1:]):
            if 0 <= a < NCLASS and 0 <= b < NCLASS:
                counts[a, b] += 1.0
    probs = counts / counts.sum(axis=1, keepdims=True)
    return probs, counts


def viterbi_decode(log_probs, log_trans, lam=1.0):
    """log_probs: [N, C]; log_trans: [C, C] log P(prev -> cur)."""
    lp = np.asarray(log_probs, dtype=np.float64)
    N, C = lp.shape
    dp = np.empty((N, C)); back = np.zeros((N, C), dtype=np.int16)
    dp[0] = lp[0]
    lt = lam * np.asarray(log_trans, dtype=np.float64)
    for i in range(1, N):
        scores = dp[i - 1][:, None] + lt  # prev x cur
        best_prev = scores.argmax(axis=0)
        dp[i] = scores[best_prev, np.arange(C)] + lp[i]
        back[i] = best_prev
    path = np.zeros(N, dtype=np.int8)
    cur = int(dp[-1].argmax())
    for i in range(N - 1, -1, -1):
        path[i] = cur
        cur = int(back[i, cur])
    return path


def decode_dataset(log_probs, night_ids, transitions, lam=1.0):
    """Decode contiguous nights using one transition matrix or per-night dict mapping."""
    nids = np.asarray(night_ids)
    out = np.zeros(len(nids), dtype=np.int8)
    for nid in sorted(set(nids.tolist())):
        m = np.flatnonzero(nids == nid)
        T = transitions[nid] if isinstance(transitions, dict) else transitions
        lt = np.log(np.clip(T, EPS, 1.0))
        out[m] = viterbi_decode(log_probs[m], lt, lam=lam)
    return out
