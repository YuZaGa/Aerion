"""Unit/integration tests for Aerion Sleep v1.1 isolated experiments."""
import os, sys, json, time, math
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]   # sleep-research
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
from features import quantize_enmo, pair_labels_30_to_60, hr_features, motion_features, build_features
import metrics as M
import fallback as FB
from compact_model import CompactModel

TESTS = []

def test(fn):
    TESTS.append(fn); return fn

@test
def test_label_pairing():
    lab = np.array([0, 0, 1, 2, 1, 1, 3, 3, 2, -1, -1, 3], dtype=np.int8)
    assert pair_labels_30_to_60(lab).tolist() == [0, 1, 1, 3, -1, -1]

@test
def test_quantize_ties_missing_jitter():
    enmo = np.array([0.0, 0.0, 0.0, 0.01, 0.02, 0.1, np.nan, 0.0], dtype=np.float32)
    q = quantize_enmo(enmo, 'redmi_quantile')
    assert q[6] == -1 and (q[:3] == 0).all()
    a = quantize_enmo(enmo, 'redmi_quantile', jitter=0.2, rng=np.random.default_rng(5))
    b = quantize_enmo(enmo, 'redmi_quantile', jitter=0.2, rng=np.random.default_rng(5))
    assert np.array_equal(a, b)
    f1 = quantize_enmo(np.linspace(0, 1, 1000), 'fixed_enmo')
    f2 = quantize_enmo(np.linspace(0, 1, 1000), 'redmi_quantile')
    assert f1.shape == f2.shape == (1000,)

@test
def test_hr_and_motion_missing_windows():
    f = hr_features(np.array([0, 30, 60, 90, 120.0]), np.array([60, 62, 64, 66, 68.0]), 3)
    assert abs(f['hr_1m_mean'][0] - 61.0) < 1e-6 and abs(f['hr_1m_slope'][0] - 4.0) < 1e-6
    f2 = hr_features([], [], 2)
    assert f2['hr_epoch_missing'].all() == 1.0 and np.isnan(f2['hr_1m_mean']).all()
    bucket = np.array([0] * 60 + [1] * 30 + [-1] * 30 + [2] * 60, dtype=np.int8)
    mf = motion_features(bucket, 3)
    assert abs(mf['mot_1m_valid'][1] - 0.5) < 1e-9 and abs(mf['mot_1m_mean'][1] - 1.0) < 1e-9
    X, names = build_features(bucket, np.array([10., 70.]), np.array([60., 62.]), 3)
    assert X.shape == (3, 127) and len(names) == 127

@test
def test_viterbi_smoothing():
    lp = np.log(np.array([[0.6, 0.4], [0.4, 0.6], [0.6, 0.4]]))
    lt = np.log(np.array([[0.9, 0.1], [0.1, 0.9]]))
    assert M.viterbi_decode(lp, lt, lam=1.0).tolist() == [0, 0, 0]
    assert lp.argmax(axis=1).tolist() == [0, 1, 0]

@test
def test_fallback_output_contract_only_light_awake():
    rng = np.random.default_rng(1)
    for _ in range(20):
        p = rng.random((30, 2)); p = p / p.sum(axis=1, keepdims=True)
        out = FB.fallback_output_from_probabilities(p)
        vals = set(out['stages'])
        assert vals.issubset({3, 5}) and 2 not in vals and 4 not in vals
        assert out['stage_estimates_available'] is False and out['fallback_used'] is True
        assert out['fallback_type'] == 'sleep_wake_only'
        assert out['available_stages'] == [3, 5] and 'Deep' in out['unavailable_stages'] and 'REM' in out['unavailable_stages']
    all_wake = FB.fallback_output_from_probabilities(np.array([[0.0, 1.0]] * 5))
    all_sleep = FB.fallback_output_from_probabilities(np.array([[1.0, 0.0]] * 5))
    assert set(all_wake['stages']) == {5} and set(all_sleep['stages']) == {3}

@test
def test_fallback_binary_metrics():
    m = FB.binary_metrics([0, 0, 1, 1], [0, 0, 1, 1])
    assert m['accuracy'] == 1.0 and abs(m['kappa'] - 1.0) < 1e-12
    assert m['wake_sensitivity'] == 1.0 and m['sleep_sensitivity'] == 1.0
    m2 = FB.binary_metrics([0, 1], [0, 0])
    assert m2['wake_sensitivity'] == 0.0 and m2['sleep_sensitivity'] == 1.0
    assert m2['confusion_matrix_2x2'] == [[1, 0], [1, 0]]

