"""Evaluate local Xiaomi test-engine benchmark outputs on BIDSleep/Walch labels."""
import os, sys, json, glob, time
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
import metrics as M
from features import pair_labels_30_to_60

ROOT = Path(__file__).resolve().parents[1]
BENCH = ROOT / 'xiaomi_bench'
STATE_TO_CLASS = {5: 0, 3: 1, 2: 2, 4: 3}  # Xiaomi state -> our class order Wake,Light,Deep,REM


def load_results(result_dir):
    out = {}
    for p in sorted(Path(result_dir).glob('*.jsonl')):
        for line in open(p, encoding='utf-8', errors='replace'):
            line = line.strip()
            if not line or line.startswith('{"DONE'): continue
            try:
                d = json.loads(line)
            except Exception:
                continue
            out[d['file']] = d
    return out


def report_to_epoch_pred(report, bed_sec, wake_sec, N):
    """Map Xiaomi stage segments to 60-s epoch majority state; returns class array -1..3."""
    n_sec = N * 60
    sec_state = np.full(n_sec, -1, dtype=np.int8)
    for seg in report.get('stages', []):
        st = STATE_TO_CLASS.get(int(seg.get('state', -1)), -1)
        if st < 0: continue
        a = max(bed_sec, int(seg['startTime'])) - bed_sec
        b = min(wake_sec, int(seg['endTime'])) - bed_sec
        if b > a:
            sec_state[a:min(n_sec, b)] = st
    pred = np.full(N, -1, dtype=np.int8)
    S = sec_state.reshape(N, 60)
    for e in range(N):
        row = S[e]
        good = row[row >= 0]
        if len(good) >= 30:  # majority coverage; else leave unknown
            vals, cnts = np.unique(good, return_counts=True)
            pred[e] = vals[np.argmax(cnts)]
    return pred


def eval_one(dataset, scheme):
    meta = json.load(open(ROOT / 'reports' / f'xiaomi_bench_inputs_{dataset}_{scheme}.json'))
    resdir = BENCH / 'results' / dataset / scheme
    results = load_results(resdir)
    ys, ps, subs, nights, epids, files_seen = [], [], [], [], [], {}
    missing_files, errors, coverage_rows = [], [], []
    for m in meta:
        fname = m['file']
        d = results.get(fname)
        if d is None:
            missing_files.append(fname); continue
        if d.get('error') or not d.get('reports'):
            errors.append({'file': fname, 'error': d.get('error'), 'errorCode': d.get('errorCode')}); continue
        rep = d['reports'][0]
        N = int(m['N60'])
        bed = int(rep.get('sleepIntoTs', m['bed_sec'])); wake = int(rep.get('sleepOutofTs', m['wake_sec']))
        if abs(bed - m['bed_sec']) > 1 or abs(wake - m['wake_sec']) > 1:
            errors.append({'file': fname, 'error': f'time mismatch bed/wake {bed},{wake} vs {m["bed_sec"]},{m["wake_sec"]}'})
            continue
        pred = report_to_epoch_pred(rep, m['bed_sec'], m['wake_sec'], N)
        if dataset == 'bidsleep':
            z = np.load(ROOT / 'cache' / 'bidsleep' / f"{m['subject']}_{m['night']}.npz")
            subj = m['subject']; night = f"{m['subject']}_{m['night']}"
        else:
            z = np.load(ROOT / 'cache' / 'walch' / f"{m['subject']}.npz")
            subj = m['subject']; night = m['subject']
        y = pair_labels_30_to_60(z['label30_class'])[:N]
        # pad/truncate pred to N (should match)
        if len(pred) < N: pred = np.r_[pred, np.full(N - len(pred), -1, dtype=np.int8)]
        pred = pred[:N]
        coverage_rows.append((int((y >= 0).sum()), int(((y >= 0) & (pred >= 0)).sum())))
        ys.append(y); ps.append(pred); subs.extend([subj] * N); nights.extend([night] * N); epids.append(np.arange(N, dtype=np.int16))
    y = np.concatenate(ys); pred = np.concatenate(ps); subj = np.array(subs, dtype=object); night = np.array(nights, dtype=object); ep = np.concatenate(epids)
    ok = (y >= 0) & (pred >= 0)
    met = M.basic_metrics(y[ok], pred[ok])
    ci = M.bootstrap_ci(y[ok], pred[ok], subj[ok], n_boot=1000, seed=42)
    dur = M.duration_metrics(y[ok], pred[ok], night[ok])
    dur_ci = M.bootstrap_duration_ci(y[ok], pred[ok], night[ok], subj[ok], n_boot=1000, seed=43)
    per_subj = M.per_subject_metrics(y[ok], pred[ok], subj[ok])
    np.savez_compressed(ROOT / 'cache' / 'predictions' / f'xiaomi_{dataset}_{scheme}.npz',
                        y=y.astype(np.int8), pred=pred.astype(np.int8),
                        subject=subj.astype(str), night=night.astype(str), epoch_idx=ep.astype(np.int16))
    return {
        'dataset': dataset, 'scheme': scheme, 'n_files_meta': len(meta),
        'n_files_results': len(results), 'missing_files': missing_files, 'errors': errors,
        'n_epochs_labeled': int((y >= 0).sum()), 'n_epochs_evaluated': int(ok.sum()),
        'coverage': {'labeled': int(sum(a for a, b in coverage_rows)), 'both': int(sum(b for a, b in coverage_rows))},
        'metrics': met, 'ci': ci,
        'duration': {k: v for k, v in dur.items() if k != 'per_night'},
        'duration_ci': dur_ci,
        'per_subject': per_subj,
    }


if __name__ == '__main__':
    out = {'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
           'note': 'Local benchmark only. Xiaomi-derived engine run on synthetic watch-format payloads built from BIDSleep/Walch motion+HR. '
                   'Apple data lack beat-to-beat RR, so type-1 RR stream was synthesized from interpolated HR on watch 40ms grid. '
                   'Two motion bucket mappings (redmi_quantile / fixed_enmo) are reported; no Xiaomi weights/data are published.'}
    for scheme in ['redmi_quantile', 'fixed_enmo']:
        for dataset in ['bidsleep', 'walch']:
            print('===', dataset, scheme, flush=True)
            r = eval_one(dataset, scheme)
            out[f'{dataset}_{scheme}'] = r
            m = r['metrics']; print(dataset, scheme, 'files', r['n_files_results'], '/', r['n_files_meta'],
                                  'err', len(r['errors']), 'missing', len(r['missing_files']),
                                  'evaluated', r['n_epochs_evaluated'], '/', r['n_epochs_labeled'],
                                  'acc', round(m['accuracy'], 4), 'kappa', round(m['kappa'], 4),
                                  'macroF1', round(m['macro_f1'], 4), 'wakeSens', round(m['wake_sensitivity'], 4), flush=True)
            json.dump(out, open(ROOT / 'reports' / 'xiaomi_benchmark_results.json', 'w'), indent=2)
    print('wrote', ROOT / 'reports' / 'xiaomi_benchmark_results.json')
