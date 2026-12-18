"""Lightweight contract checks for the isolated Aerion Sleep v1.2 experiment."""
import json, sys
from pathlib import Path
import numpy as np

EXP = Path(__file__).resolve().parents[1]
ROOT = EXP.parents[0]
FEAT = EXP / 'cache' / 'features'
RES = EXP / 'reports'


def main():
    checks = {}
    trim = json.load(open(RES / 'bidsleep_trim_stats.json'))
    nights = trim['nights']
    checks['all_nights_first_label_is_sleep'] = all(
        x['first_trimmed_label'] in (1, 2, 3) for x in nights)
    checks['trim_removes_only_leading_non_sleep'] = all(
        x['leading_trim_epochs'] >= 0 and x['n_epochs_trimmed'] == x['n_epochs_full'] - x['leading_trim_epochs']
        for x in nights)
    meta = np.load(FEAT / 'bidsleep_valid_meta.npz', allow_pickle=True)
    y = meta['y']; sub = meta['subject'].astype(str); night = meta['night'].astype(str)
    fold = meta['fold_id'].astype(np.int8)
    checks['n_trimmed_rows'] = int(len(y))
    checks['n_nights'] = int(len(set(night.tolist())))
    checks['n_subjects'] = int(len(set(sub.tolist())))
    # first row of every trimmed night must be non-Wake (sleep class 1/2/3)
    first_ok = True
    for nid in set(night.tolist()):
        ys = y[night == nid]
        # valid labels only; first valid row should be sleep
        if int(ys[0]) == 0:
            first_ok = False
    checks['first_valid_epoch_is_not_wake'] = first_ok
    # folds match frozen v1 subject folds exactly
    v1 = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    v1s = v1['subject'].astype(str); v1f = v1['fold_id'].astype(np.int8)
    same_folds = True
    for s in sorted(set(sub.tolist())):
        if int(fold[sub == s][0]) != int(v1f[v1s == s][0]):
            same_folds = False
    checks['same_groupkfold_subject_folds_as_v1'] = same_folds
    names = json.load(open(RES / 'feature_schema.json'))['feature_names']
    Xf = np.load(FEAT / 'bidsleep_fixed_enmo_copy0.npy', mmap_mode='r')
    Xr = np.load(FEAT / 'bidsleep_redmi_quantile_copy0.npy', mmap_mode='r')
    checks['feature_shape_ok'] = (Xf.shape == (len(y), len(names)) == Xr.shape)
    checks['schemes_differ'] = bool(np.any(np.asarray(Xf[:1000]) != np.asarray(Xr[:1000])))
    for p in ['cv_fixed_enmo_sqrt.json', 'cv_redmi_quantile_sqrt.json', 'model_selection.json',
              'v11_vs_v12.json', 'v11_vs_v12_table.json', 'redmi_cache_meta.json']:
        checks['exists_' + p] = (RES / p).exists()
    r = json.load(open(RES / 'v11_vs_v12.json'))
    checks['bidsleep_both_schemes'] = all(k in r['bidsleep_cv'] for k in
                                          ['v1_2_fixed_enmo_sqrt', 'v1_2_redmi_quantile_sqrt'])
    checks['walch_both_schemes_full_and_trimmed'] = all(
        k in r['walch_zero_shot'] for k in [
            'v1_2_fixed_enmo_sqrt_full_night', 'v1_2_redmi_quantile_sqrt_full_night',
            'v1_2_fixed_enmo_sqrt_trimmed_onset', 'v1_2_redmi_quantile_sqrt_trimmed_onset'])
    red = json.load(open(RES / 'redmi_cache_meta.json'))
    checks['redmi_includes_dec18'] = any(m['name'] == 'redmi_dec18_night' for m in red)
    checks['redmi_dec18_v1_1_counts_match_app'] = (
        r['redmi_sanity_unvalidated']['v1_1_frozen']['nights']['redmi_dec18_night']['viterbi_minutes']
        == {'Wake': 97, 'Light': 192, 'Deep': 59, 'REM': 107})
    checks['all_passed'] = all(bool(v) for k, v in checks.items()
                               if k not in ('n_trimmed_rows', 'n_nights', 'n_subjects'))
    json.dump(checks, open(RES / 'unit_tests.json', 'w'), indent=2)
    print(json.dumps(checks, indent=2))
    if not checks['all_passed']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