@test
def test_bidsleep_valid_rows_folds_match_v1():
    meta = np.load(EXP / 'cache' / 'features' / 'bidsleep_valid_meta.npz', allow_pickle=True)
    v1 = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    assert len(meta['y']) == 107805 == len(v1['y'])
    for k in ['y', 'subject', 'night', 'epoch_idx', 'fold_id']:
        assert np.array_equal(meta[k], v1[k]), k
    assert sorted(set(meta['fold_id'].tolist())) == [0, 1, 2, 3, 4]
    subj_folds = {}
    for s, f in zip(meta['subject'], meta['fold_id']):
        subj_folds.setdefault(str(s), set()).add(int(f))
    assert len(subj_folds) == 47 and all(len(v) == 1 for v in subj_folds.values())
    assert len(set(meta['night'].tolist())) == 253
    # feature caches exist with matching shapes
    for scheme in ['fixed_enmo', 'redmi_quantile']:
        for c in [0, 1, 2]:
            X = np.load(EXP / 'cache' / 'features' / f'bidsleep_{scheme}_copy{c}.npy', mmap_mode='r')
            assert X.shape == (107805, 127)
        Xw = np.load(EXP / 'cache' / 'features' / f'walch_{scheme}.npy')
        assert Xw.shape == (13369, 127)
    wm = np.load(EXP / 'cache' / 'features' / 'walch_valid_meta.npz', allow_pickle=True)
    v1w = np.load(ROOT / 'cache' / 'predictions' / 'walch_unsmoothed.npz', allow_pickle=True)
    ok = v1w['y'] >= 0
    assert len(wm['y']) == 13369 == int(ok.sum())
    assert np.array_equal(wm['y'], v1w['y'][ok]) and np.array_equal(wm['night'], v1w['night'][ok])

@test
def test_cv_grid_and_selection_present():
    sel = json.load(open(EXP / 'reports' / 'model_selection.json'))
    assert sel['selected_scheme'] in ['fixed_enmo', 'redmi_quantile']
    assert sel['selected_weight'] in ['unweighted', 'sqrt', 'balanced']
    assert sel['selected_lambda'] in [0.0, 0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0]
    for s in ['fixed_enmo', 'redmi_quantile']:
        for w in ['unweighted', 'sqrt', 'balanced']:
            r = json.load(open(EXP / 'reports' / f'cv_{s}_{w}.json'))
            assert r['n_rows_valid'] == 107805 and r['n_subjects'] == 47 and r['n_nights'] == 253
            assert len(r['fold_subjects']) == 5 and len(r['lambda_grid']) == 8
            assert r['training_copies']['copies'] == 3 and r['training_copies']['jitter_frac'] == 0.2

@test
def test_fallback_results_contract_keys():
    r = json.load(open(EXP / 'reports' / 'fallback_results.json'))
    for ds in ['bidsleep_oof', 'walch_zero_shot']:
        for L in ['20', '45', '75']:
            entry = r[ds][L]
            assert entry['output_contract']['stage_estimates_available'] is False
            assert entry['output_contract']['never_emits_deep_or_rem'] is True
            m = entry['metrics']
            for k in ['accuracy', 'kappa', 'wake_sensitivity', 'sleep_sensitivity', 'wake_specificity', 'sleep_specificity', 'confusion_matrix_2x2']:
                assert k in m
    assert set(r['walch_output_contract']['emitted_stage_values']).issubset({3, 5})

@test
def test_compact_export_and_parity():
    rep_path = EXP / 'reports' / 'export_results.json'
    if not rep_path.exists():
        rep_path = EXP / 'export' / 'dev_v1_report.json'
    rep = json.load(open(rep_path))
    asset = Path(rep['asset'])
    if not asset.exists():
        asset = EXP / 'export' / 'dev_v1.bin.gz'
    cm = CompactModel(asset)
    assert cm.num_features == 127 and cm.num_classes == 4
    assert rep['asset_info']['asset_bytes'] < 500 * 1024, rep['asset_info']['asset_bytes']
    assert rep['kotlin_source_lines'] < 300
    pp = rep['python_parity']
    assert pp['pass_lt_1e-6'] and pp['max_abs_prob_diff'] < 1e-6
    assert all(v['pass_lt_1e-6'] for v in pp['missing_value_tests'].values())
    assert pp['traversal_boundary_tests']['pass_lt_1e-6']
    assert pp['feature_order_test']['pass'] and pp['class_order_test']['pass']
    assert pp['viterbi_all_match_lightgbm_reference']
    if rep.get('kotlin_runtime_parity') is not None:
        kp = rep['kotlin_runtime_parity']
        assert kp['compile_ok'] and kp['run_ok'] and kp['pass_lt_1e-6'] and kp['viterbi_mismatches_vs_python_and_lightgbm_reference'] == 0
    print('  compact test using', rep_path.name, 'asset', asset.name)

@test
def test_v1_assets_present_and_untouched_paths():
    for p in [ROOT / 'models' / 'sleep_model_v1.json', ROOT / 'models' / 'SleepModelV1.kt',
              ROOT / 'models' / 'final_lgbm.joblib', ROOT / 'models' / 'model_meta.json']:
        assert p.exists()
    report = json.load(open(ROOT / 'reports' / 'xiaomi_audit_checks.json'))
    assert report['privacy_and_repo']['tracked_suspicious_xiaomi_or_model_files'] == []


if __name__ == '__main__':
    results = []
    ok_all = True
    for fn in TESTS:
        t0 = time.time()
        try:
            fn()
            status = 'PASS'
            print('PASS', fn.__name__, flush=True)
        except Exception as e:
            status = 'FAIL'
            ok_all = False
            print('FAIL', fn.__name__, repr(e), flush=True)
        results.append({'test': fn.__name__, 'status': status, 'seconds': round(time.time() - t0, 4)})
    out = {'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'), 'n_tests': len(results),
           'n_passed': sum(1 for r in results if r['status'] == 'PASS'),
           'all_passed': ok_all, 'results': results}
    json.dump(out, open(EXP / 'reports' / 'unit_tests.json', 'w'), indent=2)
    print(f"{out['n_passed']}/{out['n_tests']} unit tests passed")
    if not ok_all:
        sys.exit(1)
