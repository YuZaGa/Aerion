"""Generate audit inputs for Xiaomi benchmark validation (local-only).

Creates:
  - real_direct/: raw watch payloads extracted verbatim from local Redmi files
  - real_hybrid/: synthetic motion blocks + original real RR/markers (format check)
  - redmi_conv/: benchmark-converter payloads from Redmi cache 1/min HR (synthetic RR)
  - wake_variants/: controlled public-night variants to investigate zero Wake predictions
"""
import os, sys, json, struct, math
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from features import quantize_enmo, pair_labels_30_to_60
from xiaomi_format import (MAGIC, packet, pack_motion_2bit, canonical_to_redmi_raw,
                           synth_payload, make_rr_packets)

ROOT = Path(__file__).resolve().parents[1]
AUDIT = ROOT / 'xiaomi_bench' / 'audit'
RAW = ROOT / 'data' / 'redmi' / 'raw'
CACHE = ROOT / 'cache'


def make_motion_packets(bed_sec, canon, n_sec):
    canon = np.asarray(canon[:n_sec], dtype=np.int16)
    if len(canon) < n_sec:
        canon = np.r_[canon, np.zeros(n_sec - len(canon), dtype=np.int16)]
    raw = canonical_to_redmi_raw(canon)
    # missing (-1) -> raw still=2 (already mapped to 2 by canonical_to_redmi_raw)
    pkts = []
    for s in range(0, n_sec, 600):
        blk = raw[s:s + 600]
        if len(blk) < 600:
            blk = np.r_[blk, np.full(600 - len(blk), 2, dtype=np.uint8)]
        pkts.append(packet(0, (bed_sec + s + 600) * 1_000_000_000, pack_motion_2bit(blk)))
    return pkts


def rr_bytes_from_payloads(payloads):
    out = []
    for pl in payloads:
        out.extend(int(b) for b in pl)
    return out


def make_rr_packets_from_bytes(bed_sec, duration_sec, rr_bytes_cycle, window_sec=600.0):
    """Tile/generate beat intervals from a sequence of RR byte values (10 ms units, mult of 4)."""
    if not rr_bytes_cycle:
        return []
    n = len(rr_bytes_cycle)
    t = 0.0; idx = 0; pkts = []
    while t < duration_sec:
        chunk_start = t; payload = bytearray()
        while t < duration_sec and (t - chunk_start) < window_sec:
            b = int(rr_bytes_cycle[idx % n]); idx += 1
            if b < 40 or b > 252 or (b & 3): b = 80
            payload.append(b)
            t += b * 0.01
        pkts.append(packet(1, int(round((bed_sec + chunk_start) * 1000)), bytes(payload)))
    return pkts


def make_rr_packets_from_hr_func(bed_sec, duration_sec, bpm_func, window_sec=600.0):
    t = 0.0; pkts = []
    while t < duration_sec:
        cs = t; payload = bytearray()
        while t < duration_sec and (t - cs) < window_sec:
            bpm = float(bpm_func(t))
            rr = int(round((60000.0 / bpm) / 40.0)) * 4
            rr = max(40, min(252, rr))
            payload.append(rr); t += rr * 0.01
        pkts.append(packet(1, int(round((bed_sec + cs) * 1000)), bytes(payload)))
    return pkts


def build_payload(bed_sec, wake_sec, motion_pkts, rr_pkts, markers=True, type101=True, marker_bed=None, marker_wake=None):
    n_sec = wake_sec - bed_sec
    pkts = []
    if type101:
        pkts.append(packet(101, bed_sec * 1_000_000_000, bytes([1, 1, 0, 0x1f])))
    pkts.extend(motion_pkts)
    pkts.extend(rr_pkts)
    if markers:
        mb = bed_sec if marker_bed is None else marker_bed
        mw = wake_sec if marker_wake is None else marker_wake
        pkts.append(packet(2, mb * 1000, b''))
        pkts.append(packet(3, mw * 1000, bytes([0xfb, 0xfa, 0xfc])))
    return b''.join(pkts)


