"""Small deterministic unit tests for the common feature/evaluation pipeline."""
import os, sys
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from features import (quantize_enmo, pair_labels_30_to_60, build_features,
                      motion_features, hr_features, SCALES)
import metrics as M


def test_label_pairing():
    # 0 Wake,1 Light,2 Deep,3 REM,-1 unknown; tie keeps first half; unknown excludes
    lab = np.array([0, 0, 1, 2, 1, 1, 3, 3, 2, -1, -1, 3], dtype=np.int8)
    out = pair_labels_30_to_60(lab)
    assert out.tolist() == [0, 1, 1, 3, -1, -1], out.tolist()


def test_quantize_ties_and_missing():
    enmo = np.array([0.0, 0.0, 0.0, 0.01, 0.02, 0.1, np.nan, 0.0], dtype=np.float32)
    q = quantize_enmo(enmo, 'redmi_quantile')
    assert q[6] == -1
    assert (q[:3] == 0).all(), 'exact zero/ties must stay still'
    # deterministic with fixed rng seed
    a = quantize_enmo(enmo, 'redmi_quantile', jitter=0.2, rng=np.random.default_rng(5))
    b = quantize_enmo(enmo, 'redmi_quantile', jitter=0.2, rng=np.random.default_rng(5))
    assert np.array_equal(a, b)


def test_hr_stats_slope_and_missing():
    # Epoch windows are half-open [0,60), [60,120), ...
    hr_t = np.array([0, 30, 60, 90, 120], dtype=float)
    hr_v = np.array([60, 62, 64, 66, 68], dtype=float)
    N = 3
    f = hr_features(hr_t, hr_v, N)
    assert abs(f['hr_1m_mean'][0] - 61.0) < 1e-6
    assert abs(f['hr_1m_slope'][0] - 4.0) < 1e-6
    assert f['hr_1m_n'][0] == 2
    assert abs(f['hr_1m_mean'][1] - 65.0) < 1e-6
    assert abs(f['hr_1m_slope'][1] - 4.0) < 1e-6
    assert f['hr_1m_n'][1] == 2
    assert abs(f['hr_2m_mean'][1] - 63.0) < 1e-6
    assert abs(f['hr_2m_slope'][1] - 4.0) < 1e-6
    assert f['hr_2m_n'][1] == 4
    # missing night -> NaN means, missing flag 1
    f2 = hr_features([], [], 2)
    assert f2['hr_epoch_missing'].all() == 1.0
    assert np.isnan(f2['hr_1m_mean']).all()


def test_motion_missing_and_windows():
    N = 3
    bucket = np.array([0] * 60 + [1] * 30 + [-1] * 30 + [2] * 60, dtype=np.int8)
    f = motion_features(bucket, N)
    assert abs(f['mot_1m_valid'][1] - 0.5) < 1e-9  # half epoch missing
    assert abs(f['mot_1m_mean'][1] - 1.0) < 1e-9  # mean over valid seconds only
    assert abs(f['mot_1m_b2'][2] - 1.0) < 1e-9
    assert f['mot_1m_valid'][0] == 1.0
    assert abs(f['mot_2m_valid'][1] - 0.75) < 1e-9  # window epochs 0,1 => 90/120 valid
    # all-missing window -> NaN motion features, valid frac 0
    f3 = motion_features(np.full(60, -1, dtype=np.int8), 1)
    assert f3['mot_1m_valid'][0] == 0.0
    assert np.isnan(f3['mot_1m_mean'][0])


def test_features_shape_deterministic():
    rng = np.random.default_rng(1)
    bucket = rng.integers(0, 3, size=300).astype(np.int8)
    bucket[rng.random(300) < 0.05] = -1
    X1, names = build_features(bucket, np.array([10.0, 70.0]), np.array([60.0, 62.0]), 5)
    X2, names2 = build_features(bucket, np.array([10.0, 70.0]), np.array([60.0, 62.0]), 5)
    assert names == names2 and X1.shape == (5, len(names))
    assert np.array_equal(X1, X2, equal_nan=True)
    assert len(names) == 127


def test_viterbi_prefers_sticky_path():
    lp = np.log(np.array([[0.6, 0.4], [0.4, 0.6], [0.6, 0.4]]))
    lt = np.log(np.array([[0.9, 0.1], [0.1, 0.9]]))
    unsmoothed = lp.argmax(axis=1)
    decoded = M.viterbi_decode(lp, lt, lam=1.0)
    assert unsmoothed.tolist() == [0, 1, 0]
    assert decoded.tolist() == [0, 0, 0]  # strong self-transition smooths isolated flip
    # Ambiguous middle favors stitching to state 0 despite tiny single-epoch preference
    lp2 = np.log(np.array([[0.90, 0.10], [0.49, 0.51], [0.90, 0.10]]))
    d2 = M.viterbi_decode(lp2, lt, lam=1.0)
    assert d2.tolist() == [0, 0, 0], d2.tolist()


def test_metrics_ci_and_durations():
    y = np.array([0, 0, 1, 2, 3, 3, 0])
    p = np.array([0, 1, 1, 2, 3, 1, 0])
    m = M.basic_metrics(y, p)
    assert m['n_epochs'] == 7
    assert 0 <= m['accuracy'] <= 1 and -1 <= m['kappa'] <= 1
    ci = M.bootstrap_ci(y, p, np.array([0, 0, 1, 1, 2, 2, 2]), n_boot=20)
    assert ci['n_subjects'] == 3
    d = M.duration_metrics(y, p, np.array(['n'] * 7))
    assert d['n_nights'] == 1
    T, c = M.fit_transition_matrix(y, np.array(['n'] * 7))
    assert np.allclose(T.sum(axis=1), 1.0)


if __name__ == '__main__':
    tests = [v for k, v in sorted(globals().items()) if k.startswith('test_')]
    for t in tests:
        t()
        print('PASS', t.__name__)
    print(f'{len(tests)} unit tests passed')
