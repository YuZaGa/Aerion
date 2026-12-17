"""Build §6.3 (Xiaomi benchmark methodology audit) for the single consolidated report."""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'


def read(name):
    return json.load(open(REPORTS / name, encoding='utf-8'))


def table(headers, rows):
    out = ['| ' + ' | '.join(headers) + ' |', '| ' + ' | '.join(['---'] * len(headers)) + ' |']
    for r in rows:
        out.append('| ' + ' | '.join(str(x) for x in r) + ' |')
    return '\n'.join(out)


def g(d, *keys, default='-'):
    cur = d
    for k in keys:
        if not isinstance(cur, dict) or k not in cur:
            return default
        cur = cur[k]
    return cur


def build_xiaomi_audit_lines():
    a = read('xiaomi_audit_checks.json')
    L = []
    A = L.append
    A('### 6.3 Focused methodology audit of the provisional Xiaomi benchmark')
    A('')
    A('**Audit status: CURRENT XIAOMI BENCHMARK RESULTS REMAIN PROVISIONAL / NOT DEFINITIVE.** '
      'Checks 1–2 do **not** pass physiological equivalence: the synthetic RR stream is format-valid but lacks realistic beat-to-beat variability and silently fills long HR gaps/edges. '
      'Check 3 root-caused the zero-Wake result to benchmark/marker construction (single continuous sleep clip; the native engine emits Wake from gaps between sleep clips, and a controlled multi-clip gap emits the exact gap duration as Wake). '
      'Checks 4–7 pass (with notes). The provisional result snapshot is retained separately under `reports/provisional_xiaomi_benchmark/` and was not promoted to definitive; a fair rerun needs realistic HRV/RRI handling and simulated watch sleep/wake clip markers (or real-RRI validation).')
    A('')
    A('- **Audit artifacts:** machine-readable checks `reports/xiaomi_audit_checks.json`; RR audit `reports/xiaomi_audit_rr.json`; real/bridge outputs under `sleep-research/xiaomi_bench/audit_out/`; audit scripts `scripts/audit_xiaomi_rr.py`, `scripts/gen_audit_xiaomi_inputs.py`, `scripts/audit_xiaomi_checks.py`; provisional benchmark snapshot `reports/provisional_xiaomi_benchmark/{xiaomi_benchmark_results.json,xiaomi_vs_ours.json,README_PROVISIONAL.txt}`.')
    A('- **Scope:** audit only — no changes to Aerion v1, its Android integration, `aerion/app/src/main/**`, or the exported Kotlin model were made. All Xiaomi-derived binaries/weights remain local and ignored.')
    A('')

    # ---------------- Audit 1 ----------------
    rr = a['rr_audit_summary']
    syn_b = rr['synthetic']['bidsleep']; syn_w = rr['synthetic']['walch']
    dec15 = rr['real_vs_synthetic_dec15']
    A('#### Audit 1 — RR data formatting, interpolation algorithm, distribution, missing-data handling, timing & packet validity')
    A('')
    A('**Generation / interpolation algorithm (as used for the provisional benchmark):**')
    A('- Source HR: cache `hr_t`/`hr_v` filtered to `>=0`, within session window, finite, 20 < bpm < 250; sorted by timestamp. BIDSleep HR is Apple instantaneous HR (~5 s median sampling; max gaps up to 830.8 s); Walch HR is similarly sparse (~5 s median; max gap 858.5 s). All 284 public nights had ≥1 HR sample (no night had zero HR).')
    A('- RR synthesis: for each beat time `t`, `bpm = np.interp(t, hr_t, hr_v)` (piecewise-linear interpolation between HR samples; **constant nearest-edge clamp/extrapolation** before the first and after the last HR sample); `rr_ms = 60000 / bpm`; quantized to the native watch 40 ms grid as byte value `round(rr_ms/40)*4`, clipped to bytes `40..252` (RR **400–2520 ms**); beat time advances by `byte*10 ms`; beats are split into packets of ~600 s each (packet containing beats until elapsed ≥600 s), first-beat timestamp = `bed_sec + chunk_start` in milliseconds, payload = 1 byte per interval, and header byte 13 set so total packet set-bit parity is odd.')
    A('- Packet stream per night: type 101 header, type 0 1 Hz 2-bit motion blocks (canonical buckets inverse-mapped), type 1 synthesized RR packets, and exactly one type 2 (sleep start at bed) + one type 3 (wake end) marker. No missingness/quality flag is transmitted for RR — missing HR becomes uniformly continuous synthetic RR.')
    A('')
    valid_rows = [
        ['BIDSleep', syn_b['n_nights'], g(syn_b, 'packet_validity_summary', 'nights_with_parity_bad'),
         g(syn_b, 'packet_validity_summary', 'nights_with_bad_low2'), g(syn_b, 'packet_validity_summary', 'nights_with_bad_range'),
         g(syn_b, 'packet_validity_summary', 'max_spacing_error_ms'),
         f"{g(syn_b, 'packet_validity_summary', 'rr_total_minus_window_ms_min')}..{g(syn_b, 'packet_validity_summary', 'rr_total_minus_window_ms_max')}"],
        ['Walch', syn_w['n_nights'], g(syn_w, 'packet_validity_summary', 'nights_with_parity_bad'),
         g(syn_w, 'packet_validity_summary', 'nights_with_bad_low2'), g(syn_w, 'packet_validity_summary', 'nights_with_bad_range'),
         g(syn_w, 'packet_validity_summary', 'max_spacing_error_ms'),
         f"{g(syn_w, 'packet_validity_summary', 'rr_total_minus_window_ms_min')}..{g(syn_w, 'packet_validity_summary', 'rr_total_minus_window_ms_max')}"],
    ]
    A(table(['dataset', 'nights', 'nights parity-bad', 'nights low2-bad', 'nights range-bad', 'max spacing error ms', 'RR total − window ms'], valid_rows))
    A('')
    A('- **Packet validity/timing:** all synthetic RR bytes are multiples of 4 in 400–2520 ms; all packets have valid odd-total-bit parity; zero empty packets; zero timestamp-spacing errors (each next packet first-beat timestamp equals previous packet duration sum; typed units ms for type 1/2/3, ns for type 0/101); RR stream starts at t=0 and covers the full window (+0–1040 ms overshoot). Marker validation over all 568 benchmark inputs (2 motion schemes × 284 nights): one type2 at `bed*1000`, one type3 at `wake*1000`, type101 present, 0 bad markers/units. **Format/timing audit: PASS.**')
    miss_rows = []
    for lab, s in [('BIDSleep', syn_b), ('Walch', syn_w)]:
        hm = s['source_hr_missingness']
        miss_rows.append([lab,
                          f"{hm['extrapolated_before_frac']['max']*100:.1f}% ({hm['extrapolated_before_frac']['n_gt5pct']} nights >5%)",
                          f"{hm['extrapolated_after_frac']['max']*100:.1f}% ({hm['extrapolated_after_frac']['n_gt5pct']} nights >5%)",
                          f"{hm['gap_gt60s_frac']['max']*100:.1f}% ({hm['gap_gt60s_frac']['n_gt5pct']} >5%)",
                          f"{hm['gap_gt300s_frac']['max']*100:.1f}% ({hm['gap_gt300s_frac']['n_gt5pct']} >5%)"])
    A(table(['dataset', 'max extrapolated-before edge', 'max extrapolated-after edge', 'max gap>60 s frac', 'max gap>300 s frac'], miss_rows))
    A('')
    worst = rr.get('worst_hr_gaps', {})
    b_worst = (worst.get('bidsleep') or [{}])[0]
    w_worst = (worst.get('walch') or [{}])[0]
    A(f"- **Missing-data handling finding:** outside the first/last HR sample the generator flat-extrapolates the edge HR across up to **{g(b_worst,'before_frac',default=0)*100:.1f}%–{g(b_worst,'after_frac',default=0)*100:.1f}%** of a BIDSleep night (worst {g(b_worst,'file')}: before {g(b_worst,'before_frac',default=0)*100:.1f}%, after {g(b_worst,'after_frac',default=0)*100:.1f}%; >5% after-edge on {g(syn_b,'source_hr_missingness','extrapolated_after_frac','n_gt5pct')} BIDSleep nights); internal long gaps are linearly bridged, e.g. Walch `7749105.bin` has {g(w_worst,'gap_gt300_frac',default=0)*100:.1f}% of window in >300 s gaps (max gap {g(w_worst,'max_gap_sec')} s), `1066528.bin` has {g([x for x in worst.get('walch',[]) if x['file']=='1066528.bin'][0] if any(x['file']=='1066528.bin' for x in worst.get('walch',[])) else {},'gap_gt300_frac',default=0)*100:.1f}% >300 s (max gap 858.5 s). No RR missing mask is sent to the engine. **Missing-data handling: documented, but silent fabrication over long gaps is a limitation.**")
    A('')

    # Distribution comparison table
    def compact_row(label, f):
        return [label, f.get('n'), f.get('rr_mean_ms'), f.get('rr_std_ms'),
                f"{f.get('rr_p05_ms')}–{f.get('rr_p95_ms')}", f"{f.get('rr_min_ms')}–{f.get('rr_max_ms')}",
                f.get('rmssd_ms'), f.get('pnn50_frac'), f.get('frac_identical_consecutive'),
                f.get('unique_intervals'), f"{f.get('hr_mean_bpm')} ± {f.get('hr_std_bpm')}",
                f"{f.get('hr_min_bpm')}–{f.get('hr_max_bpm')}"]
    def agg_as_f(agg):
        return {'n': '-', 'rr_mean_ms': g(agg, 'rr_mean_ms', 'mean'), 'rr_std_ms': g(agg, 'rr_std_ms', 'mean'),
                'rr_p05_ms': g(agg, 'rr_p05_ms', 'mean'), 'rr_p95_ms': g(agg, 'rr_p95_ms', 'mean'),
                'rr_min_ms': g(agg, 'rr_min_ms', 'mean'), 'rr_max_ms': g(agg, 'rr_max_ms', 'mean'),
                'rmssd_ms': g(agg, 'rmssd_ms', 'mean'), 'pnn50_frac': g(agg, 'pnn50_frac', 'mean'),
                'frac_identical_consecutive': g(agg, 'frac_identical_consecutive', 'mean'),
                'unique_intervals': g(agg, 'unique_intervals', 'mean'),
                'hr_mean_bpm': g(agg, 'hr_mean_bpm', 'mean'), 'hr_std_bpm': g(agg, 'hr_std_bpm', 'mean'),
                'hr_min_bpm': g(agg, 'hr_min_bpm', 'min'), 'hr_max_bpm': g(agg, 'hr_max_bpm', 'max')}
    rows = [
        compact_row('Synthetic BIDSleep (per-night mean, 253 nights)', agg_as_f(syn_b['aggregate_intervals'])),
        compact_row('Synthetic Walch (per-night mean, 31 nights)', agg_as_f(syn_w['aggregate_intervals'])),
        compact_row('Real Redmi Dec 15 (all intervals)', dec15['real_redmi_dec15']['intervals']),
        compact_row('Synthetic Dec 15 (from watch 1/min HR)', dec15['synthetic_dec15']['intervals']),
    ]
    A('**RR / HR distribution comparison (per-night aggregate for synthetic; real Dec 15 vs Dec-15 synthetic):**')
    A('')
    A(table(['series', 'n RR', 'mean ms', 'SD ms', 'p5–p95 ms', 'min–max ms', 'RMSSD ms', 'pNN50', 'identical-consec', 'unique RR', 'HR mean±SD', 'HR min–max'], rows))
    A('')
    A('- **Physiological plausibility verdict: FAIL.** Synthetic RR has **{:.0f}% identical consecutive intervals** (BIDSleep) / **{:.0f}%** (Walch) with **RMSSD ≈ {:.1f} / {:.1f} ms**, **pNN50 ≈ 0**, only ~14–15 unique interval values per night (because smooth interpolated HR moves slowly on a 40 ms grid). Real Redmi Dec 15 has **21% identical**, **RMSSD 167 ms**, **pNN50 0.436**, 52 unique values. Synthetic SDNN (77–81 ms) reflects slow night-long HR drift, not beat-to-beat HRV. Thus synthetic intervals are in a plausible gross range/mean but are not physiologically realistic in variability.'.format(
        g(syn_b, 'aggregate_intervals', 'frac_identical_consecutive', 'mean') * 100,
        g(syn_w, 'aggregate_intervals', 'frac_identical_consecutive', 'mean') * 100,
        g(syn_b, 'aggregate_intervals', 'rmssd_ms', 'mean'), g(syn_w, 'aggregate_intervals', 'rmssd_ms', 'mean')))
    A('')

    # ---------------- Audit 2 ----------------
    A('#### Audit 2 — Synthetic RR vs actual real Redmi Dec 15 RR, and engine outputs')
    A('')
    real = dec15['real_redmi_dec15']; syn15 = dec15['synthetic_dec15']
    A(table(['property', 'Real Redmi Dec 15 RR', 'Synthetic RR from same night HR'], [
        ['packets', real.get('packets'), syn15.get('packets')],
        ['first beat relative bed (ms)', real.get('first_ts_minus_bed_ms'), syn15.get('first_ts_minus_bed_ms')],
        ['last beat relative bed (ms)', real.get('last_ts_minus_bed_ms'), syn15.get('last_ts_minus_bed_ms')],
        ['RR mean ± SD (ms)', f"{real['intervals']['rr_mean_ms']} ± {real['intervals']['rr_std_ms']}", f"{syn15['intervals']['rr_mean_ms']} ± {syn15['intervals']['rr_std_ms']}"],
        ['RR p5 / median / p95 (ms)', f"{real['intervals']['rr_p05_ms']} / {real['intervals']['rr_median_ms']} / {real['intervals']['rr_p95_ms']}", f"{syn15['intervals']['rr_p05_ms']} / {syn15['intervals']['rr_median_ms']} / {syn15['intervals']['rr_p95_ms']}"],
        ['RR min–max (ms)', f"{real['intervals']['rr_min_ms']}–{real['intervals']['rr_max_ms']}", f"{syn15['intervals']['rr_min_ms']}–{syn15['intervals']['rr_max_ms']}"],
        ['RMSSD (ms)', real['intervals']['rmssd_ms'], syn15['intervals']['rmssd_ms']],
        ['SDNN (ms)', real['intervals']['sdnn_ms'], syn15['intervals']['sdnn_ms']],
        ['pNN50 / identical-consecutive', f"{real['intervals']['pnn50_frac']} / {real['intervals']['frac_identical_consecutive']}", f"{syn15['intervals']['pnn50_frac']} / {syn15['intervals']['frac_identical_consecutive']}"],
        ['unique interval values', real['intervals']['unique_intervals'], syn15['intervals']['unique_intervals']],
        ['HR mean ± SD (bpm)', f"{real['intervals']['hr_mean_bpm']} ± {real['intervals']['hr_std_bpm']}", f"{syn15['intervals']['hr_mean_bpm']} ± {syn15['intervals']['hr_std_bpm']}"],
        ['HR min–max bpm', f"{real['intervals']['hr_min_bpm']}–{real['intervals']['hr_max_bpm']}", f"{syn15['intervals']['hr_min_bpm']}–{syn15['intervals']['hr_max_bpm']}"],
    ]))
    A('')
    conv = a['real_redmi_reproduction'].get('conversion_comparison', {})
    cv_rows = []
    for fn in ['redmi_dec14_night.bin', 'redmi_dec15_night.bin', 'redmi_dec17_night.bin', 'redmi_dec17_nap.bin']:
        row = conv.get(fn, {})
        cv_rows.append([fn, ' / '.join(str(x) for x in (row.get('direct_native_raw') or [])),
                        ' / '.join(str(x) for x in (row.get('hybrid_real_RR_synth_motion') or [])),
                        ' / '.join(str(x) for x in (row.get('benchmark_converter_conv') or []))])
    A('Deep/Light/REM/Wake minutes from native engine on real Redmi direct payload vs hybrid/benchmark converter:')
    A('')
    A(table(['recording', 'direct native raw payload', 'hybrid: real RR + synthetic motion', 'benchmark converter: synthetic RR from watch HR'], cv_rows))
    A('')
    A('- **Result:** same night, same motion/markers, only RR source changed: real RR gives **116/131/97/0** while synthesized RR gives **133/178/33/0** (deep +17, light +47, REM −64 min). Across real recordings, the benchmark converter changes Dec 14 from 143/219/77/2 to 184/221/36/0 and Dec 17 from 95/101/67/0 to 46/172/45/0. The native engine is highly sensitive to RR variability, so the synthetic-RR benchmark cannot be treated as equivalent to native-input performance. (Hybrid real-RR + synthetic-motion matches direct exactly on Dec 15/17/nap; Dec 14 differs by 4–5 min with the same 2 Wake gaps, likely due audit hybrid omitting sparse type9/10 or ordering; direct native run is authoritative.)')
    A('')

    # ---------------- Audit 3 ----------------
    w = a['wake_investigation']
    A('#### Audit 3 — Why Xiaomi predicts zero Wake epochs on both public datasets')
    A('')
    A('- **Observed:** all 566 provisional benchmark runs checked (252×2 BIDSleep + 31×2 Walch) have **zero state-5 Wake segments / 0.0 Wake min**; both motion schemes identical. Yet the engine *can* emit Wake on real Redmi: direct Dec 14 native payload has **2 one-minute Wake segments** (state 5) at relative seconds **7020–7080** and **11220–11280**, coinciding exactly with gaps between multiple type2/type3 sleep-clip markers; Dec 15/Dec 17 (single clip) have zero Wake; the 28-min nap returns no stages (too short).')
    A('- **Controlled public-night variants** (Walch 1066528; all single-clip unless noted; values Deep/Light/REM/Wake minutes):')
    A('')
    vrows = []
    vdesc = {
        'w_base.bin': 'base single clip, synthetic RR',
        'w_realredmi_dec14_rr.bin': 'single clip, real Redmi Dec14 RR tiled',
        'w_realredmi_dec15_rr.bin': 'single clip, real Redmi Dec15 RR tiled',
        'w_wake_high_hr.bin': 'single clip, HR forced ~105 during ref Wake',
        'w_wake_irregular_hr.bin': 'single clip, erratic 75/125 HR during ref Wake',
        'w_motion_still.bin': 'single clip, all-still motion payload',
        'w_motion_active.bin': 'single clip, all-active motion payload',
        'w_markers_first25_wake.bin': 'single clip markers only on first 25 min (ref Wake-only)',
        'w_markers_last19_wake.bin': 'single clip markers only on last 19 min (ref Wake-only)',
        'w_no_markers.bin': 'type2/3 markers removed',
        'w_multiclip_gap.bin': 'two sleep clips with 10-min marker gap 7200–7800 s',
    }
    for fn, v in w['variants'].items():
        dur = f"{v.get('deepDuration')}/{v.get('lightDuration')}/{v.get('remDuration')}/{v.get('wakeDuration')}" if v.get('deepDuration') is not None else '-'
        vrows.append([fn, vdesc.get(fn, ''), dur, v.get('wakeCount'), v.get('n_stages'),
                      'rejected errorCode=' + str(v.get('errorCode')) if v.get('error') else (','.join(map(str, v.get('state5_segments_rel_sec', []))) or '-')])
    A(table(['variant', 'description', 'D/L/R/W min', 'wakeCount', 'n stages', 'Wake state5 rel sec / error'], vrows))
    A('')
    mfc = w['motion_feature_controls']
    A('- **Root cause / controls:** (i) single-clip variants with real Redmi Dec14/Dec15 RR tiled, high/irregular HR during true Wake labels, and still vs active motion **all still produce zero state5 Wake**; (ii) the stage-engine 44-feature matrix is **identical** (`equal_nan`) for still vs active motion and unchanged by motion mapping, while output changes only when markers/splicing change; (iii) removing type2/3 markers is rejected (`errorCode=1`); (iv) splitting the session markers across two clips with a **10-minute gap** makes the engine emit exactly **one Wake state5 segment covering 7200–7800 s**, `wakeDuration=10`, `wakeCount=1`, `sleepDuration=466` (=476−10). **Conclusion:** this native stage engine derives Wake from gaps between watch sleep clips (type2/3 marker stream) rather than emitting Wake states inside a single sleep clip. Supplying one continuous clip spanning the whole public night makes Wake structurally impossible; zero Wake is an artifact of our synthetic session-marker construction, not evidence that Xiaomi cannot detect Wake on comparable watch input. The zero-Wake metric and overall provisional scores require a fair rerun with realistic sleep/wake clip segmentation.')
    A('')

    # ---------------- Audit 4 ----------------
    sv = a['session_validation']
    mv = sv.get('input_marker_validation', {})
    A('#### Audit 4 — Session processing verification (boundaries, timestamps, duration, markers)')
    A('')
    A(f"- **Input marker validation:** {mv.get('files_checked')} benchmark input files checked: {mv.get('bad_type2_or_type3_markers')} bad type2/type3 markers, {mv.get('missing_type101')} missing type101, {mv.get('bad_type1_ts_units')} type1 unit issues, {mv.get('bad_type0_ts_units')} type0 unit issues; each night has exactly one type2 at label-window start and one type3 at end (`all_single_clip=True`; this is what caused Audit 3).")
    A(f"- **Processed benchmark runs (both schemes):** BIDSleep 252/253 nights: `Bidslab43_3` (541-min payload) reproducibly segfaults native engine and is excluded from both Xiaomi runs and our same-subset comparison; Walch 31/31 nights. Across all 566 checked reports: boundary mismatches **0**, segment continuity/gap/overlap errors **0**, state/time errors **0**, empty stage reports **0**; segments start/end exactly at markers; state minutes sum exactly to window. Native summary integer duration fields differ from exact segment-second totals only by rounding (max 4.0 min; field mapping 2 Deep, 3 Light, 4 REM, 5 Wake matches all segment sums within tolerance). Epoch-majority coverage is full: BIDSleep {sv['datasets']['bidsleep']['redmi_quantile']['total_epochs_covered_by_stages']:,}/{sv['datasets']['bidsleep']['redmi_quantile']['total_epochs_window']:,} epochs, Walch {sv['datasets']['walch']['redmi_quantile']['total_epochs_covered_by_stages']:,}/{sv['datasets']['walch']['redmi_quantile']['total_epochs_window']:,}. Independent fresh Python evaluator vs `eval_xiaomi_benchmark.report_to_epoch_pred`: {sv['global']['independent_vs_existing_epoch_eval_mismatches']} mismatches / {sv['global']['independent_vs_existing_epoch_eval_comparisons']} reports. Device logs scanned for `Check bit error`: none in benchmark or audit logs. **PASS.**")
    A('')

    # ---------------- Audit 5 ----------------
    rp = a['real_redmi_reproduction']
    A('#### Audit 5 — Independent reproduction on real Redmi recordings; native bridge vs Python evaluation')
    A('')
    A(f"- **Deterministic bridge rerun:** rerunning all 4 direct real-Redmi payloads produced identical reports ignoring timing (`ms`): **{rp.get('deterministic_rerun_equal_ignoring_ms')}**.")
    refs = rp.get('bridge_vs_archived_temp_reference', {})
    for k, v in refs.items():
        A(f"- **{k} vs archived native reference:** summary match **{v.get('summary_match')}**, stage tuples exact **{v.get('stage_tuples_exact_match')}**; direct {v.get('direct_summary')} vs ref {v.get('ref_summary')}.")
    A(f"- **Dec 17 direct summary matches spec/tablet snapshot 95/101/67/0:** **{rp.get('dec17_direct_summary_matches_spec_snapshot_95_101_67_0')}** (a stale temp `stage_out/out_dec17_src.json` showed 46/172/45/0 despite same input hash and was not used as engine reference).")
    A(f"- **Nap:** 28-min nap direct engine returns empty stage list (below native usable duration; controlled 19/25-min clips also empty). The archive nap JSON (27 Light + 1 Wake, 0 Deep/REM) matches legacy `SleepStageEstimator` heuristic output exactly: counts `{rp.get('nap_legacy_heuristic_counts')}`; archive nap result is heuristic fallback, not Xiaomi native engine. **PASS with notes.**")
    re = rp['python_independent_eval_vs_report_summary']
    rows = []
    for fn, v in re.items():
        if v.get('empty_stage_list'):
            rows.append([fn, v.get('window_min'), 'empty native stages', '-', '-', '-'])
        else:
            rows.append([fn, v.get('window_min'), '/'.join(map(str, v.get('summary_durations', []))),
                         v.get('summary_vs_segment_max_abs_min'), v.get('coverage_ok'),
                         v.get('independent_vs_eval_module_epoch_mismatch')])
    A(table(['real recording', 'window min', 'native summary D/L/R/W', 'summary vs segment max abs min', 'epoch coverage full', 'Python eval mismatch'], rows))
    A('')
    A('- **Bridge ↔ Python agreement:** for every non-empty real report, independent Python state-minute reconstruction reproduces native summary fields within rounding (max 1.5 min for Dec 14 due multi-segment rounding; ≤0.5 min Dec 15/17), epoch-majority coverage is full, and fresh independent evaluator equals existing eval module (0 mismatches). Conversion-path reproduction on real recordings is shown in Audit 2: direct native vs benchmark-converted payload differs substantially because synthetic RR lacks HRV; this confirms the limitation rather than an evaluator disagreement.')
    A('')

    # ---------------- Audit 6 ----------------
    al = a['label_alignment']
    A('#### Audit 6 — Same valid epochs, label mapping and session boundaries for Xiaomi and Aerion')
    A('')
    A(f"- **BIDSleep:** Aerion valid epochs all nights **{al['bidsleep']['our_valid_epochs_all_nights']:,}** (253 nights) vs Xiaomi **{al['bidsleep']['xiaomi_evaluated_epochs']:,}** (252 nights; only `Bidslab43_3` missing). Restricted to the 252 Xiaomi nights: **{al['bidsleep']['our_rows_restricted_to_xiaomi_nights']:,}** common epoch keys, **{al['bidsleep']['label_value_mismatches_common_keys']}** label value mismatches; label distributions identical across classes; only key difference is 500 epochs from the one excluded night.")
    A(f"- **Walch:** Aerion **{al['walch']['our_valid_epochs']:,}** vs Xiaomi **{al['walch']['xiaomi_evaluated_epochs']:,}** valid epochs; common keys **{al['walch']['common_keys']:,}**, keys diff ours **{al['walch']['keys_diff_ours']}**, keys diff Xiaomi **{al['walch']['keys_diff_xiaomi']}**, label mismatches **{al['walch']['label_value_mismatches_common_keys']}**.")
    A(f"- **Session boundaries/labels:** all 284 benchmark nights have window duration == N60×60 s; marker boundaries match meta; same 60-s grid paired from 30-s labels with identical unknown exclusion and first-half tie-break; odd n30 nights where trailing 30 s is consistently dropped: BIDSleep **{al['session_window_checks']['odd_n30_consistency']['bidsleep']['odd_n30_nights_trailing_30s_dropped_by_both']}/253**, Walch **{al['session_window_checks']['odd_n30_consistency']['walch']['odd_n30_nights_trailing_30s_dropped_by_both']}/31**; N60 vs floor(n30/2) mismatches **0**. BIDSleep uses recStart (US Eastern→Unix) as both session starts; Walch uses relative t=0 for Aerion and a fixed arbitrary absolute offset for Xiaomi on the same relative epoch grid (engine verified wall-clock shift invariant). State mapping to class fields confirmed; motion schemes give identical Xiaomi predictions. **PASS.**")
    A('')

    # ---------------- Audit 7 ----------------
    pv = a['privacy_and_repo']
    A('#### Audit 7 — Proprietary artifacts local-only and out of public repository')
    A('')
    A(f"- **Git check:** HEAD unchanged `{pv.get('head_commit')}`; {pv.get('tracked_file_count')} tracked files; tracked suspicious Xiaomi/model files **{pv.get('tracked_suspicious_xiaomi_or_model_files')}**; tracked files under `sleep-research/` **{pv.get('tracked_files_under_sleep_research')}**.")
    A('- **Ignore rules:** local benchmark assets under `sleep-research/xiaomi_bench_android/` (`.tflite`, `libaerionsleep.so`, `libstgcore.so`, `libstgqual.so`) are covered by local-only `.git/info/exclude:8:sleep-research/`; the pre-existing app test-only `aerion/app/src/main/assets/stage_engine_v1.tflite` and `jniLibs/` remain ignored by `.gitignore` and untouched. No Xiaomi binaries/weights were committed, copied to public paths, or uploaded; no Aerion v1/Android files were modified by this audit (no commit was made). **PASS.**')
    A('')

    # ---------------- Verdict ----------------
    v = a['audit_verdict']
    A('#### Audit verdict summary')
    A('')
    A(table(['audit item', 'status / finding'], [
        ['1. RR formatting & physiological plausibility', v['check_1_rr_format_plausibility']],
        ['2. Real vs synthetic RR + engine outputs', v['check_2_compare_real_vs_synthetic_rr']],
        ['3. Zero-Wake cause investigation', v['check_3_zero_wake_investigation']],
        ['4. Session/engine processing correctness', v['check_4_session_processing']],
        ['5. Real-Redmi reproduction & bridge/Python agreement', v['check_5_real_redmi_reproduction']],
        ['6. Valid epochs/labels/boundaries alignment', v['check_6_label_session_alignment']],
        ['7. Local-only proprietary assets', v['check_7_privacy_local_only']],
        ['Overall', v['overall']],
    ]))
    A('')
    A('**Disposition:** provisional Xiaomi benchmark results are archived separately (`reports/provisional_xiaomi_benchmark/`) and remain **provisional**; do not present them as a definitive comparison or claim Xiaomi is wake-blind based on them until a fair rerun (with simulated watch sleep/wake clip markers and physiologically realistic or real RRI/HRV) passes. Our own Aerion v1 model results in §5–§6.1 and the legacy heuristic comparison in §5.6 are unaffected by this audit; Aerion v1 and its Android integration were not modified.')
    A('')
    return L
