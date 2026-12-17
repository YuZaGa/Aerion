"""Audit 1/2: validate synthetic RR payloads and compare with real Redmi RR streams."""
import os, sys, json, struct, math, time
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, os.path.dirname(__file__))
from xiaomi_format import MAGIC, synth_payload, packet

REPORTS = ROOT / 'reports'
BENCH_IN = ROOT / 'xiaomi_bench' / 'inputs'


def parse_packets_stream(data):
    """Strict sequential packet parser for our generated payloads."""
    out = []
    pos = 0
    n = len(data)
    while pos < n:
        if pos + 17 > n:
            raise ValueError(f'truncated header at {pos}/{n}')
        if data[pos:pos + 4] != MAGIC:
            raise ValueError(f'bad magic at {pos}: {data[pos:pos+4].hex()}')
        hl = data[pos + 4]
        ts = struct.unpack_from('<Q', data, pos + 5)[0]
        par = data[pos + 13]
        typ = data[pos + 14]
        dl = struct.unpack_from('>H', data, pos + 15)[0]
        payload = data[pos + 17:pos + 17 + dl]
        if len(payload) != dl:
            raise ValueError(f'truncated payload at {pos}')
        out.append({'pos': pos, 'hl': hl, 'ts': ts, 'par': par, 'type': typ, 'dl': dl, 'payload': payload})
        pos += 17 + dl
    return out


def parity_ok(pkt_bytes):
    return (sum(b.bit_count() for b in pkt_bytes) & 1) == 1


def decode_type1_packets(packets):
    """Return per-packet timestamps (ms) and concatenated RR intervals (ms)."""
    pk = sorted([p for p in packets if p['type'] == 1], key=lambda p: p['ts'])
    ts = []
    intervals = []
    packets_stats = []
    for p in pk:
        vals = np.frombuffer(p['payload'], dtype=np.uint8).astype(np.int32) * 10
        ts.append(p['ts'])
        intervals.append(vals)
        packets_stats.append({'ts': int(p['ts']), 'n': int(len(vals)), 'sum_ms': int(vals.sum()),
                              'min_ms': int(vals.min()), 'max_ms': int(vals.max())})
    cat = np.concatenate(intervals) if intervals else np.array([], dtype=np.int32)
    return pk, np.array(ts, dtype=np.int64), cat, packets_stats


def interval_features(rr_ms):
    rr = np.asarray(rr_ms, dtype=np.float64)
    if len(rr) == 0:
        return {'n': 0}
    hr = 60000.0 / rr
    diff = np.diff(rr) if len(rr) > 1 else np.array([])
    rmssd = float(np.sqrt(np.mean(diff ** 2))) if len(diff) else 0.0
    sdnn = float(np.std(rr))
    return {
        'n': int(len(rr)),
        'rr_mean_ms': round(float(rr.mean()), 2), 'rr_median_ms': round(float(np.median(rr)), 2),
        'rr_std_ms': round(sdnn, 2), 'rr_min_ms': round(float(rr.min()), 1), 'rr_max_ms': round(float(rr.max()), 1),
        'rr_p01_ms': round(float(np.percentile(rr, 1)), 1), 'rr_p05_ms': round(float(np.percentile(rr, 5)), 1),
        'rr_p25_ms': round(float(np.percentile(rr, 25)), 1), 'rr_p75_ms': round(float(np.percentile(rr, 75)), 1),
        'rr_p95_ms': round(float(np.percentile(rr, 95)), 1), 'rr_p99_ms': round(float(np.percentile(rr, 99)), 1),
        'rmssd_ms': round(rmssd, 2),
        'sdnn_ms': round(sdnn, 2),
        'pnn50_frac': round(float(np.mean(np.abs(diff) > 50.0)), 5) if len(diff) else 0.0,
        'frac_identical_consecutive': round(float(np.mean(diff == 0)), 4) if len(diff) else 0.0,
        'unique_intervals': int(len(np.unique(rr))),
        'hr_mean_bpm': round(float(hr.mean()), 2), 'hr_std_bpm': round(float(hr.std()), 2),
        'hr_min_bpm': round(float(hr.min()), 2), 'hr_max_bpm': round(float(hr.max()), 2),
        'hr_p05_bpm': round(float(np.percentile(hr, 5)), 2), 'hr_p95_bpm': round(float(np.percentile(hr, 95)), 2),
        'frac_below_40bpm': round(float(np.mean(hr < 40)), 5),
        'frac_above_120bpm': round(float(np.mean(hr > 120)), 5),
        'rr_mod4_all_zero': bool(np.all(rr.astype(int) % 40 == 0)),  # bytes*10 and byte%4==0 => ms%40==0
    }


