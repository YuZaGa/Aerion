"""Experiments 1 & 2: BIDSleep-only 5-fold subject-wise GroupKFold CV.

Grid: quantization scheme {fixed_enmo, redmi_quantile} x class weighting
{unweighted, sqrt (sqrt(N/(K*n_c))), balanced (N/(K*n_c))}.
All fold models train on copies 0 (nominal) + 1,2 (+-20% per-night threshold jitter, seed 123),
same v1 subject folds (verified from frozen v1 OOF fold_ids), same v1 selected LightGBM config
(300 trees, lr 0.05, 31 leaves, min_child_samples 50, subsample .8, colsample .8, reg_lambda 1.0).
Lambda re-swept on BIDSleep OOF only: [0,0.25,0.5,0.75,1,1.25,1.5,2].
Model selection uses BIDSleep OOF only: max Viterbi kappa (tie macro F1, accuracy).
"""
import os, sys, json, time, argparse
from pathlib import Path
import numpy as np
import lightgbm as lgb

ROOT = Path(__file__).resolve().parents[2]   # sleep-research
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
import metrics as M
import v11_eval as E

SCHEMES = ['fixed_enmo', 'redmi_quantile']
WEIGHTS = ['unweighted', 'sqrt', 'balanced']
LAMBDAS = [0.0, 0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0]
CONFIG = {'n_estimators': 300, 'learning_rate': 0.05, 'num_leaves': 31,
          'min_child_samples': 50, 'subsample': 0.8, 'colsample': 0.8, 'reg_lambda': 1.0}
SEEDS = {'jitter_seed': 123, 'jitter_frac': 0.2, 'lgb_fold_seed_base': 42, 'n_jobs': 8}
FEAT = EXP / 'cache' / 'features'
PRED = EXP / 'cache' / 'predictions'
RES = EXP / 'reports'


def load_meta():
    z = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
    return z['y'].astype(np.int64), z['subject'].astype(str), z['night'].astype(str), z['epoch_idx'].astype(np.int16), z['fold_id'].astype(np.int8)


def weights_for(y, kind):
    if kind == 'unweighted':
        return None
    counts = np.bincount(y, minlength=4).astype(np.float64)
    N = len(y); K = 4
    if kind == 'sqrt':
        wc = np.sqrt(N / (K * counts))
    elif kind == 'balanced':
        wc = N / (K * counts)
    else:
        raise ValueError(kind)
    return wc[y].astype(np.float64)


def fit_lgb(X, y, kind, seed):
    model = lgb.LGBMClassifier(
        objective='multiclass', num_class=4, n_estimators=CONFIG['n_estimators'],
        learning_rate=CONFIG['learning_rate'], num_leaves=CONFIG['num_leaves'],
        min_child_samples=CONFIG['min_child_samples'], subsample=CONFIG['subsample'],
        subsample_freq=1, colsample_bytree=CONFIG['colsample'], reg_lambda=CONFIG['reg_lambda'],
        n_jobs=SEEDS['n_jobs'], random_state=seed, verbose=-1, force_col_wise=True)
    kw = {}
    sw = weights_for(y, kind)
    if sw is not None:
        kw['sample_weight'] = sw
    model.fit(X, y, **kw)
    return model


def decode_lambda(probs, y, night, fold_id, fold_T, lam):
    if lam == 0.0:
        return probs.argmax(axis=1).astype(np.int8)
    logp = np.log(np.clip(probs, M.EPS, 1.0))
    nid_T = {}
    for f, T in fold_T.items():
        for nid in set(night[fold_id == f].tolist()):
            nid_T[nid] = T
    return M.decode_dataset(logp, night, nid_T, lam=lam)


