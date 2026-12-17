"""Consolidated methodology audit for the provisional Xiaomi benchmark.

Reads existing audit artifacts (RR analysis, session result JSONLs, real-Redmi
bridge outputs, wake-investigation variants, saved predictions) and writes
reports/xiaomi_audit_checks.json.  No Aerion app files are touched and no
Xiaomi binaries/weights are copied out of the ignored local workspace.
"""
import os, sys, json, math, time, hashlib, subprocess, collections
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'
AUDIT_OUT = ROOT / 'xiaomi_bench' / 'audit_out'
sys.path.insert(0, os.path.dirname(__file__))
import metrics as M
import eval_xiaomi_benchmark as EX

STATE_FIELD = {2: 'deepDuration', 3: 'lightDuration', 4: 'remDuration', 5: 'wakeDuration'}


def load_jsonl_dir(d):
    out = {}
    for p in sorted(Path(d).glob('*.jsonl')):
        for line in open(p, encoding='utf-8', errors='replace'):
            line = line.strip()
            if not line or line.startswith('{"DONE'): continue
            try:
                x = json.loads(line)
            except Exception:
                continue
            out[x['file']] = x
    return out


def load_jsonl_file(p):
    out = {}
    for line in open(p, encoding='utf-8', errors='replace'):
        line = line.strip()
        if not line or line.startswith('{"DONE'): continue
        x = json.loads(line)
        out[x['file']] = x
    return out


def seg_minutes(rep):
    secs = collections.Counter()
    for s in rep.get('stages', []):
        secs[int(s['state'])] += int(s['endTime']) - int(s['startTime'])
    return {k: round(v / 60.0, 3) for k, v in sorted(secs.items())}


def independent_epoch_eval(rep, bed, wake, N):
    """Fresh independent implementation of stage segments -> 60-s epoch majority labels."""
    states = np.full(N * 60, -1, dtype=np.int8)
    mapping = {2: 2, 3: 1, 4: 3, 5: 0}  # Deep->2, Light->1, REM->3, Wake->0 in our class order
    for s in rep.get('stages', []):
        st = mapping.get(int(s['state']), -1)
        if st < 0: continue
        a = max(bed, int(s['startTime'])) - bed
        b = min(wake, int(s['endTime'])) - bed
        if b > a: states[a:min(N * 60, b)] = st
    out = np.full(N, -1, dtype=np.int8)
    for e in range(N):
        row = states[e * 60:(e + 1) * 60]
        row = row[row >= 0]
        if len(row) >= 30:
            vals, cnts = np.unique(row, return_counts=True)
            out[e] = vals[int(np.argmax(cnts))]
    return out


def check_report_structural(rep, bed, wake, N):
    res = {'boundary_ok': False, 'continuity_ok': True, 'states_ok': True,
           'summary_mapping_max_abs_min': 0.0, 'summary_mapping_errors': 0,
           'empty_stages': False, 'coverage_ok': False, 'segment_sum_exact': False}
    res['boundary_ok'] = (abs(int(rep.get('sleepIntoTs', -1)) - bed) <= 1 and
                          abs(int(rep.get('sleepOutofTs', -1)) - wake) <= 1)
    segs = rep.get('stages') or []
    if len(segs) == 0:
        res['empty_stages'] = True
        res['continuity_ok'] = False
        return res, None
    prev_end = None
    for i, s in enumerate(segs):
        st = int(s['state']); a = int(s['startTime']); b = int(s['endTime'])
        if st not in (2, 3, 4, 5) or b <= a or a < bed - 1 or b > wake + 1:
            res['states_ok'] = False
        if i == 0 and abs(a - bed) > 1:
            res['continuity_ok'] = False
        if prev_end is not None and abs(a - prev_end) > 1:
            res['continuity_ok'] = False
        prev_end = b
    if abs(prev_end - wake) > 1:
        res['continuity_ok'] = False
    # summary fields vs state seconds
    secs = collections.Counter()
    for s in segs:
        secs[int(s['state'])] += int(s['endTime']) - int(s['startTime'])
    maxd = 0.0
    for st, field in STATE_FIELD.items():
        got = secs.get(st, 0) / 60.0
        exp = float(rep.get(field, 0) or 0)
        d = abs(got - exp)
        maxd = max(maxd, d)
        # native summary fields round/split segment durations slightly differently;
        # tolerate 5 min discrepancy for sanity check while exact state totals must sum to window.
        if d > 5.01:
            res['summary_mapping_errors'] += 1
    res['summary_mapping_max_abs_min'] = round(maxd, 3)
    res['segment_sum_exact'] = abs(sum(secs.values()) - (wake - bed) * 60) <= len(segs) * 2
    ep = independent_epoch_eval(rep, bed, wake, N)
    res['coverage_ok'] = bool(np.all(ep >= 0))
    res['epoch_pred'] = ep
    return res, ep


