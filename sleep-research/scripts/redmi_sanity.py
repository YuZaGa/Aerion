"""Redmi sanity check: run the frozen BIDSleep-trained model on local Redmi raw files.

This is NOT validation truth: Redmi files have no PSG labels.  Results are compared
against the current local Xiaomi-derived engine / Mi Fitness summaries only as a
behavioral sanity check (realistic awake/efficiency, stage ratios, cycles).
"""
import os, sys, json, time
from pathlib import Path
import numpy as np
import joblib

sys.path.insert(0, os.path.dirname(__file__))
import metrics as M
from dataset import assemble_redmi

ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / 'models'
REPORTS = ROOT / 'reports'

# Reference totals from local Xiaomi test engine / Mi Fitness logs (consumer reference, not PSG).
XIAOMI_REF = {
    'redmi_dec14_night': {'deep': 143, 'light': 219, 'rem': 77, 'awake': 2, 'in_bed': 441},
    'redmi_dec15_night': {'deep': 116, 'light': 131, 'rem': 97, 'awake': 0, 'in_bed': 344},
    'redmi_dec17_night': {'deep': 95, 'light': 101, 'rem': 67, 'awake': 0, 'in_bed': 263},
    'redmi_dec17_nap_tablet': {'deep': 0, 'light': 27, 'rem': 0, 'awake': 1, 'in_bed': 28},
    'redmi_dec17_nap_sync': {'deep': 0, 'light': 27, 'rem': 0, 'awake': 1, 'in_bed': 28},
}


def main():
    meta = json.load(open(MODELS / 'model_meta.json'))
    model = joblib.load(MODELS / 'final_lgbm.joblib')
    T = np.array(meta['transition_matrix'], dtype=np.float64)
    lam = float(meta['lambda'])
    data = assemble_redmi()
    X = data['X']
    probs = model.predict_proba(X)
    if probs.shape[1] != 4:
        full = np.zeros((len(probs), 4))
        for j, c in enumerate(model.classes_):
            full[:, int(c)] = probs[:, j]
        probs = full
    probs = probs.astype(np.float64)
    logp = np.log(np.clip(probs, M.EPS, 1.0))
    pred = M.decode_dataset(logp, data['night'], T, lam=lam)
    argmax = probs.argmax(axis=1)
    out = {
        'note': 'Sanity check only; Redmi raw files have no PSG labels. Not used for tuning.',
        'lambda': lam,
        'reference_is_xiaomi_not_truth': True,
        'nights': {},
    }
    for name, s, e, _, _ in data['offsets']:
        p = pred[s:e]
        a = argmax[s:e]
        counts = {c: int((p == i).sum()) for i, c in enumerate(M.CLASSES)}
        counts_arg = {c: int((a == i).sum()) for i, c in enumerate(M.CLASSES)}
        in_bed = int(e - s)
        tst = in_bed - counts['Wake']
        eff = tst / in_bed if in_bed else float('nan')
        out['nights'][name] = {
            'in_bed_min': in_bed,
            'viterbi_minutes': counts,
            'argmax_minutes': counts_arg,
            'tst_min': tst,
            'sleep_efficiency': round(eff, 4),
            'viterbi_stage_classes': p.tolist(),
            'viterbi_aerion_codes': [int(meta['aerion_stage_codes'][M.CLASSES[i]]) for i in p],
            'argmax_stage_classes': a.tolist(),
            'probs_mean': probs[s:e].mean(axis=0).round(4).tolist(),
            'xiaomi_reference_minutes': XIAOMI_REF.get(name),
        }
        # compressed run-length timeline for readability
        runs = []
        start = 0
        for i in range(1, len(p) + 1):
            if i == len(p) or p[i] != p[start]:
                runs.append({'start_min': int(start), 'minutes': int(i - start), 'stage': M.CLASSES[int(p[start])]})
                start = i
        out['nights'][name]['viterbi_runs'] = runs
    json.dump(out, open(REPORTS / 'redmi_sanity.json', 'w'), indent=2)
    # Save full prediction arrays for reproducibility
    np.savez_compressed(ROOT / 'cache' / 'predictions' / 'redmi_predictions.npz',
                        probs=probs.astype(np.float32), pred=pred.astype(np.int8),
                        argmax=argmax.astype(np.int8), night=data['night'].astype(str),
                        epoch_idx=data['epoch_idx'].astype(np.int16))
    print(f"{'night':28s} {'bed':>4s}  {'model D/L/R/W':>20s}  {'TST':>4s} {'eff':>6s}  {'xiaomi D/L/R/W':>17s}")
    for name, v in out['nights'].items():
        vm = v['viterbi_minutes']
        x = v['xiaomi_reference_minutes']
        print(f"{name:28s} {v['in_bed_min']:4d}  "
              f"{vm['Deep']:4d}/{vm['Light']:3d}/{vm['REM']:3d}/{vm['Wake']:3d}  "
              f"{v['tst_min']:4d} {v['sleep_efficiency']*100:5.1f}%  "
              f"{x['deep']:4d}/{x['light']:3d}/{x['rem']:3d}/{x['awake']:3d}")
    print('wrote', REPORTS / 'redmi_sanity.json')


if __name__ == '__main__':
    main()
