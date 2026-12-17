"""Train and evaluate the Aerion v1 sleep-staging model (GBDT + Viterbi).

Protocol (frozen before touching Walch):
  * BIDSleep 1.0.1 expert EEG-derived labels: subject-wise 5-fold GroupKFold CV.
  * Candidate Apple Watch ENMO quantization schemes compared by BIDSleep CV only.
  * LightGBM configs compared by BIDSleep CV only; lambda tuned on BIDSleep CV only.
  * Final single LightGBM trained on all 47 BIDSleep subjects with per-night threshold
    jitter augmentation (+-20%, 3 copies incl. nominal), transition matrix from all
    BIDSleep labels; frozen pipeline then evaluated zero-shot on Walch SleepAccel.
  * Redmi raw files: sanity check only (never used for training/tuning).
"""
import os, sys, json, time, argparse, hashlib
from pathlib import Path
import numpy as np
from sklearn.model_selection import GroupKFold
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline
from sklearn.impute import SimpleImputer
from sklearn.preprocessing import StandardScaler
import lightgbm as lgb
import joblib

sys.path.insert(0, os.path.dirname(__file__))
import metrics as M
from dataset import assemble_bidsleep, assemble_walch, assemble_redmi

ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / 'models'; MODELS.mkdir(exist_ok=True)
REPORTS = ROOT / 'reports'; REPORTS.mkdir(exist_ok=True)
PREDDIR = ROOT / 'cache' / 'predictions'; PREDDIR.mkdir(parents=True, exist_ok=True)
RESULTS_PATH = REPORTS / 'experiment_results.json'

SCHEMES = ['redmi_quantile', 'balanced_quantile', 'mid_quantile', 'fixed_enmo']
LAMBDA_GRID = [0.0, 0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0]


def load_results():
    if RESULTS_PATH.exists():
        try:
            return json.load(open(RESULTS_PATH))
        except Exception:
            pass
    return {'meta': {}, 'schemes': {}, 'configs': {}, 'final': {}}


def save_results(res):
    tmp = str(RESULTS_PATH) + '.tmp'
    json.dump(res, open(tmp, 'w'), indent=2)
    os.replace(tmp, RESULTS_PATH)


def filter_valid(data):
    y = data['y']
    m = y >= 0
    return m


def sample_weights_balanced(y):
    y = np.asarray(y)
    counts = np.bincount(y, minlength=4).astype(float)
    counts[counts == 0] = 1.0
    w = len(y) / (4.0 * counts[y])
    return w.astype(np.float64)


def make_lgb(config, seed=42, n_jobs=4):
    subsample = config.get('subsample', 0.8)
    return lgb.LGBMClassifier(
        objective='multiclass', num_class=4,
        n_estimators=int(config['n_estimators']),
        learning_rate=float(config['learning_rate']),
        num_leaves=int(config.get('num_leaves', 31)),
        max_depth=int(config.get('max_depth', -1)),
        min_child_samples=int(config.get('min_child_samples', 50)),
        subsample=subsample, subsample_freq=1 if subsample < 1.0 else 0,
        colsample_bytree=float(config.get('colsample', 0.8)),
        reg_lambda=float(config.get('reg_lambda', 1.0)),
        reg_alpha=float(config.get('reg_alpha', 0.0)),
        n_jobs=n_jobs, random_state=seed, verbose=-1,
        force_col_wise=True,
    )


def _fold_transitions(y_tr, night_tr):
    return M.fit_transition_matrix(y_tr, night_tr, alpha=1.0)[0]


def _metrics_at_lambda(oof_probs, y, night, fold_id, fold_T, lam):
    if lam == 0.0:
        pred = oof_probs.argmax(axis=1).astype(np.int8)
    else:
        logp = np.log(np.clip(oof_probs, M.EPS, 1.0))
        nid_to_T = {}
        for f, T in fold_T.items():
            nids = set(night[fold_id == f].tolist())
            for nid in nids:
                nid_to_T[nid] = T
        pred = M.decode_dataset(logp, night, nid_to_T, lam=lam)
    return pred, M.basic_metrics(y, pred)


def fit_predict_lgb(Xtr, ytr, Xva, config, balanced=False, seed=42):
    model = make_lgb(config, seed=seed)
    fit_kwargs = {}
    if balanced:
        fit_kwargs['sample_weight'] = sample_weights_balanced(ytr)
    model.fit(Xtr, ytr, **fit_kwargs)
    probs = model.predict_proba(Xva)
    # ensure all 4 columns in class order
    if probs.shape[1] != 4:
        full = np.zeros((len(probs), 4))
        for j, c in enumerate(model.classes_):
            full[:, int(c)] = probs[:, j]
        probs = full
    return model, probs.astype(np.float64)