def source_hr_stats(z, n_sec):
    ht = np.asarray(z['hr_t'], dtype=np.float64); hv = np.asarray(z['hr_v'], dtype=np.float64)
    ok = (ht >= 0) & (ht < n_sec) & np.isfinite(hv) & (hv > 20) & (hv < 250)
    ht = ht[ok]; hv = hv[ok]
    if len(ht) == 0:
        return {'n': 0}
    order = np.argsort(ht); ht = ht[order]; hv = hv[order]
    dt = np.diff(ht) if len(ht) > 1 else np.array([0.0])
    # fraction of window outside first..last sample (extrapolated flat) and in long gaps
    before = max(0.0, float(ht[0])) / n_sec
    after = max(0.0, float(n_sec - ht[-1])) / n_sec
    gap_gt60 = float(np.sum(dt[dt > 60]) / n_sec) if len(dt) else 0.0
    gap_gt300 = float(np.sum(dt[dt > 300]) / n_sec) if len(dt) else 0.0
    return {
        'n': int(len(ht)), 'mean': round(float(hv.mean()), 2), 'min': round(float(hv.min()), 2),
        'max': round(float(hv.max()), 2), 'std': round(float(hv.std()), 2),
        'dt_median_sec': round(float(np.median(dt)), 2), 'dt_max_sec': round(float(dt.max()), 1),
        'extrapolated_before_frac': round(before, 4), 'extrapolated_after_frac': round(after, 4),
        'gap_gt60s_frac': round(gap_gt60, 4), 'gap_gt300s_frac': round(gap_gt300, 4),
    }


def analyze_payload_file(path, meta):
    data = Path(path).read_bytes()
    packets = parse_packets_stream(data)
    # packet validity
    par_bad = 0
    for p in packets:
        b = data[p['pos']:p['pos'] + 17 + p['dl']]
        if not parity_ok(b):
            par_bad += 1
    types = {}
    for p in packets:
        types[str(p['type'])] = types.get(str(p['type']), 0) + 1
    pk, t1ts, rr, pstats = decode_type1_packets(packets)
    # type1 raw byte validation
    bad_low2 = 0; bad_range = 0; bad_len = 0
    for p in pk:
        if len(p['payload']) == 0:
            bad_len += 1
        for b in p['payload']:
            if b & 3: bad_low2 += 1
            if not (40 <= b <= 252): bad_range += 1
    ts_diff = np.diff(t1ts) if len(t1ts) > 1 else np.array([0])
    # expected spacing: each packet's sum of interval ms should equal next timestamp diff
    spacing_err = []
    for i in range(len(pk) - 1):
        s = sum(b * 10 for b in pk[i]['payload'])
        spacing_err.append(abs(int(t1ts[i + 1] - t1ts[i]) - s))
    total_interval_ms = int(rr.sum()) if len(rr) else 0
    bed = int(meta['bed_sec']); wake = int(meta['wake_sec'])
    return {
        'file': meta['file'], 'bytes': len(data), 'packet_types': types,
        'parity_bad_packets': int(par_bad),
        'type1_packets': len(pk),
        'type1_first_ts_minus_bed_ms': int(t1ts[0] - bed * 1000) if len(t1ts) else None,
        'type1_last_ts_minus_bed_ms': int(t1ts[-1] - bed * 1000) if len(t1ts) else None,
        'type1_ts_diff_ms_min': int(ts_diff.min()) if len(ts_diff) else None,
        'type1_ts_diff_ms_median': float(np.median(ts_diff)) if len(ts_diff) else None,
        'type1_ts_diff_ms_max': int(ts_diff.max()) if len(ts_diff) else None,
        'type1_spacing_error_ms_max': int(max(spacing_err)) if spacing_err else 0,
        'type1_bad_low2_bits': int(bad_low2), 'type1_bad_range': int(bad_range), 'type1_empty_packets': int(bad_len),
        'rr_total_ms': total_interval_ms, 'window_ms': (wake - bed) * 1000,
        'rr_total_minus_window_ms': total_interval_ms - (wake - bed) * 1000,
        'intervals': interval_features(rr),
    }


