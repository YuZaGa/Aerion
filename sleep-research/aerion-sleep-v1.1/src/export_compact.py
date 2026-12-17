"""Experiment 4: export v1.1 LightGBM model to compact gzipped binary asset and test parity.

Binary asset format ("ASM1", v1): gzipped big-endian stream described in src/CompactSleepModel.kt.
float32 thresholds/leaf values are used; parity is verified against LightGBM probabilities.
Also writes parity vectors/expected outputs consumed by Kotlin parity tests.
"""
import os, sys, json, gzip, struct, hashlib, time, math, argparse
from pathlib import Path
import numpy as np
import joblib

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(EXP / 'src'))
from compact_model import CompactModel
import metrics as M


def flatten_tree(root):
    """Pre-order nodes; child local indices (must fit uint8 <=255)."""
    feats, vals, left, right, dleft = [], [], [], [], []
    def add(node):
        idx = len(feats)
        feats.append(-1); vals.append(0.0); left.append(0); right.append(0); dleft.append(1)
        if 'leaf_value' in node:
            vals[idx] = float(np.float32(node['leaf_value']))
            return idx
        feats[idx] = int(node['split_feature'])
        vals[idx] = float(node['threshold'])
        # flags bit0: default_left for NaN missing_type; bit1: missing_type None => NaN behaves as 0.0
        flags = (1 if bool(node.get('default_left', True)) else 0)
        if node.get('missing_type') == 'None':
            flags |= 2
        dleft[idx] = flags
        l = add(node['left_child']); r = add(node['right_child'])
        left[idx] = l; right[idx] = r
        return idx
    add(root)
    if max(left) > 255 or max(right) > 255 or len(feats) > 256:
        raise ValueError('tree too large for uint8 local child indices')
    return feats, vals, left, right, dleft


def write_string(b, s):
    u = s.encode('utf-8')
    b.extend(struct.pack('>H', len(u))); b.extend(u)


def export_asset(model, meta, out_path):
    dump = model.booster_.dump_model()
    feature_names = list(meta['feature_names'])
    classes = list(meta['classes'])
    codes = [int(meta['aerion_stage_codes'][c]) for c in classes]
    nclass = int(model.n_estimators and 4)
    if int(dump['num_class']) != nclass:
        nclass = int(dump['num_class'])
    # verify feature count
    if len(feature_names) != int(dump['max_feature_idx']) + 1:
        raise ValueError('feature count mismatch')
    tree_feats, tree_vals, tree_left, tree_right, tree_dleft, tree_classes, offsets = [], [], [], [], [], [], [0]
    for t in dump['tree_info']:
        f, v, l, r, d = flatten_tree(t['tree_structure'])
        tree_feats.extend(f); tree_vals.extend(v); tree_left.extend(l); tree_right.extend(r); tree_dleft.extend(d)
        offsets.append(len(tree_feats)); tree_classes.append(int(t['tree_index']) % nclass)
    total_nodes = len(tree_feats)
    raw = bytearray()
    raw.extend(b'ASM1')
    raw.extend(struct.pack('>iiii', 1, len(feature_names), nclass, int(meta.get('epoch_seconds', 60))))
    raw.extend(struct.pack('>d', float(meta['lambda'])))
    trans = np.asarray(meta['transition_matrix'], dtype=np.float64)
    raw.extend(trans.astype('>f8').tobytes())  # row-major from->to
    for c in classes: write_string(raw, c)
    raw.extend(struct.pack(f'>{nclass}i', *codes))
    for fn in feature_names: write_string(raw, fn)
    raw.extend(struct.pack('>i', len(tree_classes)))
    raw.extend(bytes((c & 0xFF for c in tree_classes)))
    raw.extend(np.asarray(offsets, dtype='>i4').tobytes())
    raw.extend(np.asarray(tree_feats, dtype=np.int8).tobytes())
    raw.extend(np.asarray(tree_left, dtype=np.uint8).tobytes())
    raw.extend(np.asarray(tree_right, dtype=np.uint8).tobytes())
    raw.extend(np.asarray(tree_dleft, dtype=np.uint8).tobytes())
    # variable-width node payload: float64 threshold for internal nodes, float32 leaf value for leaves
    payload = bytearray()
    for f, v in zip(tree_feats, tree_vals):
        if f < 0: payload.extend(struct.pack('>f', float(np.float32(v))))
        else: payload.extend(struct.pack('>d', float(v)))
    raw.extend(payload)
    out_path = Path(out_path); out_path.parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, 'wb') as f:
        with gzip.GzipFile(fileobj=f, mode='wb', compresslevel=9, mtime=0) as gz:
            gz.write(raw)
    return {'tree_count': len(tree_classes), 'node_count': total_nodes, 'raw_bytes': len(raw),
            'asset_bytes': out_path.stat().st_size,
            'asset_sha256': hashlib.sha256(out_path.read_bytes()).hexdigest(),
            'precision': 'thresholds_float64_exact_leaves_float32', 'missing_type_flag_bits': 'bit0=default_left, bit1=nan_as_zero_for_missing_type_None', 'num_features': len(feature_names), 'num_classes': nclass}


