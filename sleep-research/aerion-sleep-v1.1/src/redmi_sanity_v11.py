"""Real Redmi sanity check for v1.1 (UNVALIDATED - no PSG ground truth), side-by-side with v1."""
import os, sys, json, time
from pathlib import Path
import numpy as np
import joblib

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
import metrics as M
from features import build_features

RES = EXP / 'reports'
MODELS = EXP / 'models'


def main():
    meta = json.load(open(MODELS / 'v1_1_model_meta.json'))
    model = joblib.load(MODELS / 'v1_1_final_lgbm.joblib')
    T = np.array(meta['transition_matrix'], dtype=np.float64); lam = float(meta['lambda'])
    rlist = json.load(open(ROOT / 'reports' / 'redmi_cache_meta.json'))
    out = {'note': 'UNVALIDATED sanity check only; Redmi raw recordings have no PSG labels. Not used for tuning.', 'nights': {}}
    for m in rlist:
        name = m['name']
        z = np.load(ROOT / 'cache' / 'redmi' / f'{name}.npz')
        N = int(m['window_min'])
        X, names = build_features(z['motion_bucket'], z['hr_t'], z['hr_v'], N)
        assert names == meta['feature_names']
        probs = model.predict_proba(X)
        if probs.shape[1] != 4:
            full = np.zeros((len(probs), 4))
            for j, c in enumerate(model.classes_): full[:, int(c)] = probs[:, j]
            probs = full
        probs = probs.astype(np.float64)
        pred = M.decode_dataset(np.log(np.clip(probs, M.EPS, 1.0)), np.array([name] * N, dtype=object), T, lam=lam)
        cnt = {c: int((pred == i).sum()) for i, c in enumerate(['Wake', 'Light', 'Deep', 'REM'])}
        tst = int(N - cnt['Wake']); eff = tst / N if N else float('nan')
        out['nights'][name] = {'in_bed_min': N, 'viterbi_minutes': cnt, 'tst_min': tst,
                               'sleep_efficiency': round(eff, 4),
                               'viterbi_stage_classes': pred.tolist(),
                               'viterbi_aerion_codes': [int(meta['aerion_stage_codes'][['Wake','Light','Deep','REM'][i]]) for i in pred],
                               'probs_mean': probs.mean(axis=0).round(4).tolist()}
        # add v1 from frozen v1 sanity JSON if present
        v1_s = json.load(open(ROOT / 'reports' / 'redmi_sanity.json'))
        if name in v1_s.get('nights', {}):
            out['nights'][name]['v1_minutes'] = v1_s['nights'][name]['viterbi_minutes']
            out['nights'][name]['xiaomi_reference_minutes'] = v1_s['nights'][name].get('xiaomi_reference_minutes')
    json.dump(out, open(RES / 'redmi_sanity_v1_1.json', 'w'), indent=2)
    print(f"{'night':28s} {'bed':>4s} {'v1 D/L/R/W':>16s} {'v1.1 D/L/R/W':>17s} {'v1.1 TST':>8s} {'eff':>6s}")
    for n, v in out['nights'].items():
        v1 = v.get('v1_minutes') or {}
        c = v['viterbi_minutes']
        print(f"{n:28s} {v['in_bed_min']:4d} {str(v1.get('Deep','-'))+'/'+str(v1.get('Light','-'))+'/'+str(v1.get('REM','-'))+'/'+str(v1.get('Wake','-')):>16s} "
              f"{c['Deep']}/{c['Light']}/{c['REM']}/{c['Wake']:>12d} {v['tst_min']:8d} {v['sleep_efficiency']*100:5.1f}%")


if __name__ == '__main__':
    main()