def run_cv_lgb(data, config, balanced=False, n_splits=5, scheme_label='', save_prefix=None,
               lambda_grid=None, verbose=True):
    m = filter_valid(data)
    X = data['X'][m]
    y = data['y'][m].astype(np.int64)
    subj = data['subject'][m]
    night = data['night'][m]
    epoch_idx = data['epoch_idx'][m]
    gkf = GroupKFold(n_splits=n_splits)
    oof = np.zeros((len(y), 4), dtype=np.float64)
    fold_id = np.full(len(y), -1, dtype=np.int8)
    fold_T = {}
    fold_subjects = {}
    fold_times = []
    for f, (tr, va) in enumerate(gkf.split(X, y, groups=subj)):
        t0 = time.time()
        model, p = fit_predict_lgb(X[tr], y[tr], X[va], config, balanced=balanced, seed=42 + f)
        oof[va] = p
        fold_id[va] = f
        T = _fold_transitions(y[tr], night[tr])
        fold_T[f] = T
        fold_subjects[str(f)] = sorted(set(subj[va].tolist()))
        dt = time.time() - t0
        fold_times.append(dt)
        if verbose:
            cm = M.basic_metrics(y[va], p.argmax(axis=1))
            print(f'  [{scheme_label}] fold {f+1}/{n_splits}: val_subj={len(fold_subjects[str(f)])} '
                  f'acc={cm["accuracy"]:.4f} kappa={cm["kappa"]:.4f} macroF1={cm["macro_f1"]:.4f} {dt:.1f}s', flush=True)
    if lambda_grid is None:
        lambda_grid = [0.0, 1.0]
    lam_results = {}
    best_lam = None; best_key = None; preds = {}
    for lam in lambda_grid:
        pred, met = _metrics_at_lambda(oof, y, night, fold_id, fold_T, lam)
        lam_results[str(lam)] = {
            'metrics': met,
            'ci': M.bootstrap_ci(y, pred, subj, n_boot=500, seed=42),
            'duration': {k: v for k, v in M.duration_metrics(y, pred, night).items() if k != 'per_night'},
            'prob': M.prob_metrics(y, oof) if lam == 0.0 else None,
        }
        preds[lam] = pred
        key = (met['kappa'], met['macro_f1'], met['accuracy'])
        if best_key is None or key > best_key:
            best_key = key; best_lam = lam
    # choose lambda by CV kappa (tie: macro F1, accuracy); lambda=0 is unsmoothed
    summary = {
        'scheme': data.get('scheme'), 'config': config, 'balanced': balanced,
        'n_rows': int(len(y)), 'n_subjects': int(len(set(subj.tolist()))),
        'n_nights': int(len(set(night.tolist()))),
        'fold_subjects': fold_subjects, 'fold_times_sec': [round(x, 2) for x in fold_times],
        'unsmoothed': lam_results['0.0']['metrics'],
        'unsmoothed_ci': lam_results['0.0']['ci'],
        'unsmoothed_duration': lam_results['0.0']['duration'],
        'unsmoothed_prob': lam_results['0.0']['prob'],
        'lambda_grid': {k: {'metrics': v['metrics'], 'ci': v['ci'], 'duration': v['duration']} for k, v in lam_results.items()},
        'best_lambda': float(best_lam),
        'best_lambda_metrics': lam_results[str(best_lam)]['metrics'],
        'best_lambda_ci': lam_results[str(best_lam)]['ci'],
        'best_lambda_duration': lam_results[str(best_lam)]['duration'],
        'oof_probs': oof, 'oof_y': y, 'oof_subject': subj, 'oof_night': night,
        'oof_epoch_idx': epoch_idx, 'fold_id': fold_id, 'fold_transitions': fold_T,
        'preds': preds,
    }
    if save_prefix:
        np.savez_compressed(PREDDIR / f'{save_prefix}_oof.npz',
                            probs=oof.astype(np.float32), y=y.astype(np.int8),
                            subject=subj.astype(str), night=night.astype(str),
                            epoch_idx=epoch_idx.astype(np.int16), fold_id=fold_id)
    return summary


def strip_arrays(summary):
    return {k: v for k, v in summary.items()
            if k not in ('oof_probs', 'oof_y', 'oof_subject', 'oof_night', 'oof_epoch_idx',
                         'fold_id', 'fold_transitions', 'preds')}