def viterbi_ref_from_probs(probs, transition, lam):
    logp = np.log(np.clip(probs, 1e-12, 1.0))
    T = np.log(np.clip(np.asarray(transition, dtype=np.float64), 1e-12, 1.0))
    N, C = logp.shape
    dp = np.empty((N, C)); back = np.zeros((N, C), dtype=np.int16)
    dp[0] = logp[0]
    for i in range(1, N):
        scores = dp[i - 1][:, None] + lam * T
        bp = scores.argmax(axis=0)
        dp[i] = scores[bp, np.arange(C)] + logp[i]
        back[i] = bp
    cur = int(dp[-1].argmax()); out = [0] * N
    for i in range(N - 1, -1, -1):
        out[i] = cur; cur = int(back[i, cur])
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--model', required=True)
    ap.add_argument('--meta', required=True)
    ap.add_argument('--features', required=True)
    ap.add_argument('--asset', required=True)
    ap.add_argument('--report', required=True)
    ap.add_argument('--parity-dir', default=str(EXP / 'export'))
    args = ap.parse_args()
    meta = json.load(open(args.meta))
    model = joblib.load(args.model)
    asset_info = export_asset(model, meta, args.asset)
    cm = CompactModel(args.asset)
    X = np.load(args.features).astype(np.float32)
    rng = np.random.default_rng(2026)
    sel = rng.choice(len(X), size=300, replace=False)
    Xs = X[sel]
    ref_probs = model.predict_proba(Xs).astype(np.float64)
    if ref_probs.shape[1] != 4:
        full = np.zeros((len(ref_probs), 4))
        for j, c in enumerate(model.classes_): full[:, int(c)] = ref_probs[:, j]
        ref_probs = full
    t0 = time.time(); cmp_probs = cm.predict(Xs); py_ms = (time.time() - t0) * 1000.0 / len(Xs)
    prob_maxdiff = float(np.max(np.abs(ref_probs - cmp_probs)))
    prob_rows_ok = int(np.all(np.abs(ref_probs - cmp_probs) < 1e-6, axis=1).sum())
    argmax_mismatch = int(np.sum(ref_probs.argmax(axis=1) != cmp_probs.argmax(axis=1)))
    if prob_maxdiff >= 1e-6:
        raise AssertionError(f'parity failed maxdiff {prob_maxdiff}')
    # Missing values tests
    nan_mask_rows = np.flatnonzero(np.isnan(X).any(axis=1))
    nan_sel = nan_mask_rows[:50] if len(nan_mask_rows) >= 50 else nan_mask_rows
    hr_cols = [i for i, n in enumerate(meta['feature_names']) if n.startswith('hr_')]
    base_rows = Xs[:20].copy(); base_rows[:, hr_cols] = np.nan
    all_nan_rows = np.full((5, X.shape[1]), np.nan, dtype=np.float32)
    missing_sets = [('rows_with_natural_NaNs', X[nan_sel]), ('rows_with_all_HR_features_NaN', base_rows),
                    ('rows_all_features_NaN', all_nan_rows)]
    missing_tests = {}
    for name, Mx in missing_sets:
        ref = model.predict_proba(Mx).astype(np.float64)
        if ref.shape[1] != 4:
            full = np.zeros((len(ref), 4))
            for j, c in enumerate(model.classes_): full[:, int(c)] = ref[:, j]
            ref = full
        got = cm.predict(Mx)
        md = float(np.max(np.abs(ref - got)))
        finite = bool(np.all(np.isfinite(got)))
        missing_tests[name] = {'n_rows': int(len(Mx)), 'max_abs_prob_diff': md, 'finite': finite,
                               'pass_lt_1e-6': bool(md < 1e-6), 'n_nan_cells': int(np.isnan(Mx).sum())}
        if md >= 1e-6 or not finite:
            raise AssertionError(f'missing value parity failed {name}: {md}')
    # Tree traversal boundary tests: exactly threshold, nextafter below/above, NaN routing
    dump = model.booster_.dump_model()
    boundary_pairs = []
    def collect(node):
        if 'leaf_value' in node: return
        boundary_pairs.append((int(node['split_feature']), np.float32(node['threshold']), bool(node.get('default_left', True))))
        collect(node['left_child']); collect(node['right_child'])
    collect(dump['tree_info'][0]['tree_structure'])
    for t in dump['tree_info'][1:200:7]:
        collect(t['tree_structure'])
    rng_b = np.random.default_rng(77)
    pick = rng_b.choice(len(boundary_pairs), size=min(60, len(boundary_pairs)), replace=False)
    rows_boundary = []
    for idx in pick:
        f, thr, dl = boundary_pairs[int(idx)]
        base = Xs[int(rng_b.integers(0, len(Xs)))].copy()
        rows_boundary.append(np.where(np.arange(len(base)) == f, np.float32(thr), base).astype(np.float32))
        rows_boundary.append(np.where(np.arange(len(base)) == f, np.nextafter(thr, np.float32(-np.inf)), base).astype(np.float32))
        rows_boundary.append(np.where(np.arange(len(base)) == f, np.nextafter(thr, np.float32(np.inf)), base).astype(np.float32))
        rows_boundary.append(np.where(np.arange(len(base)) == f, np.float32(np.nan), base).astype(np.float32))
    Xb = np.stack(rows_boundary, axis=0)
    ref_b = model.predict_proba(Xb).astype(np.float64)
    if ref_b.shape[1] != 4:
        full = np.zeros((len(ref_b), 4))
        for j, c in enumerate(model.classes_): full[:, int(c)] = ref_b[:, j]
        ref_b = full
    got_b = cm.predict(Xb)
    boundary_maxdiff = float(np.max(np.abs(ref_b - got_b)))
    if boundary_maxdiff >= 1e-6:
        raise AssertionError(f'boundary parity failed {boundary_maxdiff}')
    boundary_tests = {'n_rows': int(len(Xb)), 'n_internal_nodes_sampled': int(len(pick)),
                      'includes_exact_nextafter_below_nextafter_above_NaN': True,
                      'max_abs_prob_diff': boundary_maxdiff, 'pass_lt_1e-6': bool(boundary_maxdiff < 1e-6)}
    # Feature ordering tests
    order_ok = (list(meta['feature_names']) == cm.feature_names)
    Xswap = Xs.copy(); Xswap[:, [0, 126]] = Xswap[:, [126, 0]]
    ref_swap = model.predict_proba(Xswap).astype(np.float64)
    if ref_swap.shape[1] != 4:
        full = np.zeros((len(ref_swap), 4))
        for j, c in enumerate(model.classes_): full[:, int(c)] = ref_swap[:, j]
        ref_swap = full
    got_swap = cm.predict(Xswap)
    swap_maxdiff = float(np.max(np.abs(ref_swap - got_swap)))
    changed = int(np.sum(np.abs(got_swap - cmp_probs).max(axis=1) > 1e-9))
    feature_order_test = {'feature_names_exact_match_meta': bool(order_ok), 'n_features': len(cm.feature_names),
                          'swapped_columns_parity_max_diff': swap_maxdiff, 'rows_changed_by_swapping_cols_0_126': changed,
                          'pass': bool(order_ok and swap_maxdiff < 1e-6 and changed > 0)}
    if not feature_order_test['pass']:
        raise AssertionError('feature ordering test failed')
    # Class ordering tests
    expected_codes = [int(meta['aerion_stage_codes'][c]) for c in meta['classes']]
    class_order_test = {'class_names': cm.class_names, 'class_aerion_codes': cm.class_codes,
                        'expected_codes_from_meta': expected_codes,
                        'lightgbm_classes': [int(c) for c in model.classes_.tolist()],
                        'names_match_meta': cm.class_names == list(meta['classes']),
                        'codes_match_meta': cm.class_codes == expected_codes,
                        'argmax_class_mismatches_vs_lightgbm': argmax_mismatch,
                        'pass': bool(cm.class_names == list(meta['classes']) and cm.class_codes == expected_codes and argmax_mismatch == 0)}
    if not class_order_test['pass']:
        raise AssertionError('class ordering test failed')
    # Viterbi parity tests (first 4 groups of 50 rows of parity rows written below)
    parity_rows = Xs[:300].copy()
    viterbi_tests = []
    for s in range(4):
        seq = parity_rows[s * 50:(s + 1) * 50]
        p_compact = cm.predict(seq)
        ref_lgb = model.predict_proba(seq).astype(np.float64)
        if ref_lgb.shape[1] != 4:
            full = np.zeros((len(ref_lgb), 4))
            for j, c in enumerate(model.classes_): full[:, int(c)] = ref_lgb[:, j]
            ref_lgb = full
        path_compact = cm.decode_night_classes(seq)
        path_ref = viterbi_ref_from_probs(ref_lgb, meta['transition_matrix'], float(meta['lambda']))
        viterbi_tests.append({'sequence': s, 'length': len(seq), 'compact_path': path_compact,
                              'lightgbm_prob_reference_path': path_ref,
                              'mismatch_with_lightgbm_reference': bool(path_compact != path_ref),
                              'aerion_codes_path': [int(meta['aerion_stage_codes'][list(meta['classes'])[c]]) for c in path_compact]})
    # Write parity rows text + expected probs/viterbi for Kotlin harness
    pdir = Path(args.parity_dir); pdir.mkdir(parents=True, exist_ok=True)
    with open(pdir / 'parity_rows.txt', 'w') as f:
        f.write(f'{len(parity_rows)} {X.shape[1]}\n')
        for row in parity_rows:
            f.write(' '.join('NaN' if np.isnan(v) else format(float(v), '.9g') for v in row) + '\n')
    np.save(pdir / 'parity_expected_probs.npy', ref_probs[:300].astype(np.float64))
    json.dump({'viterbi_paths_compact': [v['compact_path'] for v in viterbi_tests],
               'viterbi_paths_lightgbm_ref': [v['lightgbm_prob_reference_path'] for v in viterbi_tests],
               'aerion_paths': [v['aerion_codes_path'] for v in viterbi_tests]},
              open(pdir / 'parity_expected_viterbi.json', 'w'), indent=2)
    # Timing: LightGBM reference + compact Python on 300 rows
    t = time.time(); model.predict_proba(Xs); lgb_ms = (time.time() - t) * 1000.0 / len(Xs)
    report = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'source_model': str(args.model), 'source_meta': str(args.meta),
        'asset': str(args.asset), 'asset_info': asset_info,
        'kotlin_source': str(EXP / 'src' / 'CompactSleepModel.kt'),
        'kotlin_source_lines': len((EXP / 'src' / 'CompactSleepModel.kt').read_text(encoding='utf-8').splitlines()),
        'python_parity': {
            'n_rows': int(len(Xs)), 'max_abs_prob_diff': prob_maxdiff,
            'rows_all_classes_abs_diff_lt_1e-6': prob_rows_ok,
            'argmax_class_mismatches': argmax_mismatch,
            'pass_lt_1e-6': bool(prob_maxdiff < 1e-6),
            'missing_value_tests': missing_tests,
            'traversal_boundary_tests': boundary_tests,
            'feature_order_test': feature_order_test,
            'class_order_test': class_order_test,
            'viterbi_tests': viterbi_tests,
            'viterbi_all_match_lightgbm_reference': all(not v['mismatch_with_lightgbm_reference'] for v in viterbi_tests),
        },
        'inference_performance': {
            'python_compact_ms_per_epoch': round(py_ms, 4),
            'lightgbm_batch_python_ms_per_epoch': round(lgb_ms, 4),
            'python_timing_note': 'Single-thread pure-Python tree traversal of compact asset vs LightGBM C++ batch predict_proba on 300 Walch epochs.',
        },
        'kotlin_runtime_parity': None,
    }
    json.dump(report, open(args.report, 'w'), indent=2)
    print('ASSET', args.asset, asset_info['asset_bytes'], 'bytes; raw', asset_info['raw_bytes'], 'nodes', asset_info['node_count'])
    print('PY_PARITY maxdiff', prob_maxdiff, 'Kotlin lines', report['kotlin_source_lines'], 'python ms/epoch', round(py_ms, 4))
    print('WROTE', args.report)


if __name__ == '__main__':
    main()
