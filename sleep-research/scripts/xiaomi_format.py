"""Synthesize watch-format payload packets for running the local Xiaomi test engine.

Local benchmark-only helper: builds the same packet stream structure the watch emits
(type 0 1 Hz 2-bit motion, type 1 RR stream, sleep/wake markers) from canonical
motion buckets + heart-rate samples so the proprietary engine can be benchmarked on
BIDSleep/Walch nights and compared with our model on identical labels/epochs.
Nothing here is used in the shipping app.
"""
import struct, io, math
import numpy as np

MAGIC = b'\xfb\xfa\xfc\xff'


def packet(typ, ts, payload=b'', parity=None):
    """Build a watch packet header+payload.

    Header byte 13 is a bit-parity bit: the total number of set bits across the whole
    packet (including byte 13) is odd.  The native engine validates this for RR packets
    and logs/corrupts data on a wrong parity, so compute it automatically.
    """
    payload = bytes(payload)
    head = MAGIC + bytes([17]) + struct.pack('<Q', int(ts)) + bytes([0, typ & 0xFF]) + struct.pack('>H', len(payload))
    body = bytearray(head + payload)
    pop = sum(b.bit_count() for i, b in enumerate(body) if i != 13) & 1
    body[13] = 1 ^ pop
    return bytes(body)


def pack_motion_2bit(values):
    """Pack 600 values (0..3) 4 per byte, MSB first, matching watch format."""
    vals = np.asarray(values, dtype=np.uint8)
    assert len(vals) % 4 == 0
    out = bytearray()
    for i in range(0, len(vals), 4):
        out.append((int(vals[i]) << 6) | (int(vals[i + 1]) << 4) | (int(vals[i + 2]) << 2) | int(vals[i + 3]))
    return bytes(out)


def canonical_to_redmi_raw(canon):
    """Inverse of our audited mapping {raw 2->still, 1->low, 0->medium, 3->high}."""
    inv = np.array([2, 1, 0, 3], dtype=np.int8)  # canon 0,1,2,3 -> raw 2,1,0,3
    canon = np.asarray(canon, dtype=np.int16)
    out = np.full(len(canon), 2, dtype=np.uint8)
    ok = canon >= 0
    out[ok] = inv[canon[ok]]
    return out


def make_rr_packets(hr_t, hr_v, start_epoch_sec, duration_sec, window_sec=600.0):
    """Generate a smooth synthetic RR stream from timestamped HR samples.

    The X-derived native parser expects type-1 payload bytes in 10 ms units as
    multiples of 4 (its PPG sample grid is 40 ms; non-multiple-of-4 bytes trigger its
    'Check bit error!' path), split into ~10-minute packets like real watch files.
    hr_t are offsets (seconds) relative to start_epoch_sec; hr_v bpm.
    """
    ht = np.asarray(hr_t, dtype=np.float64)
    hv = np.asarray(hr_v, dtype=np.float64)
    ok = np.isfinite(ht) & np.isfinite(hv) & (hv > 25) & (hv < 220)
    ht = ht[ok]; hv = hv[ok]
    if len(ht) == 0:
        return []
    order = np.argsort(ht); ht = ht[order]; hv = hv[order]
    t = 0.0
    out = []
    while t < duration_sec:
        chunk_start = t
        payload = bytearray()
        while t < duration_sec and (t - chunk_start) < window_sec:
            bpm = float(np.interp(t, ht, hv))
            rr_ms = 60000.0 / bpm
            rr_10 = int(round(rr_ms / 40.0)) * 4  # 40 ms grid (multiple of 4)
            rr_10 = max(40, min(252, rr_10))
            payload.append(rr_10)
            t += rr_10 * 0.01
        first_t = start_epoch_sec + chunk_start
        out.append(packet(1, int(round(first_t * 1000.0)), bytes(payload)))
    return out


def synth_payload(bed_sec, wake_sec, motion_canon_1hz, hr_t_offset, hr_v,
                  type0_ts_mode='end', include_type101=True, include_markers=True,
                  include_rr=True, pad_sec=0, type0_blocks_per_packet=10):
    """motion_canon_1hz: canonical buckets 0..3/-1 over [bed_sec, wake_sec) (len = window_sec).
    hr_t_offset/hr_v: HR sample offsets relative to bed_sec and bpm values.
    type0_ts_mode: 'end' (ts = block end) or 'start' (ts = block start).
    """
    bed_sec = int(bed_sec); wake_sec = int(wake_sec)
    n_sec = wake_sec - bed_sec
    canon = np.asarray(motion_canon_1hz, dtype=np.int16)
    if len(canon) < n_sec:
        canon = np.r_[canon, np.zeros(n_sec - len(canon), dtype=np.int16)]
    canon = canon[:n_sec]
    # map to raw 2-bit values; missing -> still (raw 2)
    raw = canonical_to_redmi_raw(canon)
    raw = np.where(np.asarray(motion_canon_1hz[:len(raw)]) >= 0, raw, 2).astype(np.uint8) if len(motion_canon_1hz) else raw
    packets = []
    # Optional padding with still blocks before/after (edge context)
    if pad_sec > 0:
        pre = np.full(pad_sec, 2, dtype=np.uint8)
        post = np.full(pad_sec, 2, dtype=np.uint8)
    else:
        pre = np.array([], dtype=np.uint8); post = np.array([], dtype=np.uint8)
    full_raw = np.r_[pre, raw, post]
    window_start_sec = bed_sec - pad_sec
    # Break into 600-sample (10-minute) blocks; pad end with still
    blocks = []
    for s in range(0, len(full_raw), 600):
        blk = full_raw[s:s + 600]
        if len(blk) < 600:
            blk = np.r_[blk, np.full(600 - len(blk), 2, dtype=np.uint8)]
        blocks.append((window_start_sec + s, blk))
    first_ts = bed_sec - pad_sec
    if include_type101:
        packets.append(packet(101, first_ts * 1_000_000_000, bytes([0x01, 0x01, 0x00, 0x1f]), parity=1))
    # type0 motion packets
    for start_sec, blk in blocks:
        if type0_ts_mode == 'end':
            ts = (start_sec + 600) * 1_000_000_000
        else:
            ts = start_sec * 1_000_000_000
        packets.append(packet(0, ts, pack_motion_2bit(blk), parity=1))
    # type1 RR packets: offsets are relative to window start (bed - pad)
    if include_rr:
        ht = np.asarray(hr_t_offset, dtype=np.float64)
        if pad_sec:
            ht = ht - pad_sec
        packets.extend(make_rr_packets(ht, hr_v, bed_sec - pad_sec, n_sec + 2 * pad_sec))
    # Sleep/wake markers
    if include_markers:
        packets.append(packet(2, bed_sec * 1000, b'', parity=0))
        packets.append(packet(3, wake_sec * 1000, bytes([0xfb, 0xfa, 0xfc]), parity=0))
    # Order roughly like real stream: type101, then interleave sorted? Engine likely doesn't care;
    # keep type101, motion, rr, markers sorted by timestamp for safety.
    head = [p for p in packets if p[14] == 101]
    rest = [p for p in packets if p[14] != 101]
    return b''.join(head + rest)