def run_cv_logreg(data, n_splits=5):
    m = filter_valid(data)
    X = data['X'][m]; y = data['y'][m].astype(np.int64); subj = data['subject'][m]; night = data['night'][m]
    gkf = GroupKFold(n_splits=n_splits)
    oof = np.zeros((len(y), 4), dtype=np.float64)
    fold_id = np.full(len(y), -1, dtype=np.int8); fold_T = {}; fold_times = []
    for f, (tr, va) in enumerate(gkf.split(X, y, groups=subj)):
        t0 = time.time()
        pipe = Pipeline([
            ('impute', SimpleImputer(strategy='median')),
            ('scale', StandardScaler()),
            ('clf', LogisticRegression(max_iter=200, solver='lbfgs', C=1.0, tol=1e-3)),
        ])
        pipe.fit(X[tr], y[tr])
        p = pipe.predict_proba(X[va])
        if p.shape[1] != 4:
            full = np.zeros((len(p), 4))
            for j, c in enumerate(pipe.named_steps['clf'].classes_):
                full[:, int(c)] = p[:, j]
            p = full
        oof[va] = p; fold_id[va] = f; fold_T[f] = _fold_transitions(y[tr], night[tr])
        dt = time.time() - t0; fold_times.append(dt)
        met = M.basic_metrics(y[va], p.argmax(axis=1))
        print(f'  [logreg] fold {f+1}/{n_splits}: acc={met["accuracy"]:.4f} kappa={met["kappa"]:.4f} '
              f'macroF1={met["macro_f1"]:.4f} {dt:.1f}s', flush=True)
    lam_results = {}
    for lam in [0.0, 1.0]:
        pred, met = _metrics_at_lambda(oof, y, night, fold_id, fold_T, lam)
        lam_results[str(lam)] = {'metrics': met, 'ci': M.bootstrap_ci(y, pred, subj, n_boot=500, seed=42),
                                 'duration': {k: v for k, v in M.duration_metrics(y, pred, night).items() if k != 'per_night'}}
    return {
        'model': 'logistic_regression', 'features': int(X.shape[1]), 'n_rows': int(len(y)),
        'fold_times_sec': [round(x, 2) for x in fold_times],
        'unsmoothed': lam_results['0.0']['metrics'],
        'unsmoothed_ci': lam_results['0.0']['ci'],
        'unsmoothed_duration': lam_results['0.0']['duration'],
        'viterbi_lam1': lam_results['1.0'],
        'prob': M.prob_metrics(y, oof),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--stage', default='all',
                    choices=['all', 'schemes', 'logreg', 'tune', 'final', 'walch'])
    ap.add_argument('--quick', action='store_true')
    args = ap.parse_args()
    res = load_results()
    res['meta'].update({
        'pipeline_version': 'aerion-sleep-v1',
        'script': 'sleep-research/scripts/train.py',
        'epoch_seconds': 60,
        'class_order': M.CLASSES,
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
    })
    save_results(res)

    fast_config = {'n_estimators': 200, 'learning_rate': 0.05, 'num_leaves': 31,
                   'min_child_samples': 50, 'subsample': 0.8, 'colsample': 0.8, 'reg_lambda': 1.0}
    default_config = {'n_estimators': 300, 'learning_rate': 0.05, 'num_leaves': 31,
                      'min_child_samples': 50, 'subsample': 0.8, 'colsample': 0.8, 'reg_lambda': 1.0}
    balanced_config = dict(default_config)
    small_config = {'n_estimators': 300, 'learning_rate': 0.05, 'num_leaves': 15,
                    'min_child_samples': 100, 'subsample': 0.8, 'colsample': 0.8, 'reg_lambda': 2.0}
    configs = {'default': default_config, 'balanced': balanced_config, 'small_balanced': small_config}

    if args.stage in ('all', 'schemes'):
        # Step 1: compare quantization schemes using a fixed fast LightGBM config and BIDSleep CV.
        if 'schemes' not in res:
            res['schemes'] = {}
        for scheme in SCHEMES:
            if scheme in res['schemes'] and not args.quick:
                print('skip existing scheme', scheme)
                continue
            print('=== scheme', scheme, flush=True)
            data = assemble_bidsleep(scheme=scheme)
            summary = run_cv_lgb(data, fast_config, balanced=False, scheme_label=scheme,
                                 lambda_grid=[0.0, 1.0], verbose=True)
            res['schemes'][scheme] = strip_arrays(summary)
            save_results(res)
        # pick best scheme by validation Viterbi (lambda=1) kappa then macro F1
        best = max(SCHEMES, key=lambda s: (
            res['schemes'][s]['lambda_grid']['1.0']['metrics']['kappa'],
            res['schemes'][s]['lambda_grid']['1.0']['metrics']['macro_f1'],
            res['schemes'][s]['lambda_grid']['1.0']['metrics']['accuracy']))
        res['selected_scheme'] = best
        save_results(res)
        print('SELECTED SCHEME', best, flush=True)

    if args.stage in ('all', 'logreg', 'tune', 'final', 'walch') and 'selected_scheme' not in res:
        raise SystemExit('No selected_scheme yet; run schemes stage first.')
    best_scheme = res.get('selected_scheme')

    if args.stage in ('all', 'logreg'):
        print('=== logistic regression baseline on', best_scheme, flush=True)
        data = assemble_bidsleep(scheme=best_scheme)
        res['logreg'] = run_cv_logreg(data)
        save_results(res)

    if args.stage in ('all', 'tune'):
        print('=== tuning LightGBM configs on', best_scheme, flush=True)
        data = assemble_bidsleep(scheme=best_scheme)
        res.setdefault('configs', {})
        for name, cfg in configs.items():
            if name in res['configs'] and not args.quick:
                print('skip existing config', name)
                continue
            balanced = (name in ('balanced', 'small_balanced'))
            print('--- config', name, 'balanced=', balanced, flush=True)
            summary = run_cv_lgb(data, cfg, balanced=balanced, scheme_label=name,
                                 lambda_grid=LAMBDA_GRID, verbose=True,
                                 save_prefix=f'bidsleep_cv_{name}' if True else None)
            res['configs'][name] = strip_arrays(summary)
            # save chosen config oof npz with clear name
            np.savez_compressed(PREDDIR / f'bidsleep_cv_{name}_oof.npz',
                                probs=summary['oof_probs'].astype(np.float32),
                                y=summary['oof_y'].astype(np.int8),
                                subject=summary['oof_subject'].astype(str),
                                night=summary['oof_night'].astype(str),
                                epoch_idx=summary['oof_epoch_idx'].astype(np.int16),
                                fold_id=summary['fold_id'])
            save_results(res)
        best_cfg_name = max(configs.keys(), key=lambda n: (
            res['configs'][n]['best_lambda_metrics']['kappa'],
            res['configs'][n]['best_lambda_metrics']['macro_f1'],
            res['configs'][n]['best_lambda_metrics']['accuracy']))
        res['selected_config_name'] = best_cfg_name
        res['selected_config'] = configs[best_cfg_name]
        res['selected_balanced'] = best_cfg_name in ('balanced', 'small_balanced')
        res['selected_lambda'] = res['configs'][best_cfg_name]['best_lambda']
        save_results(res)
        print('SELECTED CONFIG', best_cfg_name, 'lambda', res['selected_lambda'], flush=True)

    if args.stage in ('all', 'final'):
        best_cfg_name = res['selected_config_name']
        cfg = configs[best_cfg_name]
        balanced = res['selected_balanced']
        lam = float(res['selected_lambda'])
        print('=== final model: scheme', best_scheme, 'config', best_cfg_name, 'lambda', lam, flush=True)
        # Fit transition matrix on all BIDSleep labels (nominal cache labels)
        data_nom = assemble_bidsleep(scheme=best_scheme, copies=1)
        m = filter_valid(data_nom)
        T, counts = M.fit_transition_matrix(data_nom['y'][m], data_nom['night'][m], alpha=1.0)
        # Augmented training data: nominal + 2 independently jittered copies (+-20% thresholds)
        t0 = time.time()
        data_aug = assemble_bidsleep(scheme=best_scheme, jitter=0.2, copies=3, seed=123)
        ma = filter_valid(data_aug)
        Xtr = data_aug['X'][ma]; ytr = data_aug['y'][ma].astype(np.int64)
        print('final training rows', len(ytr), 'features', Xtr.shape[1], 'assembly', round(time.time()-t0, 1), 's', flush=True)
        model = make_lgb(cfg, seed=42, n_jobs=4)
        fit_kwargs = {}
        if balanced:
            fit_kwargs['sample_weight'] = sample_weights_balanced(ytr)
        t1 = time.time()
        model.fit(Xtr, ytr, **fit_kwargs)
        print('final fit time', round(time.time()-t1, 1), 's', flush=True)
        joblib.dump(model, MODELS / 'final_lgbm.joblib', compress=3)
        model.booster_.save_model(str(MODELS / 'final_lgbm.txt'))
        meta = {
            'pipeline_version': 'aerion-sleep-v1',
            'scheme': best_scheme,
            'quantile_levels': __import__('features').QUANTILE_SCHEMES.get(best_scheme),
            'epoch_seconds': 60,
            'classes': M.CLASSES,
            'aerion_stage_codes': {'Wake': 5, 'Light': 3, 'Deep': 2, 'REM': 4},
            'feature_names': data_nom['feature_names'],
            'config': cfg, 'balanced': bool(balanced),
            'transition_matrix': T.tolist(),
            'transition_counts_laplace': counts.tolist(),
            'lambda': lam,
            'training_augmentation': {'copies': 3, 'jitter_frac': 0.2, 'seed': 123,
                                      'note': 'copy 0 nominal; copies 1-2 independent per-night threshold jitter +-20%'},
            'n_training_rows_including_aug': int(len(ytr)),
            'bidsleep_archive_sha256': '861bdbf0b33a1e0266e5178d30535f24c6177e304c7cdb811f3b3a66ddb37174',
            'walch_archive_sha256': 'f0c1345070823a21e2bcc23a0a2f0cd82b85add5fc7797713dd7ab64a224ff8a',
            'final_training_completed_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        }
        json.dump(meta, open(MODELS / 'model_meta.json', 'w'), indent=2)
        res['final']['trained'] = {
            'scheme': best_scheme, 'config_name': best_cfg_name,
            'config': cfg, 'balanced': bool(balanced), 'lambda': lam,
            'feature_count': len(data_nom['feature_names']),
            'n_training_rows_augmented': int(len(ytr)),
            'transition_matrix': T.tolist(),
            'transition_counts_laplace': counts.tolist(),
            'model_file': 'models/final_lgbm.txt',
            'train_fit_seconds': round(time.time() - t1, 1),
        }
        save_results(res)

    if args.stage in ('all', 'walch'):
        if not (MODELS / 'final_lgbm.joblib').exists():
            raise SystemExit('No final model; run final stage first.')
        print('=== external zero-shot evaluation on Walch SleepAccel', flush=True)
        model = joblib.load(MODELS / 'final_lgbm.joblib')
        meta = json.load(open(MODELS / 'model_meta.json'))
        T = np.array(meta['transition_matrix'], dtype=np.float64)
        lam = float(meta['lambda'])
        data = assemble_walch(scheme=meta['scheme'], jitter=0.0)
        m = filter_valid(data)
        X = data['X'][m]; y = data['y'][m].astype(np.int64)
        subj = data['subject'][m]; night = data['night'][m]; epoch_idx = data['epoch_idx'][m]
        probs = model.predict_proba(X)
        if probs.shape[1] != 4:
            full = np.zeros((len(probs), 4))
            for j, c in enumerate(model.classes_):
                full[:, int(c)] = probs[:, j]
            probs = full
        probs = probs.astype(np.float64)
        logp = np.log(np.clip(probs, M.EPS, 1.0))
        res['final'].setdefault('walch', {})
        for label, lam_val in [('unsmoothed', 0.0), ('viterbi', lam)]:
            if lam_val == 0.0:
                pred = probs.argmax(axis=1).astype(np.int8)
            else:
                pred = M.decode_dataset(logp, night, T, lam=lam_val)
            cm = M.basic_metrics(y, pred)
            dur = M.duration_metrics(y, pred, night)
            res['final']['walch'][label] = {
                'lambda': float(lam_val),
                'metrics': cm,
                'ci': M.bootstrap_ci(y, pred, subj, n_boot=1000, seed=42),
                'duration': {k: v for k, v in dur.items() if k != 'per_night'},
                'duration_ci': M.bootstrap_duration_ci(y, pred, night, subj, n_boot=1000, seed=43),
                'per_subject': M.per_subject_metrics(y, pred, subj),
                'prob': M.prob_metrics(y, probs) if label == 'unsmoothed' else None,
            }
            print(label, 'acc', round(cm['accuracy'], 4), 'kappa', round(cm['kappa'], 4),
                  'macroF1', round(cm['macro_f1'], 4), 'wakeSens', round(cm['wake_sensitivity'], 4), flush=True)
            np.savez_compressed(PREDDIR / f'walch_{label}.npz',
                                probs=probs.astype(np.float32), y=y.astype(np.int8),
                                pred=pred.astype(np.int8), subject=subj.astype(str),
                                night=night.astype(str), epoch_idx=epoch_idx.astype(np.int16))
        save_results(res)


if __name__ == '__main__':
    main()
