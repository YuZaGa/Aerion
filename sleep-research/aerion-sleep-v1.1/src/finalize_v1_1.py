"""Train frozen final v1.1 model from BIDSleep-selected config, evaluate Walch zero-shot,
and build strict apples-to-apples v1 vs v1.1 comparison on identical keys/folds/labels."""
import os, sys, json, time, zlib
from pathlib import Path
import numpy as np
import lightgbm as lgb
import joblib

ROOT = Path(__file__).resolve().parents[2]   # sleep-research
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
import metrics as M
import v11_eval as E
from run_cv_experiments import CONFIG, SEEDS, weights_for

FEAT = EXP / 'cache' / 'features'
PRED = EXP / 'cache' / 'predictions'
RES = EXP / 'reports'
MODELS = EXP / 'models'


def decode_oof_v1(y, night, fold_id, probs, lam=0.5):
    fold_T = {}
    for f in sorted(set(fold_id.tolist())):
        tr = fold_id != f
        T, _ = M.fit_transition_matrix(y[tr], night[tr], alpha=1.0)
        fold_T[int(f)] = T
    logp = np.log(np.clip(probs.astype(np.float64), M.EPS, 1.0))
    # decode row order contiguous by night? v1 rows ordered by night; decode_dataset handles arbitrary mask groups
    nid_T = {}
    for f, T in fold_T.items():
        nids = set(night[fold_id == f].tolist())
        for nid in nids: nid_T[nid] = T
    return M.decode_dataset(logp, night, nid_T, lam=lam)


