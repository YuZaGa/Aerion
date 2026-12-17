"""Parser for Redmi Watch 2 Lite raw ACTIVITY_SLEEP (v2, type=0 subtype=8) files.

Returns session metadata, 1 Hz raw motion buckets (0..3), HR samples (timestamp, bpm),
and RR intervals (archived only; not used by v1 features).
No Xiaomi proprietary code/assets are used here; format description follows the
research spec and existing app parser documentation.
"""
import struct, math, datetime
from pathlib import Path
import numpy as np

MAGIC = b'\xfb\xfa\xfc\xff'

def normalize_ts_ms(ts):
    if ts > 100_000_000_000_000:
        return ts / 1_000_000
    if ts > 10_000_000_000:
        return float(ts)
    return float(ts) * 1000.0

def parse_redmi(path):
    data = Path(path).read_bytes()
    buf = data[:-4]
    pos = 9
    is_awake = buf[pos]; pos += 1
    bed = struct.unpack_from('<I', buf, pos)[0]; pos += 4
    wake = struct.unpack_from('<I', buf, pos)[0]; pos += 4
    hr_unit, hr_count = struct.unpack_from('<HH', buf, pos); pos += 4
    hr_first = struct.unpack_from('<I', buf, pos)[0]; pos += 4
    hrs = np.frombuffer(buf[pos:pos + hr_count], dtype=np.uint8).astype(np.float32)
    pos += hr_count
    spo2_unit, spo2_count = struct.unpack_from('<HH', buf, pos); pos += 4
    if spo2_count > 0:
        # section has first uint32 then count bytes (empty on Redmi Watch 2 Lite)
        pos += 4 + spo2_count

    idx = []
    i = pos
    while True:
        j = buf.find(MAGIC, i)
        if j < 0: break
        idx.append(j); i = j + 1

    motion_sec = {}
    motion_packet_starts = []
    rr_events = []  # (timestamp_sec, interval_ms)
    packet_types = {}
    for j in idx:
        if j + 17 > len(buf): continue
        ts = struct.unpack_from('<Q', buf, j + 5)[0]
        typ = buf[j + 14]
        dl = struct.unpack_from('>H', buf, j + 15)[0]
        payload = buf[j + 17:j + 17 + dl]
        tsec = normalize_ts_ms(ts) / 1000.0
        packet_types[typ] = packet_types.get(typ, 0) + 1
        if typ == 0 and len(payload) > 0:
            vals = np.empty(len(payload) * 4, dtype=np.uint8)
            b = np.frombuffer(payload, dtype=np.uint8)
            vals[0::4] = (b >> 6) & 3
            vals[1::4] = (b >> 4) & 3
            vals[2::4] = (b >> 2) & 3
            vals[3::4] = b & 3
            # Packet timestamp is the END of the 10-minute window (600 samples).
            start = tsec - len(vals)
            motion_packet_starts.append(start)
            for k, v in enumerate(vals):
                motion_sec[int(math.floor(start + k))] = int(v)
        elif typ == 1:
            # Packet timestamp = first beat; one byte = 10 ms units.
            cur = tsec
            for byte in payload:
                ms = int(byte) * 10
                if ms == 0:
                    continue
                cur += ms / 1000.0
                rr_events.append((cur, ms))

    bed_sec = int(bed)
    wake_sec = int(wake)
    window_min = int(round((wake_sec - bed_sec) / 60.0))
    # Build dense 1 Hz series over [bed, wake) with -1 = missing.
    secs = np.arange(bed_sec, wake_sec, dtype=np.int64)
    motion = np.full(len(secs), -1, dtype=np.int8)
    for k, s in enumerate(secs):
        v = motion_sec.get(int(s))
        if v is not None:
            motion[k] = v
    # HR samples: timestamp -> bpm
    hr_ts = hr_first + np.arange(hr_count, dtype=np.int64) * int(hr_unit)
    hr_vals = hrs.astype(np.float32)
    # RR-derived HR per second (archived only)
    return {
        'path': str(path), 'size': len(data), 'is_awake_flag': is_awake,
        'bed_sec': bed_sec, 'wake_sec': wake_sec, 'window_min': window_min,
        'motion': motion, 'motion_sec_start': bed_sec,
        'motion_bed_local': datetime.datetime.fromtimestamp(bed_sec),
        'wake_local': datetime.datetime.fromtimestamp(wake_sec),
        'hr_ts': hr_ts, 'hr_vals': hr_vals,
        'hr_unit_sec': int(hr_unit), 'hr_count': int(hr_count),
        'rr_events': rr_events,
        'packet_types': packet_types,
        'motion_packets': len(motion_packet_starts),
        'motion_packet_bounds': (min(motion_packet_starts), max(motion_packet_starts)) if motion_packet_starts else None,
        'motion_raw_unique': sorted(int(x) for x in np.unique(motion)),
    }