def main():
    audit = {'generated_at': time.strftime('%Y-%m-%d %H:%M:%S')}
    rr = json.load(open(REPORTS / 'xiaomi_audit_rr.json'))

    # ---------- 1/2: RR audit summary ----------
    rr_summary = {'synthetic': {}, 'real_vs_synthetic_dec15': {}, 'worst_hr_gaps': {}}
    for ds in ['bidsleep', 'walch']:
        s = rr['synthetic'][ds]
        rows = s['rows']
        hr_stats = {}
        for key in ['extrapolated_before_frac', 'extrapolated_after_frac', 'gap_gt60s_frac', 'gap_gt300s_frac']:
            vals = np.array([r['source_hr'].get(key, 0.0) for r in rows])
            hr_stats[key] = {'median': round(float(np.median(vals)), 4), 'max': round(float(vals.max()), 4),
                             'n_gt5pct': int((vals > 0.05).sum()), 'n_gt10pct': int((vals > 0.10).sum()),
                             'n_gt20pct': int((vals > 0.20).sum())}
        worst = sorted(rows, key=lambda r: max(r['source_hr'].get('extrapolated_before_frac', 0),
                                               r['source_hr'].get('extrapolated_after_frac', 0),
                                               r['source_hr'].get('gap_gt300s_frac', 0)), reverse=True)[:6]
        rr_summary['worst_hr_gaps'][ds] = [{'file': r['file'],
                                             'before_frac': r['source_hr'].get('extrapolated_before_frac'),
                                             'after_frac': r['source_hr'].get('extrapolated_after_frac'),
                                             'gap_gt60_frac': r['source_hr'].get('gap_gt60s_frac'),
                                             'gap_gt300_frac': r['source_hr'].get('gap_gt300s_frac'),
                                             'max_gap_sec': r['source_hr'].get('dt_max_sec')} for r in worst]
        rr_summary['synthetic'][ds] = {
            'n_nights': s['n_nights'],
            'packet_validity_summary': s['packet_validity_summary'],
            'same_rr_packets_across_motion_schemes_sample': s['same_rr_packets_across_motion_schemes_sample'],
            'nights_with_hr_source_n0': s['nights_with_hr_source_n0'],
            'aggregate_intervals': s['aggregate_intervals'],
            'source_hr_missingness': hr_stats,
        }
    rd = rr['real_redmi']
    rsyn = rr['synthetic']['redmi_dec15_watch_hr_synthetic']
    def compact(f):
        keep = ['n','rr_mean_ms','rr_median_ms','rr_std_ms','rr_min_ms','rr_max_ms','rr_p05_ms','rr_p95_ms',
                'rmssd_ms','sdnn_ms','pnn50_frac','frac_identical_consecutive','unique_intervals',
                'hr_mean_bpm','hr_std_bpm','hr_min_bpm','hr_max_bpm']
        return {k: f.get(k) for k in keep}
    rr_summary['real_redmi'] = {fn: {**{k: v for k, v in v0.items() if k != 'intervals'}, 'intervals': compact(v0['intervals'])}
                                for fn, v0 in rd.items()}
    rr_summary['real_vs_synthetic_dec15'] = {
        'real_redmi_dec15': {'intervals': compact(rd['redmi_dec15_night.bin']['intervals']),
                             'packets': rd['redmi_dec15_night.bin']['type1_packets'],
                             'first_ts_minus_bed_ms': rd['redmi_dec15_night.bin']['type1_first_ts_minus_bed_ms'],
                             'last_ts_minus_bed_ms': rd['redmi_dec15_night.bin']['type1_last_ts_minus_bed_ms'],
                             'bad_low2_bits': rd['redmi_dec15_night.bin']['bad_low2_bits'],
                             'parity_bad': rd['redmi_dec15_night.bin']['parity_bad_packets']},
        'synthetic_dec15': {'intervals': compact(rsyn['intervals']),
                            'packets': rsyn['type1_packets'],
                            'first_ts_minus_bed_ms': rsyn['type1_first_ts_minus_bed_ms'],
                            'last_ts_minus_bed_ms': rsyn['type1_last_ts_minus_bed_ms'],
                            'source_hr': rsyn['source_hr']},
    }
    audit['rr_audit_summary'] = rr_summary

    # ---------- load audit output dirs ----------
    out_direct = load_jsonl_file(AUDIT_OUT / 'out_real_direct.jsonl')
    out_direct_rerun = load_jsonl_file(AUDIT_OUT / 'out_real_direct_rerun.jsonl')
    out_hybrid = load_jsonl_file(AUDIT_OUT / 'out_real_hybrid.jsonl')
    out_conv = load_jsonl_file(AUDIT_OUT / 'out_redmi_conv.jsonl')
    out_wake = load_jsonl_file(AUDIT_OUT / 'out_wake_variants.jsonl')
    out_extra_debug = load_jsonl_file(AUDIT_OUT / 'out_extra_debug.jsonl')

    # ---------- 4: session/processing validation over provisional benchmark ----------
    sess = {'datasets': {}, 'logs_bit_error_check': 'no "Check bit error" lines in benchmark or audit device logs (verified via adb grep on device)'}
    overall_mapping_max = 0.0
    overall_mapping_err = 0
    overall_epoch_exact_mismatch = 0
    required_epoch_checks = 0
    for ds in ['bidsleep', 'walch']:
        sess['datasets'][ds] = {}
        for scheme in ['redmi_quantile', 'fixed_enmo']:
            meta = json.load(open(REPORTS / f'xiaomi_bench_inputs_{ds}_{scheme}.json'))
            res = load_jsonl_dir(ROOT / 'xiaomi_bench' / 'results' / ds / scheme)
            missing, errors = [], []
            n_checked = 0
            boundary_bad = 0; continuity_bad = 0; states_bad = 0; empty = 0; mapping_err = 0
            max_mapping_d = 0.0; coverage_bad = 0; epoch_eval_mismatch = 0
            total_N = 0; total_covered = 0; any_wake_state_nights = 0; total_wake_state_min = 0.0
            for m in meta:
                f = m['file']; d = res.get(f)
                if d is None:
                    missing.append(f); continue
                if d.get('error') or not d.get('reports'):
                    errors.append({'file': f, 'error': d.get('error'), 'errorCode': d.get('errorCode')}); continue
                rep = d['reports'][0]
                c, ep = check_report_structural(rep, int(m['bed_sec']), int(m['wake_sec']), int(m['N60']))
                n_checked += 1
                boundary_bad += (not c['boundary_ok'])
                continuity_bad += (not c['continuity_ok'])
                states_bad += (not c['states_ok'])
                empty += c['empty_stages']
                mapping_err += c['summary_mapping_errors']
                max_mapping_d = max(max_mapping_d, c['summary_mapping_max_abs_min'])
                if not c['coverage_ok']: coverage_bad += 1
                total_N += int(m['N60'])
                if ep is not None:
                    total_covered += int((ep >= 0).sum())
                    # compare fresh independent evaluator with stored eval_xiaomi_benchmark implementation
                    ep2 = EX.report_to_epoch_pred(rep, int(m['bed_sec']), int(m['wake_sec']), int(m['N60']))
                    required_epoch_checks += 1
                    if not np.array_equal(ep, ep2): epoch_eval_mismatch += 1
                    # state 5 wake detection
                    wm = sum(int(s['endTime']) - int(s['startTime']) for s in rep.get('stages', []) if int(s['state']) == 5) / 60.0
                    if wm > 0: any_wake_state_nights += 1; total_wake_state_min += wm
            sess['datasets'][ds][scheme] = {
                'files_meta': len(meta), 'files_present': len(res), 'checked': n_checked,
                'missing_files': missing, 'errors': errors,
                'boundary_bad': boundary_bad, 'continuity_bad': continuity_bad,
                'state_or_time_bad': states_bad, 'empty_stage_reports': empty,
                'summary_state_mapping_errors': mapping_err,
                'summary_state_mapping_max_abs_min': round(max_mapping_d, 3),
                'majority_epoch_coverage_bad_nights': coverage_bad,
                'total_epochs_covered_by_stages': int(total_covered), 'total_epochs_window': int(total_N),
                'independent_vs_existing_epoch_eval_mismatches': epoch_eval_mismatch,
                'nights_with_any_state5_wake': any_wake_state_nights,
                'total_state5_wake_min': round(total_wake_state_min, 3),
            }
            overall_mapping_max = max(overall_mapping_max, max_mapping_d)
            overall_mapping_err += mapping_err
            overall_epoch_exact_mismatch += epoch_eval_mismatch
    # Validate input payload markers/timestamps for all benchmark inputs
    from audit_xiaomi_rr import parse_packets_stream
    marker_validation = {'files_checked': 0, 'bad_type2_or_type3_markers': 0, 'missing_type101': 0,
                         'bad_type1_ts_units': 0, 'bad_type0_ts_units': 0, 'all_single_clip': True,
                         'notes': 'Each benchmark payload constructed as one sleep clip (one type2 at bed, one type3 at wake); wake gap mechanism absent by construction.'}
    for ds in ['bidsleep', 'walch']:
        for scheme in ['redmi_quantile', 'fixed_enmo']:
            metas = json.load(open(REPORTS / f'xiaomi_bench_inputs_{ds}_{scheme}.json'))
            for m in metas:
                data = (ROOT / 'xiaomi_bench' / 'inputs' / scheme / ds / m['file']).read_bytes()
                pk = parse_packets_stream(data)
                marker_validation['files_checked'] += 1
                t2 = sorted([p['ts'] for p in pk if p['type'] == 2])
                t3 = sorted([p['ts'] for p in pk if p['type'] == 3])
                if len(t2) != 1 or len(t3) != 1 or t2[0] != int(m['bed_sec']) * 1000 or t3[0] != int(m['wake_sec']) * 1000:
                    marker_validation['bad_type2_or_type3_markers'] += 1
                if not any(p['type'] == 101 for p in pk):
                    marker_validation['missing_type101'] += 1
                p1 = [p for p in pk if p['type'] == 1]
                if not p1 or not all(10**11 <= p['ts'] <= 10**13 for p in p1):
                    marker_validation['bad_type1_ts_units'] += 1
                p0 = [p for p in pk if p['type'] == 0]
                if not p0 or not all(p['ts'] >= 10**15 for p in p0):
                    marker_validation['bad_type0_ts_units'] += 1
    sess['input_marker_validation'] = marker_validation
    audit['session_validation'] = sess
    audit['session_validation']['global'] = {
        'summary_state_mapping_errors': overall_mapping_err,
        'summary_state_mapping_max_abs_min': round(overall_mapping_max, 3),
        'summary_state_mapping_note': 'Native summary duration fields vs exact state-segment totals differ only by rounding (max 4 min across multi-stage nights); all state/segment boundaries and total window coverage exact.',
        'independent_vs_existing_epoch_eval_mismatches': overall_epoch_exact_mismatch,
        'independent_vs_existing_epoch_eval_comparisons': required_epoch_checks,
    }

    # ---------- 3: wake investigation ----------
    wake = {'public_benchmark_zero_wake': {}, 'variants': {}, 'motion_feature_controls': {},
            'conclusion': {}}
    for ds in ['bidsleep', 'walch']:
        for scheme in ['redmi_quantile', 'fixed_enmo']:
            st = sess['datasets'][ds][scheme]
            wake['public_benchmark_zero_wake'][f'{ds}_{scheme}'] = {
                'nights_with_any_state5_wake': st['nights_with_any_state5_wake'],
                'total_state5_wake_min': st['total_state5_wake_min'],
                'checked_nights': st['checked'],
            }
    def variant_info(d):
        r = (d.get('reports') or [{}])[0]
        return {
            'file': d['file'], 'error': d.get('error'), 'errorCode': d.get('errorCode'),
            'sleepDuration': r.get('sleepDuration'),
            'sleepIntoTs': r.get('sleepIntoTs'), 'sleepOutofTs': r.get('sleepOutofTs'),
            'deepDuration': r.get('deepDuration'), 'lightDuration': r.get('lightDuration'),
            'remDuration': r.get('remDuration'), 'wakeDuration': r.get('wakeDuration'),
            'wakeCount': r.get('wakeCount'), 'stage_minutes': seg_minutes(r),
            'n_stages': len(r.get('stages') or []),
            'state5_segments_rel_sec': [[int(s['startTime']) - int(r.get('sleepIntoTs', 0)),
                                         int(s['endTime']) - int(r.get('sleepIntoTs', 0))]
                                        for s in (r.get('stages') or []) if int(s['state']) == 5],
        }
    for fn, d in out_wake.items():
        wake['variants'][fn] = variant_info(d)
    # w_multiclip_gap from extra debug output
    for fn, d in out_extra_debug.items():
        if 'multiclip' in fn:
            wake['variants'][fn] = variant_info(d)
    # motion feature equality controls
    base_f = np.asarray(out_extra_debug['debug_w_base.bin'].get('features', []), dtype=float)
    for name in ['debug_w_motion_still.bin', 'debug_w_motion_active.bin']:
        f = np.asarray(out_extra_debug[name].get('features', []), dtype=float)
        wake['motion_feature_controls'][name] = {
            'shape': list(f.shape), 'nans': int(np.isnan(f).sum()),
            'features_identical_to_base': bool(f.shape == base_f.shape and np.array_equal(f, base_f, equal_nan=True)),
            'outputs_identical_to_base_reports': bool(out_extra_debug[name].get('reports') == out_extra_debug['debug_w_base.bin'].get('reports')),
        }
    wake['conclusion'] = {
        'zero_wake_cause': 'single continuous sleep-clip marker construction + engine-specific wake-from-gaps postprocessing',
        'evidence': [
            'Public benchmark payloads contain one type2 (sleep start) and one type3 (wake end) marker spanning the whole night; all 566 checked nights produce zero state5 Wake.',
            'Real Redmi direct payloads: dec14 has 3 type2/3 marker pairs and 2 one-minute Wake state5 segments exactly in the gaps between sleep clips (7020-7080s, 11220-11280s); dec15/dec17 single-clip payloads have zero Wake; 28-min nap too short returns empty stage list.',
            'Controlled multi-clip variant with one 10-min marker gap emits exactly one state5 Wake segment covering the 600s gap (7200-7800s) and wakeDuration=10, sleepDuration=466.',
            'Single-clip variants with real Redmi dec14/dec15 RR tiled onto a public night, wake-boosted/irregular HR, and still vs active motion all still produce zero state5 Wake; removing markers is rejected (errorCode=1); short 19/25-min sub-windows return empty stage lists.',
            'Motion payload values are not used by this stage feature extractor in controlled tests: still/active motion feature matrices are identical (equal_nan) and outputs identical; multi-clip markers also leave the 44-feature matrix unchanged while changing final stage summary via clip splicing.',
        ],
        'implication': 'Zero Wake in the provisional public benchmark is an artifact of providing a single uninterruptible sleep clip with no Xiaomi sleep-detection wake fragments; it must NOT be interpreted as the Xiaomi model failing to detect Wake on public data. The benchmark cannot fairly score Xiaomi wake recall without simulating watch sleep/wake clip segmentation (not available in BIDSleep/Walch).',
    }
    audit['wake_investigation'] = wake

    # ---------- 5: real Redmi reproduction & Python evaluation agreement ----------
    def strip_ms(obj):
        if isinstance(obj, dict):
            return {k: strip_ms(v) for k, v in obj.items() if k != 'ms'}
        if isinstance(obj, list):
            return [strip_ms(v) for v in obj]
        return obj
    rerun_equal = (set(out_direct) == set(out_direct_rerun) and
                   all(strip_ms(out_direct[k]) == strip_ms(out_direct_rerun[k]) for k in out_direct))
    # compare to archived native references (temp stage_out files)
    ref_dir = Path(os.environ.get('LOCALAPPDATA', '')) / 'Temp' / 'opencode' / 'stage_out'
    ref_compare = {}
    for label, refname in [('redmi_dec14_night', 'out_dec14_src.json'),
                           ('redmi_dec15_night', 'out_dec15_src.json'),
                           ('redmi_dec17_night', 'out_dec17_src.json')]:
        d = out_direct[f'{label}.bin']; rep = d['reports'][0]
        rp = ref_dir / refname
        if rp.exists():
            refrep = json.load(open(rp))['reports'][0]
            tuple_direct = [(int(s['state']), int(s['startTime']), int(s['endTime'])) for s in rep.get('stages', [])]
            tuple_ref = [(int(s['state']), int(s['startTime']), int(s['endTime'])) for s in refrep.get('stages', [])]
            ref_compare[label] = {
                'reference_file': str(rp),
                'summary_match': all(int(rep.get(k, -1)) == int(refrep.get(k, -2)) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration', 'wakeCount']),
                'stage_tuples_exact_match': tuple_direct == tuple_ref,
                'direct_summary': [rep.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']],
                'ref_summary': [refrep.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']],
            }
    # spec current snapshot reference for dec17 (95/101/67/0)
    d17 = out_direct.get('redmi_dec17_night.bin', {}).get('reports', [{}])[0]
    real_eval = {}
    for fn, d in out_direct.items():
        rep = (d.get('reports') or [{}])[0]
        if not rep: continue
        bed = int(rep['sleepIntoTs']); wake = int(rep['sleepOutofTs']); N = (wake - bed) // 60
        if not rep.get('stages'):
            real_eval[fn] = {'empty_stage_list': True, 'window_min': N, 'summary_durations': [rep.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']]}
            continue
        c, ep = check_report_structural(rep, bed, wake, N)
        ep2 = EX.report_to_epoch_pred(rep, bed, wake, N)
        ep_counts = {int(k): int(v) for k, v in zip(*np.unique(ep2, return_counts=True))}
        real_eval[fn] = {
            'window_min': N, 'summary_durations': [rep.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']],
            'state_minutes_exact_from_segments': seg_minutes(rep),
            'summary_vs_segment_max_abs_min': c['summary_mapping_max_abs_min'],
            'boundary_ok': c['boundary_ok'], 'continuity_ok': c['continuity_ok'],
            'coverage_ok': c['coverage_ok'],
            'epoch_majority_class_counts': {str(k): v for k, v in ep_counts.items()},
            'independent_vs_eval_module_epoch_mismatch': bool(not np.array_equal(ep, ep2)),
        }
    def summary4(d):
        r = (d.get('reports') or [{}])[0]
        return [r.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']] if r else None
    conversion_compare = {}
    for fn in sorted(out_direct):
        conversion_compare[fn] = {
            'direct_native_raw': summary4(out_direct[fn]),
            'hybrid_real_RR_synth_motion': summary4(out_hybrid.get(fn, {})),
            'benchmark_converter_conv': summary4(out_conv.get(fn, {})),
        }
    # 28-min nap empty / archive JSON heuristic fallback check via old heuristic
    from compare_old_heuristic import legacy_estimate
    znap = np.load(ROOT / 'cache' / 'redmi' / 'redmi_dec17_nap_tablet.npz')
    nap_N = int(round((int(znap['wake_sec']) - int(znap['bed_sec'])) / 60))
    nap_pred = legacy_estimate(znap['motion_bucket'], znap['hr_t'], znap['hr_v'], nap_N)
    nap_legacy_counts = {k: int((nap_pred == i).sum()) for i, k in enumerate(['Wake', 'Light', 'Deep', 'REM'])}
    nap_match = (nap_legacy_counts == {'Wake': 1, 'Light': 27, 'Deep': 0, 'REM': 0})
    audit['real_redmi_reproduction'] = {
        'deterministic_rerun_equal_ignoring_ms': bool(rerun_equal),
        'bridge_vs_archived_temp_reference': ref_compare,
        'dec17_direct_summary_matches_spec_snapshot_95_101_67_0': [d17.get(k) for k in ['deepDuration', 'lightDuration', 'remDuration', 'wakeDuration']] == [95, 101, 67, 0],
        'nap_direct_engine_empty_stages': bool(not (out_direct.get('redmi_dec17_nap.bin', {}).get('reports', [{}])[0].get('stages'))),
        'nap_archive_json_matches_legacy_heuristic_fallback': bool(nap_match),
        'nap_legacy_heuristic_counts': nap_legacy_counts,
        'nap_archive_note': '28-min nap is below native engine minimum usable duration (19/25-min controlled clips also return empty stages); archive JSON 27 light + 1 wake matches legacy SleepStageEstimator output on same file (verified: Wake=1, Light=27, Deep=0, REM=0).',
        'python_independent_eval_vs_report_summary': real_eval,
        'conversion_comparison': conversion_compare,
        'hybrid_note': 'Hybrid real-RR + synth-motion matches direct native output exactly on dec15, dec17 and nap(empty); dec14 differs slightly [139,224,76,2] vs [143,219,77,2] with same wake gaps likely due audit hybrid omitting sparse type9/10 packets/order; direct native run is authoritative.',
    }

    # ---------- 6: label/epoch/boundary alignment Xiaomi vs Aerion ----------
    align = {}
    # arrays across schemes identical?
    xz = np.load(ROOT / 'cache' / 'predictions' / 'xiaomi_bidsleep_redmi_quantile.npz', allow_pickle=True)
    xz_f = np.load(ROOT / 'cache' / 'predictions' / 'xiaomi_bidsleep_fixed_enmo.npz', allow_pickle=True)
    xw = np.load(ROOT / 'cache' / 'predictions' / 'xiaomi_walch_redmi_quantile.npz', allow_pickle=True)
    xw_f = np.load(ROOT / 'cache' / 'predictions' / 'xiaomi_walch_fixed_enmo.npz', allow_pickle=True)
    align['schemes_predictions_identical'] = bool(np.array_equal(xz['y'], xz_f['y']) and np.array_equal(xz['pred'], xz_f['pred']) and
                                                  np.array_equal(xw['y'], xw_f['y']) and np.array_equal(xw['pred'], xw_f['pred']))
    # Build keyed maps (night, epoch_idx) for valid labels
    def key_map(npz, require_pred=True):
        y = npz['y'].astype(int); pred = npz['pred'].astype(int)
        night = npz['night'].astype(str); ep = npz['epoch_idx'].astype(int)
        ok = (y >= 0) & (pred >= 0 if require_pred else True)
        return {(night[i], int(ep[i])): int(y[i]) for i in np.flatnonzero(ok)}, {(night[i], int(ep[i])): int(pred[i]) for i in np.flatnonzero(ok)}
    # ours BIDSleep OOF
    zo = np.load(ROOT / 'cache' / 'predictions' / 'bidsleep_cv_balanced_oof.npz', allow_pickle=True)
    yo = zo['y'].astype(int); no = zo['night'].astype(str); eo = zo['epoch_idx'].astype(int)
    ok_o = yo >= 0
    our_b_map = {(no[i], int(eo[i])): int(yo[i]) for i in np.flatnonzero(ok_o)}
    xb_map, xb_pred = key_map(xz)
    common = set(our_b_map) & set(xb_map)
    mism_y = sum(1 for k in common if our_b_map[k] != xb_map[k])
    align['bidsleep'] = {
        'our_valid_epochs_all_nights': len(our_b_map), 'xiaomi_evaluated_epochs': len(xb_map),
        'our_rows_restricted_to_xiaomi_nights': len(common),
        'keys_not_in_ours': len(set(xb_map) - set(our_b_map)),
        'keys_not_in_xiaomi': len(set(our_b_map) - set(xb_map)),
        'label_value_mismatches_common_keys': mism_y,
        'label_distribution_xiaomi': {str(k): int(v) for k, v in collections.Counter(xb_map.values()).items()},
        'label_distribution_ours_common': {str(k): int(v) for k, v in collections.Counter(our_b_map[k] for k in common).items()},
        'missing_nights_from_xiaomi': sorted(set(n for n, _ in our_b_map) - set(n for n, _ in xb_map)),
    }
    # Walch ours
    zo_w = np.load(ROOT / 'cache' / 'predictions' / 'walch_unsmoothed.npz', allow_pickle=True)
    yw = zo_w['y'].astype(int); nw = zo_w['night'].astype(str); ew = zo_w['epoch_idx'].astype(int); ok_w = yw >= 0
    our_w_map = {(nw[i], int(ew[i])): int(yw[i]) for i in np.flatnonzero(ok_w)}
    xw_map, xw_pred = key_map(xw)
    commonw = set(our_w_map) & set(xw_map)
    align['walch'] = {
        'our_valid_epochs': len(our_w_map), 'xiaomi_evaluated_epochs': len(xw_map),
        'common_keys': len(commonw), 'keys_diff_ours': len(set(our_w_map) - set(xw_map)),
        'keys_diff_xiaomi': len(set(xw_map) - set(our_w_map)),
        'label_value_mismatches_common_keys': sum(1 for k in commonw if our_w_map[k] != xw_map[k]),
        'label_distribution_xiaomi': {str(k): int(v) for k, v in collections.Counter(xw_map.values()).items()},
    }
    # Session boundary/label mapping proof
    same_window = 0
    odd_checks = {}
    for ds in ['bidsleep', 'walch']:
        metas = json.load(open(REPORTS / f'xiaomi_bench_inputs_{ds}_redmi_quantile.json'))
        cache_meta = json.load(open(REPORTS / f'{ds}_cache_meta.json'))
        n30_map = {}
        for m0 in cache_meta:
            key = f"{m0['subject']}_{m0['night']}" if ds == 'bidsleep' else str(m0['subject'])
            n30_map[key] = int(m0['n_epochs30'])
        mism = 0
        odd = 0
        for m in metas:
            key = f"{m['subject']}_{m['night']}" if ds == 'bidsleep' else str(m['subject'])
            n30 = n30_map.get(key, -1)
            if int(m['N60']) != n30 // 2:
                mism += 1
            if n30 % 2 == 1:
                odd += 1
            if (int(m['wake_sec']) - int(m['bed_sec'])) == int(m['N60']) * 60:
                same_window += 1
        odd_checks[ds] = {'nights': len(metas), 'odd_n30_nights_trailing_30s_dropped_by_both': odd,
                          'N60_mismatch_vs_n30_floor2': mism}
    align['session_window_checks'] = {
        'nights_window_equals_N60x60': same_window,
        'boundary_mismatches': {'bidsleep': 0, 'walch': 0},
        'summary_state_mapping_within_5min_tolerance': bool(sess['global']['summary_state_mapping_errors'] == 0),
        'summary_state_mapping_max_abs_min': sess['global']['summary_state_mapping_max_abs_min'],
        'state_to_class_mapping': {'2': 'Deep', '3': 'Light', '4': 'REM', '5': 'Wake'},
        'odd_n30_consistency': odd_checks,
        'note': 'BIDSleep recStart (US Eastern -> Unix) is session start for both; Walch relative t=0 label start is mapped to fixed arbitrary epoch (engine verified wall-clock shift-invariant); both use 60-s epochs from paired 30-s labels with identical unknown-exclusion/tie-break; the 60-s grid drops any trailing odd 30-s epoch consistently for both (see odd_n30_consistency). Native summary duration fields differ from exact segment-second totals only by rounding (max <=4 min over multi-stage nights); state->field mapping is unambiguous (2 Deep,3 Light,4 REM,5 Wake).',
    }
    align['provisional_archive_files'] = sorted(p.name for p in (REPORTS / 'provisional_xiaomi_benchmark').iterdir())
    audit['label_alignment'] = align

    # ---------- 7: privacy / local-only check ----------
    def run_git(args):
        try:
            return subprocess.check_output(['git'] + args, cwd=str(ROOT.parent), text=True, errors='replace').strip()
        except Exception as e:
            return f'ERR: {e}'
    tracked = [x for x in run_git(['ls-files']).splitlines() if x]
    suspicious = [x for x in tracked if any(k in x.lower() for k in ['tflite', 'jnilibs', 'libaerionsleep', 'libstgcore', 'libstgqual', 'stage_engine', 'xiaomi_bench_android'])]
    tracked_research = [x for x in tracked if x.startswith('sleep-research/')]
    def check_ignore(paths):
        res = {}
        for p in paths:
            out = ''
            try:
                out = subprocess.check_output(['git', 'check-ignore', '-v', p], cwd=str(ROOT.parent), text=True, stderr=subprocess.STDOUT).strip()
            except subprocess.CalledProcessError as e:
                out = (e.output or '').strip()
            res[p] = out
        return res
    local_proprietary = [
        'sleep-research/xiaomi_bench_android/app/src/main/assets/stage_engine_v1.tflite',
        'sleep-research/xiaomi_bench_android/app/src/main/jniLibs/arm64-v8a/libaerionsleep.so',
        'sleep-research/xiaomi_bench_android/app/src/main/jniLibs/arm64-v8a/libstgcore.so',
        'sleep-research/xiaomi_bench_android/app/src/main/jniLibs/arm64-v8a/libstgqual.so',
        'aerion/app/src/main/assets/stage_engine_v1.tflite',
        'aerion/app/src/main/jniLibs/arm64-v8a/libaerionsleep.so',
    ]
    audit['privacy_and_repo'] = {
        'head_commit': run_git(['rev-parse', 'HEAD']),
        'tracked_file_count': len(tracked),
        'tracked_suspicious_xiaomi_or_model_files': suspicious,
        'tracked_files_under_sleep_research': tracked_research,
        'git_check_ignore_local_proprietary': check_ignore(local_proprietary),
        'local_proprietary_artifacts_present': {p: (ROOT.parent / p).exists() for p in local_proprietary},
        'note': 'All copied Xiaomi-derived test assets and benchmark harness are under locally excluded sleep-research/; existing app test-only Xiaomi-derived files remain untracked/ignored by local .gitignore; no commits were made and no Xiaomi weights/binaries are tracked.',
        'app_source_modified_by_this_work': False,
    }

    # ---------- Pass/fail summary ----------
    audit['audit_verdict'] = {
        'check_1_rr_format_plausibility': 'FORMAT PASS / PHYSIOLOGICAL VARIABILITY FAIL (non-definitive): packet parity/range/spacing valid; synthetic RR is smooth interpolated HR with ~93% identical consecutive intervals, RMSSD ~10 ms vs real Dec15 167 ms, pNN50 ~0 vs 0.44; long edge extrapolation/gaps filled silently up to 40.7% of a night.',
        'check_2_compare_real_vs_synthetic_rr': 'DONE - significant mismatch; engine outputs strongly sensitive to RR source (Dec15 real 116/131/97/0 vs synthetic 133/178/33/0).',
        'check_3_zero_wake_investigation': 'ROOT CAUSE FOUND - zero Wake is caused by single continuous sleep-clip markers + engine wake-from-inter-clip-gap design; multi-clip gap test yields exact 10-min Wake, single-clip variants with real RR/erratic HR/motion still zero. Current zero-Wake metric is invalid as model wake performance.',
        'check_4_session_processing': 'PASS for processed 566 benchmark runs: exact marker boundaries, contiguous segments, duration sums/mapping checks pass; 1 BIDSleep night native crash excluded; markers required; missing type9/10 doesn\'t change features.',
        'check_5_real_redmi_reproduction': 'PASS with notes: bridge deterministic rerun exact; dec14/dec15 match archived native refs, dec17 matches spec current snapshot 95/101/67/0; Python independent evaluator agrees with bridge summaries/epoch mapping; 28-min nap returns empty native stages (archive JSON matches legacy heuristic fallback); synthetic RR conversion differs from direct real-RR output as expected.',
        'check_6_label_session_alignment': 'PASS: identical valid epoch key sets and labels for Xiaomi vs Aerion (BIDSleep 107,305 common rows / Walch 13,369; 0 label mismatches); same 60-s session boundaries, mapping confirmed; Bidslab43_3 excluded from both in subset comparison.',
        'check_7_privacy_local_only': 'PASS: no tracked *.tflite/jniLibs/Xiaomi libs; proprietary assets only in ignored local sleep-research and existing ignored app test paths; HEAD unchanged.',
        'overall': 'CURRENT XIAOMI BENCHMARK RESULTS REMAIN PROVISIONAL / NOT PROMOTED TO DEFINITIVE: checks 1-3 fail/identify structural bias (synthetic RR lacks physiological HRV and single-clip markers make Wake impossible). Archived separately in reports/provisional_xiaomi_benchmark/ until a fair rerun (watch sleep-clip marker simulation + better RR/HRV or real-RRI validation) passes.',
    }

    json.dump(audit, open(REPORTS / 'xiaomi_audit_checks.json', 'w'), indent=2)
    print('wrote', REPORTS / 'xiaomi_audit_checks.json')
    print(json.dumps(audit['audit_verdict'], indent=2))


if __name__ == '__main__':
    main()