def aggregate_feature_dicts(items, prefix=''):
    keys = ['n', 'rr_mean_ms', 'rr_median_ms', 'rr_std_ms', 'rr_min_ms', 'rr_max_ms', 'rr_p01_ms', 'rr_p05_ms',
            'rr_p25_ms', 'rr_p75_ms', 'rr_p95_ms', 'rr_p99_ms', 'rmssd_ms', 'sdnn_ms', 'pnn50_frac',
            'frac_identical_consecutive', 'unique_intervals', 'hr_mean_bpm', 'hr_std_bpm', 'hr_min_bpm',
            'hr_max_bpm', 'hr_p05_bpm', 'hr_p95_bpm', 'frac_below_40bpm', 'frac_above_120bpm']
    out = {}
    for k in keys:
        vals = [it[k] for it in items if k in it]
        if not vals: continue
        out[prefix + k] = {
            'mean': round(float(np.mean(vals)), 3), 'std': round(float(np.std(vals)), 3),
            'min': round(float(np.min(vals)), 3), 'median': round(float(np.median(vals)), 3),
            'max': round(float(np.max(vals)), 3),
        }
    return out


def real_redmi_rr(path):
    data = Path(path).read_bytes(); buf = data[:-4]
    bed = struct.unpack_from('<I', buf, 10)[0]; wake = struct.unpack_from('<I', buf, 14)[0]
    magic = MAGIC; p = 0; pk = []; parity_bad = 0; all_types = {}
    while True:
        j = buf.find(magic, p)
        if j < 0: break
        p = j + 1
        if j + 17 > len(buf): continue
        ts = struct.unpack_from('<Q', buf, j + 5)[0]; typ = buf[j + 14]; dl = struct.unpack_from('>H', buf, j + 15)[0]
        if j + 17 + dl > len(buf): continue
        if typ == 1 and dl > 300 and len(pk) < 200:
            rawb = buf[j:j + 17 + dl]
            # ensure raw packet parity: total set bits odd
            if not parity_ok(rawb): parity_bad += 1
            pk.append({'ts': int(ts), 'payload': bytes(buf[j + 17:j + 17 + dl])})
            all_types['1'] = all_types.get('1', 0) + 1
    pk_sorted = sorted(pk, key=lambda x: x['ts'])
    intervals = [np.frombuffer(x['payload'], dtype=np.uint8).astype(np.int32) * 10 for x in pk_sorted]
    rr = np.concatenate(intervals) if intervals else np.array([], dtype=np.int32)
    t1ts = np.array([x['ts'] for x in pk_sorted], dtype=np.int64)
    ts_diff = np.diff(t1ts) if len(t1ts) > 1 else np.array([0])
    bad_low2 = sum(int(b & 3 != 0) for x in pk_sorted for b in x['payload'])
    bad_range = sum(int(not (40 <= b <= 252)) for x in pk_sorted for b in x['payload'])
    feats = interval_features(rr)
    return {
        'file': Path(path).name, 'bed_sec': int(bed), 'wake_sec': int(wake),
        'window_min': int(round((wake - bed) / 60.0)),
        'type1_packets': len(pk_sorted),
        'type1_first_ts_minus_bed_ms': int(t1ts[0] - bed * 1000) if len(t1ts) else None,
        'type1_last_ts_minus_bed_ms': int(t1ts[-1] - bed * 1000) if len(t1ts) else None,
        'type1_ts_diff_ms_min': int(ts_diff.min()) if len(ts_diff) else None,
        'type1_ts_diff_ms_median': float(np.median(ts_diff)) if len(ts_diff) else None,
        'type1_ts_diff_ms_max': int(ts_diff.max()) if len(ts_diff) else None,
        'parity_bad_packets': int(parity_bad), 'bad_low2_bits': int(bad_low2), 'bad_range': int(bad_range),
        'intervals': feats,
    }