def run_condition(scheme, weight):
    t_dir = time.time()
    y, subj, night, ep, fold_id = load_meta()
    X0 = np.load(FEAT / f'bidsleep_{scheme}_copy0.npy', mmap_mode='r')
    X1 = np.load(FEAT / f'bidsleep_{scheme}_copy1.npy', mmap_mode='r')
    X2 = np.load(FEAT / f'bidsleep_{scheme}_copy2.npy', mmap_mode='r')
    oof = np.zeros((len(y), 4), dtype=np.float64)
    fold_T = {}
    fold_subjects = {}
    fold_times = []
    fold_ids = sorted(set(fold_id.tolist()))
    for f in fold_ids:
        t0 = time.time()
        tr = np.flatnonzero(fold_id != f)
        va = np.flatnonzero(fold_id == f)
        # stack 3 copies for training folds (copies 0 nominal, 1-2 jittered +-20%)
        Xtr = np.concatenate([np.asarray(X0[tr]), np.asarray(X1[tr]), np.asarray(X2[tr])], axis=0)
        ytr = np.concatenate([y[tr], y[tr], y[tr]])
        model = fit_lgb(Xtr, ytr, weight, seed=SEEDS['lgb_fold_seed_base'] + int(f))
        Xva = np.asarray(X0[va])
        p = model.predict_proba(Xva)
        if p.shape[1] != 4:
            full = np.zeros((len(p), 4))
            for j, c in enumerate(model.classes_): full[:, int(c)] = p[:, j]
            p = full
        oof[va] = p
        # transition matrix from nominal training-fold labels only
        T, _ = M.fit_transition_matrix(y[tr], night[tr], alpha=1.0)
        fold_T[int(f)] = T
        fold_subjects[str(int(f))] = sorted(set(subj[va].tolist()))
        dt = time.time() - t0
        fold_times.append(dt)
        met = M.basic_metrics(y[va], p.argmax(axis=1))
        print(f'[{scheme}/{weight}] fold {f+1}/5 val_subj={len(fold_subjects[str(int(f))])} '
              f'acc={met["accuracy"]:.4f} kappa={met["kappa"]:.4f} {dt:.1f}s', flush=True)
    # lambda sweep on OOF only
    grid = {}
    best_lam = None; best_key = None; best_pred = None
    for lam in LAMBDAS:
        pred = decode_lambda(oof, y, night, fold_id, fold_T, lam)
        met = M.basic_metrics(y, pred)
        ci = M.bootstrap_ci(y, pred, subj, n_boot=500, seed=42)
        dur = {k: v for k, v in E.per_stage_duration_metrics(y, pred, night).items() if k != 'per_night'}
        grid[str(lam)] = {'metrics': met, 'ci': ci, 'duration': dur}
        key = (met['kappa'], met['macro_f1'], met['accuracy'])
        if best_key is None or key > best_key:
            best_key = key; best_lam = float(lam); best_pred = pred
    np.savez_compressed(PRED / f'oof_{scheme}_{weight}.npz',
                        probs=oof.astype(np.float32), pred_best=best_pred.astype(np.int8),
                        y=y.astype(np.int8), subject=subj.astype(str), night=night.astype(str),
                        epoch_idx=ep.astype(np.int16), fold_id=fold_id)
    res = {
        'condition': f'{scheme}__{weight}', 'scheme': scheme, 'weight': weight,
        'config': CONFIG, 'seeds': SEEDS, 'training_copies': {'copies': 3, 'jitter_frac': 0.2, 'seed': 123},
        'n_rows_valid': int(len(y)), 'n_training_rows_per_fold_full': int(len(y) * 3 * 0.8),
        'n_subjects': int(len(set(subj.tolist()))), 'n_nights': int(len(set(night.tolist()))),
        'fold_subjects': fold_subjects, 'fold_times_sec': [round(x, 2) for x in fold_times],
        'lambda_grid': grid, 'best_lambda': best_lam,
        'unsmoothed_metrics': grid['0.0']['metrics'],
        'best_metrics': grid[str(best_lam)]['metrics'],
        'best_ci': grid[str(best_lam)]['ci'],
        'best_duration': grid[str(best_lam)]['duration'],
        'lambda_sweep_ran_on': 'BIDSleep OOF predictions only',
        'total_condition_sec': round(time.time() - t_dir, 1),
    }
    json.dump(res, open(RES / f'cv_{scheme}_{weight}.json', 'w'), indent=2)
    print(f'DONE [{scheme}/{weight}] best_lam={best_lam} kappa={res["best_metrics"]["kappa"]:.4f} '
          f'acc={res["best_metrics"]["accuracy"]:.4f} total={time.time()-t_dir:.1f}s', flush=True)
    return res


def select_model():
    results = {}
    for s in SCHEMES:
        for w in WEIGHTS:
            p = RES / f'cv_{s}_{w}.json'
            if p.exists(): results[f'{s}__{w}'] = json.load(open(p))
    if len(results) != 6:
        raise RuntimeError(f'expected 6 conditions, found {list(results)}')
    # BIDSleep-only selection: max OOF Viterbi kappa (tie macro F1, accuracy)
    ranked = sorted(results.items(), key=lambda kv: (
        kv[1]['best_metrics']['kappa'], kv[1]['best_metrics']['macro_f1'], kv[1]['best_metrics']['accuracy']), reverse=True)
    best_name, best = ranked[0]
    selection = {
        'selection_data': 'BIDSleep 5-fold subject-wise CV OOF only (Walch not used)',
        'selection_rule': 'highest OOF Viterbi kappa; tie-break macro F1 then accuracy',
        'ranking': [{'condition': k, 'scheme': v['scheme'], 'weight': v['weight'], 'best_lambda': v['best_lambda'],
                     'kappa': v['best_metrics']['kappa'], 'macro_f1': v['best_metrics']['macro_f1'],
                     'accuracy': v['best_metrics']['accuracy'], 'wake_sensitivity': v['best_metrics']['wake_sensitivity'],
                     'light_recall': v['best_metrics']['per_class']['Light']['recall_sensitivity'],
                     'deep_bias': v['best_duration']['deep']['bias_mean_err'],
                     'rem_bias': v['best_duration']['rem']['bias_mean_err']} for k, v in ranked],
        'selected_condition': best_name, 'selected_scheme': best['scheme'], 'selected_weight': best['weight'],
        'selected_lambda': best['best_lambda'], 'selected_best_metrics': best['best_metrics'],
    }
    json.dump(selection, open(RES / 'model_selection.json', 'w'), indent=2)
    print('SELECTED', best_name, 'lambda', best['best_lambda'], 'kappa', best['best_metrics']['kappa'])
    return selection


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--only', default='')
    ap.add_argument('--select', action='store_true')
    args = ap.parse_args()
    if args.only:
        s, w = args.only.split('__')
        run_condition(s, w)
    elif args.select:
        select_model()
    else:
        for s in SCHEMES:
            for w in WEIGHTS:
                if (RES / f'cv_{s}_{w}.json').exists():
                    print('skip existing', s, w); continue
                run_condition(s, w)
        select_model()
