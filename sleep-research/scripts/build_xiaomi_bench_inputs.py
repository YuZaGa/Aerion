"""Build watch-format synthetic payloads for benchmarking the local Xiaomi test engine
on BIDSleep/Walch nights (local research-only).

For each night, 1 Hz canonical motion buckets (from the chosen Apple ENMO quantization
scheme, inverse-mapped to the audited watch raw 2-bit levels) and sparse HR samples are
converted to a valid watch packet payload (type 101 + type 0 motion blocks + type 1
synthetic RR stream from interpolated HR on the watch 40 ms grid + type 2/3 sleep/wake
markers).  The pipeline is validated on the real Dec 15 Redmi file: replacing only
type 0 packets reproduces the native engine summary exactly.
"""
import os, sys, json, time, argparse
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from features import quantize_enmo
from xiaomi_format import synth_payload

ROOT = Path(__file__).resolve().parents[1]
OUTBASE = ROOT / 'xiaomi_bench' / 'inputs'


def build_dataset(dataset, scheme):
    out = OUTBASE / scheme / dataset
    out.mkdir(parents=True, exist_ok=True)
    meta = []
    if dataset == 'bidsleep':
        metas = json.load(open(ROOT / 'reports' / 'bidsleep_cache_meta.json'))
        t0 = time.time()
        for i, m in enumerate(metas):
            subj, night = m['subject'], m['night']
            z = np.load(ROOT / 'cache' / 'bidsleep' / f'{subj}_{night}.npz')
            N = int(m['n_epochs30']) // 2
            n_sec = N * 60
            enmo = z['motion_enmo']
            bucket_full = quantize_enmo(enmo, scheme)
            bucket = bucket_full[:n_sec]
            bed_sec = int(round(float(z['rec_start_unix'])))
            wake_sec = bed_sec + n_sec
            ht = np.asarray(z['hr_t'], dtype=np.float64)
            hv = np.asarray(z['hr_v'], dtype=np.float64)
            ok = (ht >= 0) & (ht < n_sec) & np.isfinite(hv) & (hv > 20) & (hv < 250)
            ht = ht[ok]; hv = hv[ok]
            data = synth_payload(bed_sec, wake_sec, bucket, ht, hv, type0_ts_mode='end')
            fname = f'{subj}_{night}.bin'
            (out / fname).write_bytes(data)
            meta.append({
                'file': fname, 'dataset': 'bidsleep', 'subject': subj, 'night': night,
                'bed_sec': bed_sec, 'wake_sec': wake_sec, 'N60': N, 'n_sec': n_sec,
                'hr_samples': int(len(ht)), 'bucket_counts': {str(k): int((bucket == k).sum()) for k in range(4)},
                'payload_bytes': len(data), 'scheme': scheme,
            })
            if (i + 1) % 25 == 0:
                print(f'  {dataset}/{scheme} {i+1}/{len(metas)} {time.time()-t0:.1f}s', flush=True)
    elif dataset == 'walch':
        metas = json.load(open(ROOT / 'reports' / 'walch_cache_meta.json'))
        t0 = time.time()
        bed_sec = 1700000000  # arbitrary fixed date (engine verified shift/date invariant)
        for i, m in enumerate(metas):
            subj = m['subject']
            z = np.load(ROOT / 'cache' / 'walch' / f'{subj}.npz')
            N = int(m['n_epochs30']) // 2
            n_sec = N * 60
            bucket_full = quantize_enmo(z['motion_enmo'], scheme)
            bucket = bucket_full[:n_sec]
            wake_sec = bed_sec + n_sec
            ht = np.asarray(z['hr_t'], dtype=np.float64)
            hv = np.asarray(z['hr_v'], dtype=np.float64)
            ok = (ht >= 0) & (ht < n_sec) & np.isfinite(hv) & (hv > 20) & (hv < 250)
            ht = ht[ok]; hv = hv[ok]
            data = synth_payload(bed_sec, wake_sec, bucket, ht, hv, type0_ts_mode='end')
            fname = f'{subj}.bin'
            (out / fname).write_bytes(data)
            meta.append({
                'file': fname, 'dataset': 'walch', 'subject': subj, 'night': '1',
                'bed_sec': bed_sec, 'wake_sec': wake_sec, 'N60': N, 'n_sec': n_sec,
                'hr_samples': int(len(ht)), 'bucket_counts': {str(k): int((bucket == k).sum()) for k in range(4)},
                'payload_bytes': len(data), 'scheme': scheme,
            })
        print(f'  {dataset}/{scheme} built {len(meta)} in {time.time()-t0:.1f}s', flush=True)
    else:
        raise ValueError(dataset)
    json.dump(meta, open(ROOT / 'reports' / f'xiaomi_bench_inputs_{dataset}_{scheme}.json', 'w'), indent=2)
    return meta


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--datasets', default='bidsleep,walch')
    ap.add_argument('--schemes', default='redmi_quantile,fixed_enmo')
    args = ap.parse_args()
    for scheme in args.schemes.split(','):
        for ds in args.datasets.split(','):
            build_dataset(ds, scheme)
    print('done')