if __name__ == '__main__':
    out = {'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'), 'synthetic': {}, 'real_redmi': {}}
    # Synthetic benchmark inputs: analyze redmi_quantile payloads; verify RR identical in fixed_enmo for a sample
    for dataset in ['bidsleep', 'walch']:
        meta = json.load(open(REPORTS / f'xiaomi_bench_inputs_{dataset}_redmi_quantile.json'))
        rows = []
        for i, m in enumerate(meta):
            p = BENCH_IN / 'redmi_quantile' / dataset / m['file']
            r = analyze_payload_file(p, m)
            if dataset == 'bidsleep':
                z = np.load(ROOT / 'cache' / 'bidsleep' / f"{m['subject']}_{m['night']}.npz")
            else:
                z = np.load(ROOT / 'cache' / 'walch' / f"{m['subject']}.npz")
            r['source_hr'] = source_hr_stats(z, int(m['n_sec']))
            rows.append(r)
            if (i + 1) % 50 == 0:
                print(f'  analyzed {dataset} {i+1}/{len(meta)}', flush=True)
        # verify same RR payload in fixed_enmo scheme for first 5 nights (and same byte length)
        same_rr = []
        for m in meta[:5]:
            d1 = (BENCH_IN / 'redmi_quantile' / dataset / m['file']).read_bytes()
            d2 = (BENCH_IN / 'fixed_enmo' / dataset / m['file']).read_bytes()
            p1 = parse_packets_stream(d1); p2 = parse_packets_stream(d2)
            rr1 = [(p['ts'], p['payload']) for p in p1 if p['type'] == 1]
            rr2 = [(p['ts'], p['payload']) for p in p2 if p['type'] == 1]
            same_rr.append(rr1 == rr2)
        out['synthetic'][dataset] = {
            'n_nights': len(rows), 'rows': rows,
            'aggregate_intervals': aggregate_feature_dicts([r['intervals'] for r in rows]),
            'aggregate_source_hr': aggregate_feature_dicts([r['source_hr'] for r in rows]),
            'packet_validity_summary': {
                'nights_with_parity_bad': sum(1 for r in rows if r['parity_bad_packets'] > 0),
                'nights_with_bad_low2': sum(1 for r in rows if r['type1_bad_low2_bits'] > 0),
                'nights_with_bad_range': sum(1 for r in rows if r['type1_bad_range'] > 0),
                'nights_with_empty_packet': sum(1 for r in rows if r['type1_empty_packets'] > 0),
                'max_spacing_error_ms': max(r['type1_spacing_error_ms_max'] for r in rows),
                'first_ts_offset_ms_min': min(r['type1_first_ts_minus_bed_ms'] for r in rows),
                'first_ts_offset_ms_max': max(r['type1_first_ts_minus_bed_ms'] for r in rows),
                'rr_total_minus_window_ms_min': min(r['rr_total_minus_window_ms'] for r in rows),
                'rr_total_minus_window_ms_max': max(r['rr_total_minus_window_ms'] for r in rows),
            },
            'same_rr_packets_across_motion_schemes_sample': bool(all(same_rr)),
            'nights_with_hr_source_n0': sum(1 for r in rows if r['source_hr'].get('n', 0) == 0),
            'source_hr_extrapolated_before_frac_max': max(r['source_hr'].get('extrapolated_before_frac', 0) for r in rows),
            'source_hr_extrapolated_after_frac_max': max(r['source_hr'].get('extrapolated_after_frac', 0) for r in rows),
            'source_hr_gap_gt300s_frac_max': max(r['source_hr'].get('gap_gt300s_frac', 0) for r in rows),
        }
        print(dataset, 'done; aggregate RR mean', out['synthetic'][dataset]['aggregate_intervals'].get('rr_mean_ms'),
              'rmssd', out['synthetic'][dataset]['aggregate_intervals'].get('rmssd_ms'))
    # Real Redmi raw files
    raw_dir = ROOT / 'data' / 'redmi' / 'raw'
    real_files = ['redmi_dec14_night.bin', 'redmi_dec15_night.bin', 'redmi_dec17_night_snapshot.bin',
                  'redmi_dec17_nap.bin', 'tablet_1797483720_22_t0_s8_d0_v2.bin']
    for fn in real_files:
        r = real_redmi_rr(raw_dir / fn)
        out['real_redmi'][fn] = r
    # Synthetic RR from the Dec15 Redmi cache (used as comparison for real Dec15)
    z = np.load(ROOT / 'cache' / 'redmi' / 'redmi_dec15_night.npz')
    bed = int(z['bed_sec']); wake = int(z['wake_sec'])
    payload = synth_payload(bed, wake, z['motion_bucket'], z['hr_t'], z['hr_v'], type0_ts_mode='end')
    # write temp for analyzer
    tmp = REPORTS / '_tmp_synth_dec15.bin'; tmp.write_bytes(payload)
    syn_meta = {'file': 'synthetic_dec15_from_watch_hr.bin', 'bed_sec': bed, 'wake_sec': wake}
    syn = analyze_payload_file(tmp, syn_meta)
    syn['source_hr'] = source_hr_stats(z, wake - bed)
    out['synthetic']['redmi_dec15_watch_hr_synthetic'] = syn
    tmp.unlink(missing_ok=True)
    json.dump(out, open(REPORTS / 'xiaomi_audit_rr.json', 'w'), indent=2)
    print('wrote', REPORTS / 'xiaomi_audit_rr.json')
