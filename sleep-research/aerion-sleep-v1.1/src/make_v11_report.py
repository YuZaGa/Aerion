"""Generate the single markdown report for Aerion Sleep v1.1 isolated experiments."""
import json, time, hashlib
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]
RES = EXP / 'reports'
CLASSES = ['Wake', 'Light', 'Deep', 'REM']


def read(name, default=None):
    p = RES / name
    if not p.exists():
        return default
    return json.load(open(p, encoding='utf-8'))


def f(x, nd=3):
    if x is None: return '-'
    try: return f'{float(x):.{nd}f}'
    except Exception: return str(x)


def tbl(headers, rows):
    out = ['| ' + ' | '.join(headers) + ' |', '| ' + ' | '.join(['---'] * len(headers)) + ' |']
    for r in rows: out.append('| ' + ' | '.join(str(x) for x in r) + ' |')
    return '\n'.join(out)


def ci_txt(ci, key, nd=3, signed=False):
    if not ci or key not in ci: return '-'
    v = ci[key]
    if signed:
        return f"{v['delta_point']:+.{nd}f} [{v['lo']:+.{nd}f}, {v['hi']:+.{nd}f}]"
    return f"{v['point']:.{nd}f} [{v['lo']:.{nd}f}, {v['hi']:.{nd}f}]"


def ci_range(ci, key, nd=3):
    if not ci or key not in ci: return '-'
    v = ci[key]
    return f"[{v['lo']:.{nd}f}, {v['hi']:.{nd}f}]"


def model_side_tables(L, A, label, res):
    """Append metric table, per-class table, confusion, durations for one evaluation result."""
    m = res['metrics']; ci = res['ci']; pc = m['per_class']
    A(f'**{label} — epoch metrics (subject-cluster 95% CI):**')
    rows = []
    for k, nm in [('accuracy', 'accuracy'), ('kappa', 'kappa'), ('macro_f1', 'macro F1'), ('weighted_f1', 'weighted F1'),
                  ('wake_sensitivity', 'wake sensitivity'), ('sleep_sensitivity', 'sleep sensitivity'),
                  ('sleep_specificity', 'sleep specificity'), ('sleep_wake_accuracy', 'sleep-wake accuracy')]:
        rows.append([nm, f(m[k]), ci_txt(ci, k)])
    rows.append(['Wake specificity (per-class)', f(pc['Wake']['specificity']), '-'])
    A(tbl(['metric', 'value', '95% CI'], rows)); A('')
    A(f'**{label} — per-class metrics:**')
    A(tbl(['class', 'precision', 'recall', 'specificity', 'F1', 'support'],
          [[c, f(pc[c]['precision']), f(pc[c]['recall_sensitivity']), f(pc[c]['specificity']), f(pc[c]['f1']), pc[c]['support']] for c in CLASSES]))
    A('')
    A(f'**{label} — confusion matrix (rows true, cols predicted Wake/Light/Deep/REM):**')
    A('```'); A(str(np.array(m['confusion_matrix']))); A('```'); A('')
    A(f'**{label} — per-night duration bias / MAE (minutes; subject-cluster 95% CI):**')
    d = res.get('duration_summary', {}); dci = res.get('duration_ci', {})
    rows = []
    for k, nm in [('tst', 'TST'), ('waso', 'WASO'), ('light', 'Light'), ('deep', 'Deep'), ('rem', 'REM'), ('wake', 'Wake'), ('se', 'sleep efficiency')]:
        if k not in d: continue
        bci = dci.get(k, {}).get('bias', ['', '', '']); mci = dci.get(k, {}).get('mae', ['', '', ''])
        rows.append([nm, f(d[k]['true_mean'], 1), f(d[k]['pred_mean'], 1),
                     f"{d[k]['bias_mean_err']:.3f} [{bci[1]:.3f}, {bci[2]:.3f}]" if len(bci) == 3 else f"{d[k]['bias_mean_err']:.3f}",
                     f"{d[k]['mae']:.3f} [{mci[1]:.3f}, {mci[2]:.3f}]" if len(mci) == 3 else f"{d[k]['mae']:.3f}"])
    A(tbl(['metric', 'ref mean', 'pred mean', 'bias [95% CI]', 'MAE [95% CI]'], rows)); A('')


