"""Short-session sleep/wake-only fallback contract and evaluation helpers."""
import numpy as np
import metrics as M

LIGHT = 3
AWAKE = 5


def fallback_output_from_probabilities(probs_wake):
    """Return the standardized fallback output structure.

    probs_wake: array shape [N, 2] with columns [p_sleep, p_wake] (or [N] p_wake).
    Only Light (3) or Awake (5) are emitted; four-stage estimates are explicitly marked unavailable.
    """
    p = np.asarray(probs_wake, dtype=np.float64)
    if p.ndim == 1:
        p = np.stack([1.0 - p, p], axis=1)
    pred_wake = p[:, 1] > p[:, 0]
    stages = np.where(pred_wake, AWAKE, LIGHT).astype(int)
    assert set(np.unique(stages).tolist()).issubset({LIGHT, AWAKE}), 'fallback emitted Deep/REM'
    return {
        'stage_estimates_available': False,
        'fallback_used': True,
        'fallback_type': 'sleep_wake_only',
        'available_stages': [LIGHT, AWAKE],
        'unavailable_stages': ['Deep', 'REM'],
        'stages': stages.tolist(),
        'probabilities': p.tolist(),
        'note': 'Four-stage estimates unavailable for short session; only Light (3) or Awake (5) emitted.',
    }


def binary_metrics(y_true_wake, pred_wake):
    y = np.asarray(y_true_wake).astype(int); p = np.asarray(pred_wake).astype(int)
    cm = np.zeros((2, 2), dtype=int)  # rows true [sleep(0), wake(1)], cols pred
    for t, q in zip(y, p): cm[t, q] += 1
    total = int(cm.sum())
    if total == 0:
        return {}
    acc = float(np.trace(cm) / total)
    row = cm.sum(axis=1); col = cm.sum(axis=0)
    pe = float((row * col).sum() / (total * total))
    kappa = (acc - pe) / (1 - pe) if abs(1 - pe) > 1e-12 else 0.0
    rec = np.divide(np.diag(cm), row, out=np.zeros(2), where=row > 0)
    prec = np.divide(np.diag(cm), col, out=np.zeros(2), where=col > 0)
    f1 = np.divide(2 * prec * rec, prec + rec, out=np.zeros(2), where=(prec + rec) > 0)
    spec = np.divide(total - row - np.diag(cm) - (col - np.diag(cm)) + np.diag(cm), total - row,
                     out=np.zeros(2), where=(total - row) > 0)
    return {
        'n_epochs': total,
        'accuracy': acc,
        'kappa': float(kappa),
        'macro_f1': float(np.mean(f1)),
        'weighted_f1': float((f1 * row).sum() / total),
        'sleep_sensitivity': float(rec[0]),
        'wake_sensitivity': float(rec[1]),
        'sleep_specificity': float(spec[0]),
        'wake_specificity': float(spec[1]),
        'sleep_precision': float(prec[0]),
        'wake_precision': float(prec[1]),
        'sleep_f1': float(f1[0]),
        'wake_f1': float(f1[1]),
        'confusion_matrix_2x2': cm.tolist(),
        'classes': ['Sleep(Light)', 'Wake'],
    }


def binary_bootstrap_ci(y_true_wake, pred_wake, subjects, n_boot=1000, seed=42):
    y = np.asarray(y_true_wake).astype(int); p = np.asarray(pred_wake).astype(int); s = np.asarray(subjects)
    uniq = sorted(set(s.tolist()))
    cms = []
    for u in uniq:
        m = s == u
        cm = np.zeros((2, 2), dtype=np.int64)
        for t, q in zip(y[m], p[m]): cm[t, q] += 1
        cms.append(cm)
    cms = np.stack(cms)
    rng = np.random.default_rng(seed)
    keys = ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'wake_specificity', 'sleep_sensitivity', 'sleep_specificity']
    vals = {k: [] for k in keys}
    for _ in range(n_boot):
        idx = rng.integers(0, len(uniq), size=len(uniq))
        cm = cms[idx].sum(axis=0)
        tp = np.diag(cm); total = cm.sum(); row = cm.sum(axis=1)
        if total == 0: continue
        acc = tp.sum() / total; pe = (row * cm.sum(axis=0)).sum() / (total * total)
        kap = (acc - pe) / (1 - pe) if abs(1 - pe) > 1e-12 else 0.0
        rec = tp / np.maximum(row, 1); prec = tp / np.maximum(cm.sum(axis=0), 1)
        f1 = 2 * prec * rec / np.maximum(prec + rec, 1e-12)
        spec = np.array([cm[0, 0] / max(row[0], 1), cm[1, 1] / max(row[1], 1)])  # sleep spec=TPR sleep; wake spec=specificity
        # correct specificity per class = TN/(TN+FP)
        spec[0] = cm[0, 0] / max(cm[0, 0] + cm[1, 0], 1)  # sleep specificity: true sleep predicted sleep / all pred sleep? wait TN=sleep predicted sleep among true sleep = specificity of wake class? use standard: class 1 wake specificity = TN/(TN+FP)=cm[0,0]/(cm[0,0]+cm[1,0]? no)
        # Standard: for Wake class positive: TP=cm[1,1], FN=cm[1,0], TN=cm[0,0], FP=cm[0,1]
        # Wake specificity = TN/(TN+FP)=cm[0,0]/(cm[0,0]+cm[0,1]) = sleep recall.
        # Sleep specificity = cm[1,1]/(cm[1,1]+cm[1,0]) = wake recall.
        spec_wake = cm[0, 0] / max(cm[0, 0] + cm[0, 1], 1)
        spec_sleep = cm[1, 1] / max(cm[1, 1] + cm[1, 0], 1)
        out = {'accuracy': acc, 'kappa': kap, 'macro_f1': float(np.mean(f1)),
               'wake_sensitivity': float(rec[1]), 'wake_specificity': float(spec_wake),
               'sleep_sensitivity': float(rec[0]), 'sleep_specificity': float(spec_sleep)}
        for k in keys: vals[k].append(out[k])
    point = binary_metrics(y, p)
    res = {}
    for k in keys:
        arr = np.array(vals[k])
        res[k] = {'point': float(point[k]), 'lo': float(np.percentile(arr, 2.5)), 'hi': float(np.percentile(arr, 97.5))}
    res['n_subjects'] = len(uniq); res['n_bootstrap'] = n_boot
    return res