def main():
    sel = json.load(open(RES / 'model_selection.json'))
    scheme = sel['selected_scheme']; weight = sel['selected_weight']; lam = float(sel['selected_lambda'])
    print('selected', scheme, weight, lam)
    meta = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
    y = meta['y'].astype(np.int64); subj = meta['subject'].astype(str); night = meta['night'].astype(str)
    ep = meta['epoch_idx'].astype(np.int16); fold_id = meta['fold_id'].astype(np.int8)
    Xs = [np.load(FEAT / f'bidsleep_{scheme}_copy{c}.npy') for c in [0, 1, 2]]
    Xtr = np.concatenate(Xs, axis=0)
    ytr = np.concatenate([y, y, y])
    # final model train on all BIDSleep subjects, copies 0-2 (+-20% jitter copies 1-2, seed 123)
    t0 = time.time()
    model = lgb.LGBMClassifier(
        objective='multiclass', num_class=4, n_estimators=CONFIG['n_estimators'],
        learning_rate=CONFIG['learning_rate'], num_leaves=CONFIG['num_leaves'],
        min_child_samples=CONFIG['min_child_samples'], subsample=CONFIG['subsample'],
        subsample_freq=1, colsample_bytree=CONFIG['colsample'], reg_lambda=CONFIG['reg_lambda'],
        n_jobs=SEEDS['n_jobs'], random_state=42, verbose=-1, force_col_wise=True)
    kw = {}
    sw = weights_for(ytr, weight)
    if sw is not None: kw['sample_weight'] = sw
    model.fit(Xtr, ytr, **kw)
    fit_sec = time.time() - t0
    print('final fit sec', round(fit_sec, 1), 'rows', len(ytr))
    joblib.dump(model, MODELS / 'v1_1_final_lgbm.joblib', compress=3)
    model.booster_.save_model(str(MODELS / 'v1_1_final_lgbm.txt'))
    T_final, counts = M.fit_transition_matrix(y, night, alpha=1.0)
    feature_names = json.load(open(RES / 'feature_schema.json'))['feature_names']
    model_meta = {
        'pipeline_version': 'aerion-sleep-v1.1',
        'scheme': scheme, 'weighting': weight, 'lambda': lam,
        'config': CONFIG, 'seeds': SEEDS, 'training_copies': 3, 'jitter_frac': 0.2, 'jitter_seed': 123,
        'classes': E.CLASSES,
        'class_order': {'Wake': 0, 'Light': 1, 'Deep': 2, 'REM': 3},
        'aerion_stage_codes': {'Wake': 5, 'Light': 3, 'Deep': 2, 'REM': 4},
        'feature_names': feature_names,
        'n_training_rows_augmented': int(len(ytr)),
        'n_training_epochs_nominal': int(len(y)),
        'transition_matrix': T_final.tolist(),
        'transition_counts_laplace': counts.tolist(),
        'final_fit_seconds': round(fit_sec, 1),
        'trained_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'model_selection_source': 'BIDSleep OOF only - see reports/model_selection.json',
    }
    json.dump(model_meta, open(MODELS / 'v1_1_model_meta.json', 'w'), indent=2)

    # ---------------- Walch zero-shot ----------------
    wmeta = np.load(FEAT / 'walch_valid_meta.npz', allow_pickle=True)
    wy = wmeta['y'].astype(np.int64); wsub = wmeta['subject'].astype(str); wnight = wmeta['night'].astype(str)
    wep = wmeta['epoch_idx'].astype(np.int16)
    Xw = np.load(FEAT / f'walch_{scheme}.npy')
    t1 = time.time()
    wp = model.predict_proba(Xw)
    if wp.shape[1] != 4:
        full = np.zeros((len(wp), 4))
        for j, c in enumerate(model.classes_): full[:, int(c)] = wp[:, j]
        wp = full
    wp = wp.astype(np.float64)
    w_pred = M.decode_dataset(np.log(np.clip(wp, M.EPS, 1.0)), wnight, T_final, lam=lam)
    walch_infer_sec = time.time() - t1
    # v1 frozen predictions: saved final-model Walch probs/preds (read-only)
    v1w_probs = np.load(ROOT / 'cache' / 'predictions' / 'walch_unsmoothed.npz', allow_pickle=True)
    v1w_vit = np.load(ROOT / 'cache' / 'predictions' / 'walch_viterbi.npz', allow_pickle=True)
    v1_wy = v1w_probs['y'].astype(np.int64); v1_wsub = v1w_probs['subject'].astype(str)
    v1_wnight = v1w_probs['night'].astype(str); v1_wep = v1w_probs['epoch_idx'].astype(np.int16)
    ok_v1 = v1_wy >= 0
    # verify same keys/labels/order
    if not (np.array_equal(wy, v1_wy[ok_v1]) and np.array_equal(wsub, v1_wsub[ok_v1]) and
            np.array_equal(wnight, v1_wnight[ok_v1]) and np.array_equal(wep, v1_wep[ok_v1])):
        raise RuntimeError('Walch v1/v1.1 sample sets differ')
    v1_wpred = v1w_vit['pred'].astype(np.int8)[ok_v1]
    v1_wprobs = v1w_probs['probs'].astype(np.float64)
    # verify v1 saved pred matches v1 lambda=0.5 decode? (sanity)
    print('Walch common epochs', len(wy), 'nights', len(set(wnight)), 'subjects', len(set(wsub)))
    eval_v1_w = E.eval_predictions(wy, v1_wpred, wsub, wnight)
    eval_v11_w = E.eval_predictions(wy, w_pred, wsub, wnight, probs=wp)
    paired_w = E.paired_bootstrap(wy, v1_wpred, w_pred, wsub, wnight, n_boot=1000, seed=2026)
    np.savez_compressed(PRED / 'walch_v1_1_predictions.npz', probs=wp.astype(np.float32), pred=w_pred.astype(np.int8),
                        y=wy.astype(np.int8), subject=wsub.astype(str), night=wnight.astype(str), epoch_idx=wep)

    # ---------------- BIDSleep CV v1 frozen vs v1.1 selected ----------------
    v1o = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    v1_y = v1o['y'].astype(np.int64); v1_sub = v1o['subject'].astype(str); v1_night = v1o['night'].astype(str)
    v1_ep = v1o['epoch_idx'].astype(np.int16); v1_fold = v1o['fold_id'].astype(np.int8)
    v1_probs = v1o['probs'].astype(np.float64)
    # reconstruct frozen v1 OOF Viterbi with its fold-specific transitions and lambda=0.5
    v1_pred = decode_oof_v1(v1_y, v1_night, v1_fold, v1_probs, lam=0.5)
    v1cv_met = M.basic_metrics(v1_y, v1_pred)
    print('v1 frozen BIDSleep OOF check acc/kappa/macroF1', round(v1cv_met['accuracy'], 4),
          round(v1cv_met['kappa'], 4), round(v1cv_met['macro_f1'], 4))
    # v1.1 selected OOF predictions from saved CV condition
    oo = np.load(PRED / f'oof_{scheme}_{weight}.npz', allow_pickle=True)
    o_y = oo['y'].astype(np.int64); o_sub = oo['subject'].astype(str); o_night = oo['night'].astype(str)
    o_ep = oo['epoch_idx'].astype(np.int16); o_fold = oo['fold_id'].astype(np.int8)
    o_probs = oo['probs'].astype(np.float64)
    if not (np.array_equal(y, v1_y) and np.array_equal(subj, v1_sub) and np.array_equal(night, v1_night) and
            np.array_equal(ep, v1_ep) and np.array_equal(fold_id, v1_fold) and
            np.array_equal(y, o_y) and np.array_equal(subj, o_sub) and np.array_equal(night, o_night) and
            np.array_equal(ep, o_ep) and np.array_equal(fold_id, o_fold)):
        raise RuntimeError('BIDSleep v1/v1.1 sample sets or folds differ')
    o_pred = oo['pred_best'].astype(np.int8)
    print('BIDSleep common epochs', len(y), 'nights', len(set(night)), 'subjects', len(set(subj)), 'folds', len(set(fold_id.tolist())))
    eval_v1_b = E.eval_predictions(y, v1_pred, subj, night)
    eval_v11_b = E.eval_predictions(y, o_pred, subj, night, probs=o_probs)
    paired_b = E.paired_bootstrap(y, v1_pred, o_pred, subj, night, n_boot=1000, seed=2026)

    # Coverage accounting (full dataset separately)
    bm = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
    wm = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
    coverage = {
        'bidsleep': {
            'dataset_subjects': len(set(x['subject'] for x in bm)), 'dataset_nights': len(bm),
            'dataset_total_60s_epochs': int(sum(int(x['n_epochs30']) // 2 for x in bm)),
            'dataset_valid_labeled_epochs': int(sum(1 for _ in y)) + 0,
            'excluded_unlabeled_unknown_epochs_in_dataset': int(sum(int(x['n_epochs30']) // 2 for x in bm) - len(y)),
            'v1_covered_subjects': len(set(v1_sub.tolist())), 'v1_covered_nights': len(set(v1_night.tolist())),
            'v1_evaluated_epochs': int(len(v1_y)),
            'v11_covered_subjects': len(set(o_sub.tolist())), 'v11_covered_nights': len(set(o_night.tolist())),
            'v11_evaluated_epochs': int(len(o_y)),
            'common_subjects': len(set(v1_sub.tolist()) & set(o_sub.tolist())),
            'common_nights': len(set(v1_night.tolist()) & set(o_night.tolist())),
            'common_epochs': int(len(y)),
            'excluded_nights_if_any': [],
        },
        'walch': {
            'dataset_subjects': len(set(x['subject'] for x in wm)), 'dataset_nights': len(wm),
            'dataset_total_60s_epochs': int(sum(int(x['n_epochs30']) // 2 for x in wm)),
            'dataset_valid_labeled_epochs': int(len(wy)),
            'excluded_unlabeled_unscored_epochs_in_dataset': int(sum(int(x['n_epochs30']) // 2 for x in wm) - len(wy)),
            'v1_covered_subjects': len(set(v1_wsub[ok_v1].tolist())), 'v1_covered_nights': len(set(v1_wnight[ok_v1].tolist())),
            'v1_evaluated_epochs': int(ok_v1.sum()),
            'v11_covered_subjects': len(set(wsub.tolist())), 'v11_covered_nights': len(set(wnight.tolist())),
            'v11_evaluated_epochs': int(len(wy)),
            'common_subjects': len(set(v1_wsub[ok_v1].tolist()) & set(wsub.tolist())),
            'common_nights': len(set(v1_wnight[ok_v1].tolist()) & set(wnight.tolist())),
            'common_epochs': int(len(wy)),
            'excluded_nights_if_any': [],
        },
    }
    out = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'selected': {'scheme': scheme, 'weighting': weight, 'lambda': lam, 'condition': sel['selected_condition']},
        'coverage': coverage,
        'bidsleep_cv': {'v1': eval_v1_b, 'v1_1': eval_v11_b, 'paired_v1_1_minus_v1': paired_b},
        'walch_zero_shot': {'v1': eval_v1_w, 'v1_1': eval_v11_w, 'paired_v1_1_minus_v1': paired_w},
        'v1_check_bidsleep_official_metrics': {'v1_frozen_reconstructed_acc_kappa_macroF1': [v1cv_met['accuracy'], v1cv_met['kappa'], v1cv_met['macro_f1']]},
        'v1_1_final_infer_seconds_walch': round(walch_infer_sec, 3),
        'v1_1_final_fit_seconds': round(fit_sec, 1),
    }
    json.dump(out, open(RES / 'v1_vs_v1_1.json', 'w'), indent=2)
    print('WALCH v1 vs v1.1 kappa', round(eval_v1_w['metrics']['kappa'], 4), round(eval_v11_w['metrics']['kappa'], 4),
          'acc', round(eval_v1_w['metrics']['accuracy'], 4), round(eval_v11_w['metrics']['accuracy'], 4))
    print('BIDSleep CV v1 vs v1.1 kappa', round(eval_v1_b['metrics']['kappa'], 4), round(eval_v11_b['metrics']['kappa'], 4))
    print('wrote', RES / 'v1_vs_v1_1.json')


if __name__ == '__main__':
    main()