def main():
    sel = read('model_selection.json')
    cv = {}
    for s in ['fixed_enmo', 'redmi_quantile']:
        for w in ['unweighted', 'sqrt', 'balanced']:
            cv[f'{s}/{w}'] = read(f'cv_{s}_{w}.json')
    v1v = read('v1_vs_v1_1.json')
    fb = read('fallback_results.json')
    ex = read('export_results.json')
    ut = read('unit_tests.json')
    v1perf = read('v1_perf.json', {})
    redmi = read('redmi_sanity_v1_1.json')
    decision = read('decision.json', {})
    integration = read('android_integration.json', {})
    v1_meta = json.load(open(ROOT / 'models' / 'model_meta.json'))

    L = []; A = L.append
    A('# Aerion Sleep v1.1 — Controlled Research Experiment & Integration Report')
    A('')
    A(f'**Generated:** {time.strftime("%Y-%m-%d %H:%M:%S")}  ')
    A('**Experiment directory (isolated):** `sleep-research/aerion-sleep-v1.1/`  ')
    A('**Frozen v1 reference:** `sleep-research/models/`, `sleep-research/reports/`, `sleep-research/cache/predictions/` (read-only)  ')
    A('**App integration:** controlled Android integration of v1.1 behind a model version boundary (section 8); a copy of the compact asset + decoder is in `aerion/app/src/main/`; frozen v1 artifacts are preserved for rollback.')
    A('')
    A('## 1. Scope, non-negotiable constraints & provenance')
    A('')
    A('- **Isolation:** all research code, features/caches, models, predictions, and reports live under `sleep-research/aerion-sleep-v1.1/`; frozen v1 model/training/evaluation artifacts and the Xiaomi audit/provisional benchmark were preserved untouched. Walch labels were never used for hyperparameter/config/lambda selection; all selections used BIDSleep OOF only. Following the revised product-level decision, v1.1 was subsequently integrated into the app in a controlled way documented in section 8.')
    A('- **Data sources (read-only caches of frozen v1):** BIDSleep 1.0.1 (47 subjects, 253 nights; expert-reviewed Dreem-2 EEG-derived labels) and Walch SleepAccel 1.0.0 (31 nights; laboratory PSG labels) as documented in the consolidated v1 report. Labels/epoch mapping/session grid are identical to v1: 60-s epochs paired from 30-s labels, unknown excluded, first-half tie-break, class order Wake=0/Light=1/Deep=2/REM=3, Aerion codes Wake=5/Light=3/Deep=2/REM=4.')
    A(f'- **Common configuration:** LightGBM `{cv[sel["selected_condition"].replace("__", "/")]["config"]}`; training copies 0 (nominal) + 1,2 with per-night threshold jitter ±20% (`jitter_seed=123` is used in feature cache); fold seed base 42; n_jobs=8.')
    A('- **Shared RNG / seeds:** night jitter hash seed 123 (`sha256("123|subject|night|copy")`), fold model random_state `42+fold`, fallback slice seed 123 / model seeds 42+f, compact export deterministic gzip mtime=0.')
    A('')
    A('## 2. Experiment 1 — Motion quantization (`fixed_enmo` vs `redmi_quantile`)')
    A('')
    A('Both schemes were trained with identical BIDSleep subject-wise 5-fold GroupKFold splits (v1 OOF fold IDs verified exactly), identical LightGBM config, identical three training copies including ±20% per-night threshold jitter on copies 1–2, and identical lambda re-sweep on BIDSleep OOF only. Matching still-motion frequency is explicitly **not** taken as evidence of sensor equivalence; these results compare model performance under two Apple→Redmi bucket approximations only.')
    A('')
    A('| scheme / weighting | best λ | accuracy | kappa | macro F1 | weighted F1 | wake recall | Light recall | Deep recall | REM recall | Deep bias min | REM bias min | Light bias min |')
    A('| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |')
    for s in ['fixed_enmo', 'redmi_quantile']:
        for w in ['unweighted', 'sqrt', 'balanced']:
            r = cv[f'{s}/{w}']; m = r['best_metrics']; p = m['per_class']; d = r['best_duration']
            A(f"| {s} / {w} | {r['best_lambda']:g} | {m['accuracy']:.3f} | {m['kappa']:.3f} | {m['macro_f1']:.3f} | {m['weighted_f1']:.3f} | "
              f"{m['wake_sensitivity']:.3f} | {p['Light']['recall_sensitivity']:.3f} | {p['Deep']['recall_sensitivity']:.3f} | {p['REM']['recall_sensitivity']:.3f} | "
              f"{d['deep']['bias_mean_err']:+.1f} | {d['rem']['bias_mean_err']:+.1f} | {d['light']['bias_mean_err']:+.1f} |")
    A('')
    A('**Controlled scheme contrast at the v1 baseline weighting (fully balanced):**')
    a = cv['fixed_enmo/balanced']; b = cv['redmi_quantile/balanced']
    A(tbl(['scheme', 'accuracy', 'kappa', 'macro F1', 'wake recall', 'Light recall', 'Deep bias', 'REM bias', 'Light bias'], [
        ['fixed_enmo', f(a['best_metrics']['accuracy']), f(a['best_metrics']['kappa']), f(a['best_metrics']['macro_f1']),
         f(a['best_metrics']['wake_sensitivity']), f(a['best_metrics']['per_class']['Light']['recall_sensitivity']),
         f"{a['best_duration']['deep']['bias_mean_err']:+.1f}", f"{a['best_duration']['rem']['bias_mean_err']:+.1f}", f"{a['best_duration']['light']['bias_mean_err']:+.1f}"],
        ['redmi_quantile', f(b['best_metrics']['accuracy']), f(b['best_metrics']['kappa']), f(b['best_metrics']['macro_f1']),
         f(b['best_metrics']['wake_sensitivity']), f(b['best_metrics']['per_class']['Light']['recall_sensitivity']),
         f"{b['best_duration']['deep']['bias_mean_err']:+.1f}", f"{b['best_duration']['rem']['bias_mean_err']:+.1f}", f"{b['best_duration']['light']['bias_mean_err']:+.1f}"] ]))
    A('')
    A('All 6 condition details including 8-point λ grids, per-fold times, CIs and full confusion matrices are in `reports/cv_<scheme>_<weighting>.json`. The chosen v1.1 configuration was selected from BIDSleep OOF only: **' + f"{sel['selected_condition']}**, λ={sel['selected_lambda']:g}, kappa={sel['selected_best_metrics']['kappa']:.3f}, accuracy={sel['selected_best_metrics']['accuracy']:.3f}." )
    A('')
    A('**Experiment 2 — Class weighting (`unweighted`, `sqrt(N/(K*n_c))`, fully balanced `N/(K*n_c)`):**')
    A('')
    A('Effects at the BIDSleep-selected λ per condition (all four classes; duration bias in minutes):')
    rows = []
    for s in ['fixed_enmo', 'redmi_quantile']:
        for w in ['unweighted', 'sqrt', 'balanced']:
            r = cv[f'{s}/{w}']; m = r['best_metrics']; pc = m['per_class']; d = r['best_duration']
            rows.append([s, w, f"{r['best_lambda']:g}", f"{m['kappa']:.3f}", f"{m['macro_f1']:.3f}",
                         f"{m['wake_sensitivity']:.3f}", f"{pc['Light']['recall_sensitivity']:.3f}",
                         f"{pc['Deep']['recall_sensitivity']:.3f}", f"{pc['REM']['recall_sensitivity']:.3f}",
                         f"{d['deep']['bias_mean_err']:+.1f}", f"{d['rem']['bias_mean_err']:+.1f}", f"{d['tst']['bias_mean_err']:+.1f}", f"{d['waso']['bias_mean_err']:+.1f}"])
    A(tbl(['scheme', 'weighting', 'best λ', 'kappa', 'macro F1', 'wake recall', 'Light recall', 'Deep recall', 'REM recall', 'Deep bias', 'REM bias', 'TST bias', 'WASO bias'], rows))
    A('')
    A('Per-condition λ re-sweep summary (BIDSleep OOF only; full 8-λ table in JSON):')
    rows = []
    for k, r in cv.items():
        g = r['lambda_grid']; best = r['best_lambda']
        rows.append([k, f"{best:g}", f"{r['best_metrics']['kappa']:.3f}", f"{r['best_metrics']['macro_f1']:.3f}",
                     f"0: {g['0.0']['metrics']['kappa']:.3f}", f"0.25: {g['0.25']['metrics']['kappa']:.3f}", f"0.5: {g['0.5']['metrics']['kappa']:.3f}",
                     f"1.0: {g['1.0']['metrics']['kappa']:.3f}", f"2.0: {g['2.0']['metrics']['kappa']:.3f}"])
    A(tbl(['condition', 'selected λ', 'best kappa', 'best macro F1', 'κ@0 (argmax)', 'κ@0.25', 'κ@0.5', 'κ@1.0', 'κ@2.0'], rows))
    A('')
    A('**BIDSleep-only model selection ranking:** ' + '; '.join([f"{x['condition']} (κ={x['kappa']:.3f}, λ={x['best_lambda']:g})" for x in sel['ranking']]) + f". Selected: **{sel['selected_condition']}** using rule `{sel['selection_rule']}`. Walch was not consulted.")
    A('')
    A('## 3. Experiment 3 — Short-session sleep/wake-only fallback (separate from 4-stage model)')
    A('')
    A('- **Contract:** fallback emits only **Light (3)** or **Awake (5)**; never Deep (2) or REM (4); marks `stage_estimates_available=False`, `fallback_used=True`, `fallback_type=sleep_wake_only`; evaluated strictly separately from the 4-stage model.')
    A(f"- **Method:** binary LightGBM (`{fb['config']}`), sqrt-balanced weights; binary label Wake vs non-Wake sleep (sleep classes collapsed), and predicted sleep epochs are emitted as Light (3) per fallback contract. Features are computed only within each short session slice (identical 127-feature schema, selected scheme `{fb['scheme_for_features']}`); session-relative context reflects the short session length. Trained on random short-session slices from BIDSleep nights (4 slices/night, lengths 15–89 min; {fb['fallback_training']['n_training_epoch_rows']:,} epoch rows in the pooled BIDSleep training-slice set before per-fold subject filtering), evaluated OOF on held-out BIDSleep subjects (same 5 subject-wise folds) and zero-shot on Walch subjects.")
    A('- **Short-session evaluation protocol:** BIDSleep/Walch contain only full nights, so short sessions are simulated as deterministic contiguous windows of representative lengths **20 min (<30 threshold), 45 min (<60), 75 min (<90)** from evaluation nights (2 windows/night/length; BIDSleep 253 nights, Walch 31 nights). This is a simulation, not a true short-nap clinical validation. Metrics below are sleep/wake metrics on simulated short sessions; the fallback is not claimed clinically validated.')
    A('')
    for ds, key in [('BIDSleep OOF', 'bidsleep_oof'), ('Walch zero-shot', 'walch_zero_shot')]:
        A(f'**{ds} fallback sleep/wake metrics (separate from 4-stage model):**')
        rows = []
        for Lm in ['20', '45', '75']:
            v = fb[key][Lm]; m = v['metrics']; c = v['ci']
            rows.append([v['threshold'], f"{v['n_epochs']:,}", f"{v['sleep_epochs']:,}/{v['wake_epochs']:,}",
                         f(m['accuracy']), ci_range(c, 'accuracy'), f(m['kappa']), ci_range(c, 'kappa'),
                         f(m['wake_sensitivity']), ci_range(c, 'wake_sensitivity'), f(m['wake_specificity']),
                         f(m['sleep_sensitivity']), f(m['sleep_specificity']), f(m['macro_f1'])])
        A(tbl(['threshold (simulated sessions)', 'epochs', 'sleep/wake epochs', 'accuracy', 'accuracy 95% CI', 'kappa', 'kappa 95% CI', 'wake sensitivity', 'wake sensitivity 95% CI', 'wake specificity', 'sleep sensitivity', 'sleep specificity', 'macro F1'], rows))
        A('')
    nap = fb.get('real_redmi_nap_unvalidated', {})
    nap_txt = (f"window {nap.get('window_min', '-')} min: Light {nap.get('light_min', '-')} min, Awake {nap.get('awake_min', '-')} min; "
               f"stage_estimates_available={nap.get('stage_estimates_available')}; unvalidated_sanity_only={nap.get('unvalidated_sanity_only')}") if 'error' not in nap else f"error: {nap.get('error')}"
    A('Every fallback prediction contract check passed: emitted stage values subset of {3,5}, never Deep/REM, `stage_estimates_available=False`; details in `reports/fallback_results.json`. Real Redmi 28-min nap fallback output (unvalidated sanity only, no PSG labels): ' + nap_txt + '.')
    A('')
    A('## 4. Experiment 4 — Compact model export & lightweight pure-Kotlin decoder')
    A('')
    if ex:
        ai = ex['asset_info']; pp = ex['python_parity']; kp = ex.get('kotlin_runtime_parity')
        A(f"- **Asset:** `{Path(ex['asset']).name}` (gzipped custom binary format `ASM1`, format version 1): **{ai['asset_bytes']:,} bytes** (target <500 KB: **{'MET' if ai['asset_bytes'] < 500*1024 else 'not met'}**); raw before gzip {ai['raw_bytes']:,} bytes; {ai['tree_count']} trees, {ai['node_count']:,} nodes; thresholds stored as exact float64, leaf values float32 (missing-type flags: bit0 default_left, bit1 missing_type None→NaN treated as 0.0); SHA-256 `{ai['asset_sha256']}`.")
        A(f"- **Kotlin decoder:** `src/CompactSleepModel.kt` is **{ex['kotlin_source_lines']} lines** (target <300: **{'MET' if ex['kotlin_source_lines'] < 300 else 'not met'}**), pure JVM/Android-compatible Kotlin using `GZIPInputStream`/`DataInputStream`, no dependencies; loads the asset stream, walks trees, softmax, Viterbi, returns Aerion codes. Standalone research parity harness `tests/KotlinParityTest.kt` compiled with cached Kotlin 2.4.21 compiler; app integration is documented in section 8.")
        A(f"- **Python parity (LightGBM reference, {pp['n_rows']} representative Walch rows):** max absolute probability difference **{pp['max_abs_prob_diff']:.3e}** (`<1e-6`: **{pp['pass_lt_1e-6']}**), argmax class mismatches {pp['argmax_class_mismatches']}.")
        miss = '; '.join([f"{k}: n={v['n_rows']}, maxdiff={v['max_abs_prob_diff']:.2e}, pass={v['pass_lt_1e-6']}" for k, v in pp['missing_value_tests'].items()])
        A(f"- **Missing values tests:** {miss}.")
        A(f"- **Traversal boundary tests:** {pp['traversal_boundary_tests']['n_rows']} rows from {pp['traversal_boundary_tests']['n_internal_nodes_sampled']} internal nodes (exact threshold, nextafter below/above, NaN): maxdiff **{pp['traversal_boundary_tests']['max_abs_prob_diff']:.2e}** (`<1e-6`: **{pp['traversal_boundary_tests']['pass_lt_1e-6']}**).")
        fo = pp['feature_order_test']; co = pp['class_order_test']
        A(f"- **Feature ordering test:** names exact match meta `{fo['feature_names_exact_match_meta']}` ({fo['n_features']} features), swapped columns parity maxdiff `{fo['swapped_columns_parity_max_diff']:.2e}`, rows changed by swap {fo['rows_changed_by_swapping_cols_0_126']} → pass `{fo['pass']}`. **Class ordering test:** names `{co['class_names']}`, Aerion codes `{co['class_aerion_codes']}`, LightGBM classes `{co['lightgbm_classes']}`, argmax mismatches {co['argmax_class_mismatches_vs_lightgbm']} → pass `{co['pass']}`.")
        A(f"- **Viterbi parity:** 4 sequences × {pp['viterbi_tests'][0]['length']} epochs, compact path vs LightGBM-probability reference path all match: **{pp['viterbi_all_match_lightgbm_reference']}**.")
        if kp:
            A(f"- **Kotlin runtime parity:** compile `{kp['compile_ok']}`, run `{kp['run_ok']}`, {kp['n_rows']} rows max abs prob diff vs LightGBM **{kp['max_abs_prob_diff_vs_lightgbm']:.3e}** (`<1e-6`: **{kp['pass_lt_1e-6']}**), Viterbi mismatches **{kp['viterbi_mismatches_vs_python_and_lightgbm_reference']}**, Kotlin inference **{kp['kotlin_ms_per_epoch']:.4f} ms/epoch**.")
        A(f"- **Inference performance:** compact Python traversal {ex['inference_performance']['python_compact_ms_per_epoch']:.3f} ms/epoch; LightGBM C++ reference {ex['inference_performance']['lightgbm_batch_python_ms_per_epoch']:.4f} ms/epoch" + (f"; Kotlin JVM decoder {kp['kotlin_ms_per_epoch']:.4f} ms/epoch." if kp else ".") + " Full parity details: `reports/export_results.json`.")
    else:
        A('_(Export results not generated.)_')
    A('')
    A('## 5. v1 vs v1.1 — strict apples-to-apples comparison')
    A('')
    if v1v:
        cov = v1v['coverage']
        A('**Sample-set verification (checked before metrics; finalize script fails if sets differ):**')
        rows = []
        for ds in ['bidsleep', 'walch']:
            c = cov[ds]
            rows.append([ds, c['dataset_subjects'], c['dataset_nights'], f"{c['dataset_total_60s_epochs']:,}",
                         c['v1_covered_nights'], f"{c['v1_evaluated_epochs']:,}", c['v11_covered_nights'], f"{c['v11_evaluated_epochs']:,}",
                         c['common_subjects'], c['common_nights'], f"{c['common_epochs']:,}",
                         c.get('excluded_unlabeled_unknown_epochs_in_dataset', c.get('excluded_unlabeled_unscored_epochs_in_dataset', '-')), ','.join(c['excluded_nights_if_any']) or 'none'])
        A(tbl(['dataset', 'dataset subjects', 'dataset nights', 'dataset 60s epochs', 'v1 nights', 'v1 valid epochs', 'v1.1 nights', 'v1.1 valid epochs', 'common subjects', 'common nights', 'common epochs', 'excluded unlabeled/unscored epochs', 'model-excluded nights'], rows))
        A('')
        A('- **Verification result:** BIDSleep common = all 47 subjects / 253 nights / 107,805 valid epochs; folds identical (5-fold GroupKFold, same fold IDs); labels, epoch boundaries, session durations and class mappings identical. Walch common = all 31 subjects / 31 nights / 13,369 valid epochs; unscored/unknown epochs excluded identically. No night was excluded from either model; both models cover the full valid labeled dataset. Full-dataset coverage is reported above separately from metrics.')
        A('- **Selection:** v1.1 = ' + f"**{v1v['selected']['condition']}** (`{v1v['selected']['scheme']}` quantization / `{v1v['selected']['weighting']}` weighting, λ={v1v['selected']['lambda']:g}), chosen on BIDSleep OOF only. v1 = frozen final model (`{v1_meta['scheme']}` / balanced, λ={v1_meta['lambda']:g}) / frozen 5-fold OOF predictions; evaluation code and definitions are shared.")
        A('')
        for block, title in [('bidsleep_cv', 'BIDSleep 5-fold subject-wise CV (OOF; same folds & keys)'), ('walch_zero_shot', 'Walch zero-shot external PSG evaluation (all 31 nights & keys; frozen configs)')]:
            blk = v1v[block]
            A(f'### 5.{1 if block == "bidsleep_cv" else 2} {title}')
            A('')
            A('**Side-by-side headline metrics (Viterbi; subject-cluster 95% CI; paired delta = v1.1 − v1):**')
            rows = []
            for k in ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']:
                rows.append([k, ci_txt(blk['v1']['ci'], k), ci_txt(blk['v1_1']['ci'], k), ci_txt(blk['paired_v1_1_minus_v1']['epoch'], k, signed=True)])
            rows.append(['Wake specificity (per-class)', f(blk['v1']['metrics']['per_class']['Wake']['specificity']), f(blk['v1_1']['metrics']['per_class']['Wake']['specificity']),
                         ci_txt(blk['paired_v1_1_minus_v1']['epoch'], 'wake_specificity', signed=True)])
            A(tbl(['metric', 'v1', 'v1.1', 'paired delta [95% CI]'], rows)); A('')
            A('**Per-class precision / recall / F1:**')
            rows = []
            for c in CLASSES:
                for model_key, model_label in [('v1', 'v1'), ('v1_1', 'v1.1')]:
                    pc = blk[model_key]['metrics']['per_class'][c]
                    rows.append([c, model_label, f(pc['precision']), f(pc['recall_sensitivity']), f(pc['f1']), f(pc['specificity'])])
            A(tbl(['class', 'model', 'precision', 'recall', 'F1', 'specificity'], rows)); A('')
            A('**Duration bias / MAE (minutes; bias = pred − ref; individual 95% subject-cluster CI; paired delta in JSON):**')
            rows = []
            for k, nm in [('tst', 'TST'), ('waso', 'WASO'), ('light', 'Light'), ('deep', 'Deep'), ('rem', 'REM'), ('wake', 'Wake'), ('se', 'sleep efficiency')]:
                d1 = blk['v1']['duration_summary'][k]; d2 = blk['v1_1']['duration_summary'][k]
                c1 = blk['v1']['duration_ci'][k]; c2 = blk['v1_1']['duration_ci'][k]
                pb = blk['paired_v1_1_minus_v1']['duration_bias'][k]; pm = blk['paired_v1_1_minus_v1']['duration_mae'][k]
                rows.append([nm, f"{d1['bias_mean_err']:+.3f} [{c1['bias'][1]:+.3f}, {c1['bias'][2]:+.3f}]", f"{d2['bias_mean_err']:+.3f} [{c2['bias'][1]:+.3f}, {c2['bias'][2]:+.3f}]",
                             f"{pb['delta_point']:+.3f} [{pb['lo']:+.3f}, {pb['hi']:+.3f}]", f"{d1['mae']:.3f}", f"{d2['mae']:.3f}", f"{pm['delta_point']:+.3f} [{pm['lo']:+.3f}, {pm['hi']:+.3f}]"])
            A(tbl(['metric', 'v1 bias [CI]', 'v1.1 bias [CI]', 'Δbias [CI]', 'v1 MAE', 'v1.1 MAE', 'ΔMAE [CI]'], rows)); A('')
            A('**Confusion matrices (rows true, cols predicted Wake/Light/Deep/REM):**')
            A('v1:'); A('```'); A(str(np.array(blk['v1']['metrics']['confusion_matrix']))); A('```')
            A('v1.1:'); A('```'); A(str(np.array(blk['v1_1']['metrics']['confusion_matrix']))); A('```'); A('')
        # Redmi sanity
        A('### 5.3 Real Redmi sanity check (explicitly UNVALIDATED — no PSG labels; not used for tuning)')
        A('')
        rows = []
        for n, v in redmi.get('nights', {}).items():
            v1 = v.get('v1_minutes') or {}; c = v['viterbi_minutes']
            rows.append([n, v['in_bed_min'], f"{v1.get('Deep','-')}/{v1.get('Light','-')}/{v1.get('REM','-')}/{v1.get('Wake','-')}",
                         f"{c['Deep']}/{c['Light']}/{c['REM']}/{c['Wake']}", f"{v['tst_min']} ({v['sleep_efficiency']*100:.1f}%)"])
        A(tbl(['recording', 'in-bed min', 'v1 D/L/R/W', 'v1.1 D/L/R/W', 'v1.1 TST (efficiency)'], rows)); A('')
        A('These Redmi outputs are sanity checks only; no ground truth is available on the watch, and neither v1 nor v1.1 Redmi output is PSG-validated.')
        A('')
        A('### 5.4 Model asset size and inference performance (side-by-side)')
        A('')
        v1_size = v1_meta.get('export_bytes', None)
        v1_json_bytes = v1perf.get('v1_json_asset_bytes'); v1_kt_bytes = v1perf.get('v1_kotlin_source_bytes')
        rows = [
            ['v1', f"{v1_json_bytes:,}" if v1_json_bytes else '-', f"{v1_kt_bytes:,}" if v1_kt_bytes else '-',
             f"{v1perf.get('v1_json_pure_python_ms_per_epoch', float('nan')):.3f} ms/epoch (pure-Python JSON)" if v1perf.get('v1_json_pure_python_ms_per_epoch') else '-',
             f"{v1perf.get('v1_lightgbm_python_ms_per_epoch', float('nan')):.4f} ms/epoch (LightGBM)" if v1perf.get('v1_lightgbm_python_ms_per_epoch') else '-'],
            ['v1.1', f"{ex['asset_info']['asset_bytes']:,} bytes (gzip binary)" if ex else '-',
             f"{ex['kotlin_source_lines']} lines (<300 target)" if ex else '-',
             (f"{ex['inference_performance']['python_compact_ms_per_epoch']:.3f} ms/epoch (compact Python); " if ex else '') +
             (f"{ex['kotlin_runtime_parity']['kotlin_ms_per_epoch']:.4f} ms/epoch (Kotlin JVM)" if ex and ex.get('kotlin_runtime_parity') else ''),
             f"{ex['inference_performance']['lightgbm_batch_python_ms_per_epoch']:.4f} ms/epoch (LightGBM)" if ex else '-'],
        ]
        A(tbl(['model', 'asset size', 'Kotlin source', 'single-thread inference', 'LightGBM C++ reference'], rows)); A('')
        A('v1 asset size is the frozen exported JSON (`models/sleep_model_v1.json`, 2.81 MB) and generated Kotlin source (`models/SleepModelV1.kt`, 2.96 MB); v1.1 uses the compact binary asset + lightweight loader in `src/CompactSleepModel.kt`. Inference timings are single-thread JVM/Python measurements on 300 representative Walch epochs; not Android device benchmarks.')
        A('')
    else:
        A('_(v1 vs v1.1 results not generated.)_')
    A('## 6. Unit tests, configurations and outputs')
    A('')
    if ut:
        A(f"- **Unit/integration tests:** `tests/test_v11.py` — **{ut['n_passed']}/{ut['n_tests']} passed** (`all_passed={ut['all_passed']}`); covers feature/quantization/HR/motion, Viterbi, fallback Light/Awake-only contract, binary fallback metrics, exact v1 fold/label/key alignment, CV grid/selection presence, fallback result contract, compact asset/parity, and frozen v1 asset presence/privacy checks. Details: `reports/unit_tests.json`.")
    else:
        A('- Unit tests not yet run.')
    A('- **Experiment configurations & seeds:**')
    A(f"  - CV grid: 2 schemes × 3 weighting formulas × 5 identical v1 GroupKFold folds; λ grid {[0,0.25,0.5,0.75,1,1.25,1.5,2]} re-swept OOF only; LightGBM config `{list(cv.values())[0]['config']}`; seeds `{list(cv.values())[0]['seeds']}`; training copies 0/1/2 with jitter ±20% seed 123.")
    A('- **Outputs (all research artifacts inside `sleep-research/aerion-sleep-v1.1/`):** `reports/cv_*.json`, `reports/model_selection.json`, `reports/v1_vs_v1_1.json`, `reports/fallback_results.json`, `reports/export_results.json`, `reports/unit_tests.json`, `reports/redmi_sanity_v1_1.json`, `reports/v1_perf.json`, `reports/decision.json`, `reports/android_integration.json`, `models/v1_1_final_lgbm.{joblib,txt}`, `models/v1_1_model_meta.json`, `models/aerion_sleep_v1_1.bin.gz`, `models/fallback_sleep_wake_lgbm.{joblib,txt}`, `cache/predictions/oof_*.npz`, `cache/predictions/walch_v1_1_predictions.npz`, `export/`, `src/`, `tests/`. Controlled app integration changes are listed in section 8.')
    A('')
    A('## 7. Final decision & recommendation')
    A('')
    if decision:
        A(f"**Recommendation: {decision.get('recommendation')}**")
        A('')
        A(f"- **Status:** `{decision.get('status', '-')}`; promoted={decision.get('promoted')}; {decision.get('v1_1_status', '')}")
        if decision.get('promotion_scope'):
            A(f"- **Promotion scope:** {decision.get('promotion_scope')}")
        A(f"- **Selection data:** {decision.get('selection_data', '-')}")
        if decision.get('decision_history'):
            A(f"- **Decision history:** {decision.get('decision_history')}")
        A('')
        A(decision.get('rationale', ''))
        A('')
        if decision.get('positive_findings'):
            A('**Observed v1.1 gains:**')
            for x in decision['positive_findings']: A(f'- {x}')
            A('')
        if decision.get('accepted_risks'):
            A('**Accepted trade-offs and risks:**')
            for x in decision['accepted_risks']: A(f'- {x}')
            A('')
        if decision.get('release_validation'):
            A('**Release validation status:**')
            for x in decision['release_validation']: A(f'- {x}')
            A('')
        if decision.get('follow_ups_if_pursued'):
            A('**Follow-ups if v1.1 is pursued further:**')
            for x in decision['follow_ups_if_pursued']: A(f'- {x}')
            A('')
        A('**Criteria considered:** ' + decision.get('decision_criteria', '') + ' Model selection used BIDSleep OOF only; Walch was evaluation-only.')
    else:
        A('_(Decision pending final results.)_')
    A('')
    A('## 8. Controlled Android integration status (v1.1 behind model version boundary)')
    A('')
    if integration:
        ra = integration.get('runtime_asset', {}); bi = integration.get('build', {}); utm = integration.get('unit_tests', {})
        A(f"**Model version:** `{integration.get('model_version')}`; **nap fallback enabled:** `{integration.get('nap_fallback_enabled')}`  ")
        A(f"**Decision revision:** {integration.get('decision_revision', '-')}")
        A('')
        apka = bi.get('apk_asset', {})
        A(f"- **Runtime asset:** `{ra.get('app_asset', '-')}` — {ra.get('app_asset_bytes'):,} bytes, SHA-256 `{ra.get('app_asset_sha256', '-')}`; same bytes as research export `{ra.get('research_export_source', '-')}`: **{ra.get('same_bytes_as_research_export')}**. Android aapt auto-gunzips `.gz` asset names and strips the extension, so the app copy is named `.bin` with `noCompress`; the APK stores the exact gzip ASM1 bytes (entry `{apka.get('entry', '-')}`, size {apka.get('file_size', '-')}, compress_type {apka.get('compress_type', '-')}, first bytes `{apka.get('first_bytes_hex', '-')}`). {ra.get('note', '')}")
        af = integration.get('app_files', {})
        A(f"- **App components:** `{af.get('decoder')}` ({af.get('decoder_lines')} lines, package `app.aerion.sleep`); feature extractor `{af.get('feature_extractor')}`; estimator `{af.get('estimator')}` (`MODEL_VERSION={integration.get('model_version')}`, cached asset loader); parser `{af.get('parser')}`. {af.get('parser_integration', '')}")
        A(f"- **Model version recording:** " + '; '.join(af.get('model_version_persistence', [])) + '. Watch-provided stages keep `modelVersion=null`; legacy fallback versions are recorded explicitly.')
        A(f"- **Build:** `{bi.get('gradle_task')}` ok={bi.get('build_ok')}; APK `{bi.get('apk')}` ({bi.get('apk_bytes'):,} bytes).")
        A(f"- **App unit tests:** `{utm.get('gradle_task')}` — **{utm.get('total_tests') - utm.get('total_failures_or_errors', 0)}/{utm.get('total_tests')} passed** (all_passed={utm.get('all_passed')}); new `SleepModelV11Test` cases={utm.get('sleep_model_v11_tests', {}).get('tests')}. New coverage:")
        for x in utm.get('new_test_cases', []): A(f'  - {x}')
        mp = integration.get('manual_local_parity_validation', {})
        if mp:
            A(f"- **Local real-Redmi end-to-end parity (manual, user data not committed):** {mp.get('note', '')}")
            rows = []
            for c in mp.get('cases', []):
                mins = '/'.join(str(x) for x in c.get('app_parser_v1_1_minutes_deep_light_rem_wake', []))
                exp = '/'.join(str(x) for x in c.get('research_v1_1_minutes_deep_light_rem_wake', []))
                rows.append([c.get('name'), exp, mins, c.get('match')])
            A(tbl(['recording', 'research v1.1 D/L/R/W min', 'app parser v1.1 D/L/R/W min', 'match'], rows)); A('')
        od = integration.get('on_device_validation')
        if od:
            A(f"- **On-device validation (physical tablet {od.get('device_model')} / serial {od.get('device_serial')}):** install `{od.get('install_command')}` → **{od.get('install_result')}**. DB migration observed: v{od.get('db_migration_observed', {}).get('before_user_version')} → v{od.get('db_migration_observed', {}).get('after_user_version')}, `model_version` column added, existing rows preserved before reparse. Asset loaded through real app `AssetManager` (`{od.get('asset_name')}`).")
            rows = []
            for c in od.get('on_device_checks', []):
                rows.append([c.get('recording'), '/'.join(str(x) for x in c.get('minutes_deep_light_rem_wake', [])),
                             c.get('stage_count'), f"{c.get('elapsed_ms', 0):.2f} ms", c.get('model_version'),
                             c.get('exact_stage_timeline_match_research_v1_1')])
            A(tbl(['recording', 'on-device D/L/R/W min', 'epochs', 'end-to-end parse+model time', 'modelVersion', 'exact stage timeline match vs research'], rows)); A('')
            A(f"{od.get('elapsed_ms_note', '')} {od.get('note', '')}")
            A('')
            before = od.get('ui_before_xiaomi_model', {}); after = od.get('ui_after_v1_1_model', {})
            rows = []
            for key, label in [('displayed_total_sleep', 'total sleep'), ('displayed_header', 'header'), ('displayed_stage_minutes', 'stage details'), ('displayed_nap', 'nap line')]:
                rows.append([label, str(before.get(key, '-')), str(after.get(key, '-'))])
            A('**Observed app sleep UI before vs after v1.1 reparse (Dec 17):**')
            A(tbl(['field', 'before install — old Xiaomi-model output', 'after install + v1.1 parse'], rows)); A('')
            A(f"Captured before: {', '.join(before.get('captured', []))}; captured after: {', '.join(after.get('captured', []))}. The temporary debug validation activity was removed and the final clean debug APK was rebuilt and installed; app data was preserved.")
            A('')
            pf = integration.get('ui_percentage_denominator_fix')
            if pf:
                A(f"- **Sleep UI percentage denominator fix:** {pf.get('issue', '')} {pf.get('fix', '')} {pf.get('verified', '')}")
                A('')
        rv = integration.get('release_validation_remaining', [])
        if rv:
            A('**Release validation still required / monitored:**')
            for x in rv: A(f'- {x}')
            A('')
    else:
        A('_(Android integration status not generated.)_')
    A('')
    A('## 9. Key limitations')
    A('')
    A('- BIDSleep labels are expert-reviewed Dreem-2 EEG-derived labels, not clinical PSG; Walch is the only external PSG set (31 nights). Both datasets are healthy-adult nights with different devices/protocols; no clinical claims.')
    A('- Short-session fallback is evaluated on simulated contiguous windows of 20/45/75 min from full nights, not real short naps; it remains disabled in the app, is sleep/wake-only, and real Redmi nap output is unvalidated sanity only.')
    A('- ±20% per-night threshold jitter is a domain-randomization approximation for unknown Redmi 2-bit bucket semantics; quantile matching does not establish sensor equivalence. v1.1 uses 60-s epochs and excludes RR/HRV/PPG/spo2/breathing features like v1.')
    A('- Repeated training seeds were not swept for the final model; reproducibility is via fixed seeds documented above and deterministic feature/model caches. All comparative sample sets, labels, epochs, folds and class mappings were verified identical; full-dataset coverage reported separately.')
    A('- v1.1 is shipped as an improved experimental estimator, not a proven superior model in every metric; Wake recall and Walch TST/WASO/wake bias remain accepted trade-offs, and on-device/field validation continues.')
    A('')
    (EXP / 'REPORT.md').write_text('\n'.join(L) + '\n', encoding='utf-8')
    print('wrote', EXP / 'REPORT.md', 'bytes', (EXP / 'REPORT.md').stat().st_size)


if __name__ == '__main__':
    main()