def extract_raw_packets(buf, keep_types=(1, 2, 3, 101)):
    """Scan magic packets in a real raw buffer; select valid-looking packets by type."""
    idx = []
    p = 0
    while True:
        j = buf.find(MAGIC, p)
        if j < 0: break
        idx.append(j); p = j + 1
    out = {}
    for j in idx:
        if j + 17 > len(buf): continue
        typ = buf[j + 14]; dl = struct.unpack_from('>H', buf, j + 15)[0]
        if j + 17 + dl > len(buf): continue
        if typ not in keep_types: continue
        if typ == 1 and dl <= 300: continue
        # avoid overlapping/duplicate false magic hits: keep if previous purged packet end <= j or type1 large
        rawp = bytes(buf[j:j + 17 + dl])
        out.setdefault(typ, []).append(rawp)
    return out


def real_redmi_rr_bytes(path):
    data = Path(path).read_bytes(); buf = data[:-4]
    bed = struct.unpack_from('<I', buf, 10)[0]; wake = struct.unpack_from('<I', buf, 14)[0]
    pkts = extract_raw_packets(buf, keep_types=(1,))
    payloads = [p[17:] for p in pkts[1]]
    return bed, wake, rr_bytes_from_payloads(payloads), pkts[1]


if __name__ == '__main__':
    for sub in ['real_direct', 'real_hybrid', 'redmi_conv', 'wake_variants']:
        (AUDIT / sub).mkdir(parents=True, exist_ok=True)
    # ---- Real Redmi direct / hybrid / benchmark-converted ----
    redmi_files = {
        'redmi_dec14_night': ('redmi_dec14_night.bin', 'redmi_dec14_night'),
        'redmi_dec15_night': ('redmi_dec15_night.bin', 'redmi_dec15_night'),
        'redmi_dec17_night': ('redmi_dec17_night_snapshot.bin', 'redmi_dec17_night'),
        'redmi_dec17_nap': ('tablet_1797483720_22_t0_s8_d0_v2.bin', 'redmi_dec17_nap_tablet'),
    }
    redmi_meta = {}
    for label, (rawfn, cachekey) in redmi_files.items():
        data = (RAW / rawfn).read_bytes(); buf = data[:-4]
        idx = buf.find(MAGIC)
        direct = buf[idx:]
        (AUDIT / 'real_direct' / f'{label}.bin').write_bytes(direct)
        z = np.load(CACHE / 'redmi' / f'{cachekey}.npz')
        bed = int(z['bed_sec']); wake = int(z['wake_sec']); n_sec = wake - bed
        # hybrid: synthetic motion packets + raw real RR/marker/101 packets (markers chronological)
        rawpk = extract_raw_packets(buf)
        motion_pkts = make_motion_packets(bed, z['motion_bucket'], n_sec)
        parts = []
        if 101 in rawpk: parts.append(rawpk[101][0])
        rr_raw = sorted(rawpk.get(1, []), key=lambda p: struct.unpack_from('<Q', p, 5)[0])
        parts.extend(rr_raw)
        parts.extend(motion_pkts)
        markers = [p for t in (2, 3) for p in rawpk.get(t, [])]
        markers.sort(key=lambda p: struct.unpack_from('<Q', p, 5)[0])
        parts.extend(markers)
        (AUDIT / 'real_hybrid' / f'{label}.bin').write_bytes(b''.join(parts))
        # converter synthetic RR from watch HR (benchmark algorithm)
        conv = synth_payload(bed, wake, z['motion_bucket'], z['hr_t'], z['hr_v'], type0_ts_mode='end')
        (AUDIT / 'redmi_conv' / f'{label}.bin').write_bytes(conv)
        redmi_meta[label] = {
            'raw_file': rawfn, 'cache_key': cachekey, 'bed_sec': bed, 'wake_sec': wake,
            'window_min': int(round((wake - bed) / 60)), 'direct_payload_bytes': len(direct),
            'hybrid_payload_bytes': len(b''.join(parts)), 'conv_payload_bytes': len(conv),
            'real_rr_packets': len(rawpk.get(1, [])),
            'real_rr_bytes_count': len(rr_bytes_from_payloads([p[17:] for p in rawpk.get(1, [])])),
        }
    json.dump(redmi_meta, open(AUDIT / 'redmi_meta.json', 'w'), indent=2)

    # ---- Wake investigation variants on Walch 1066528 ----
    z = np.load(CACHE / 'walch' / '1066528.npz')
    N = 476; n_sec = N * 60
    bed = 1700000000; wake = bed + n_sec
    bucket = quantize_enmo(z['motion_enmo'], 'redmi_quantile')[:n_sec]
    ht = np.asarray(z['hr_t'], dtype=float); hv = np.asarray(z['hr_v'], dtype=float)
    ok = (ht >= 0) & (ht < n_sec) & np.isfinite(hv) & (hv > 20) & (hv < 250)
    ht = ht[ok]; hv = hv[ok]
    y = pair_labels_30_to_60(z['label30_class'])[:N]
    motion_base = make_motion_packets(bed, bucket, n_sec)
    # base (same as benchmark input)
    base_rr = make_rr_packets(ht, hv, bed, n_sec)
    base_payload = build_payload(bed, wake, motion_base, base_rr)
    variants = {}
    variants['w_base'] = base_payload
    # real Redmi RR streams tiled into this session
    bed15, wake15, rr15_bytes, _ = real_redmi_rr_bytes(RAW / 'redmi_dec15_night.bin')
    bed14, wake14, rr14_bytes, _ = real_redmi_rr_bytes(RAW / 'redmi_dec14_night.bin')
    variants['w_realredmi_dec15_rr'] = build_payload(bed, wake, motion_base, make_rr_packets_from_bytes(bed, n_sec, rr15_bytes))
    variants['w_realredmi_dec14_rr'] = build_payload(bed, wake, motion_base, make_rr_packets_from_bytes(bed, n_sec, rr14_bytes))
    # motion-only change controls (all still vs all active canonical 2 -> raw 0)
    motion_still = make_motion_packets(bed, np.zeros(n_sec, dtype=np.int8), n_sec)
    motion_active = make_motion_packets(bed, np.full(n_sec, 2, dtype=np.int8), n_sec)
    variants['w_motion_still'] = build_payload(bed, wake, motion_still, base_rr)
    variants['w_motion_active'] = build_payload(bed, wake, motion_active, base_rr)
    # diagnostic HR boosted/erratic during true Wake labels (not a benchmark input)
    def hr_base(t):
        return float(np.interp(t, ht, hv))
    ep_hr_wake = np.zeros(N)
    med = float(np.median(hv))
    for e in range(N):
        t = e * 60 + 30
        ep_hr_wake[e] = hr_base(t)
    def is_wake_time(t):
        e = min(N - 1, max(0, int(t // 60)))
        return y[e] == 0
    # high HR (~105) during reference wake epochs
    rr_high = make_rr_packets_from_hr_func(bed, n_sec, lambda t: 105.0 if is_wake_time(t) else hr_base(t))
    variants['w_wake_high_hr'] = build_payload(bed, wake, motion_base, rr_high)
    # erratic wake HR (alternating high/low) during reference wake epochs
    def hr_irreg(t):
        if is_wake_time(t):
            return 125.0 if (int(t * 1.3) % 2 == 0) else 75.0
        return hr_base(t)
    rr_irreg = make_rr_packets_from_hr_func(bed, n_sec, hr_irreg)
    variants['w_wake_irregular_hr'] = build_payload(bed, wake, motion_base, rr_irreg)
    # session markers restricted to first 25-min reference-Wake segment
    variants['w_markers_first25_wake'] = build_payload(bed, wake, motion_base, base_rr, marker_bed=bed, marker_wake=bed + 25 * 60)
    # markers restricted to last 19-min reference-Wake segment (epochs 457..476)
    variants['w_markers_last19_wake'] = build_payload(bed, wake, motion_base, base_rr,
                                                       marker_bed=bed + 457 * 60, marker_wake=bed + 476 * 60)
    # markers omitted (formatting / marker necessity test)
    variants['w_no_markers'] = build_payload(bed, wake, motion_base, base_rr, markers=False)
    for name, data in variants.items():
        (AUDIT / 'wake_variants' / f'{name}.bin').write_bytes(data)
    json.dump({'bed_sec': bed, 'wake_sec': wake, 'N60': N, 'n_sec': n_sec,
               'reference_labels_class_counts': {str(k): int(v) for k, v in zip(*np.unique(y, return_counts=True))},
               'variants': list(variants.keys())},
              open(AUDIT / 'wake_variants_meta.json', 'w'), indent=2)
    print('generated audit inputs:')
    for sub in ['real_direct', 'real_hybrid', 'redmi_conv', 'wake_variants']:
        print(' ', sub, len(list((AUDIT / sub).glob('*.bin'))))
