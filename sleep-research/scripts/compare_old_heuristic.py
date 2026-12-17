"""Head-to-head: legacy hand-written SleepStageEstimator heuristic vs trained model.

Ports the exact legacy Kotlin algorithm (1-minute epochs, motion burst counts, HR
median smoothing, ultradian priors, hard-coded Viterbi transitions) and evaluates it
on the same BIDSleep/Walch 60-s labels as the learned model. RR-derived features are
unavailable in BIDSleep/Walch, so the heuristic's RR fallback (rmRatio=1) is used.
"""
import os, sys, json
from pathlib import Path
import numpy as np

sys.path.insert(0, os.path.dirname(__file__))
from features import quantize_enmo, pair_labels_30_to_60
import metrics as M

ROOT = Path(__file__).resolve().parents[1]


def legacy_estimate(bucket, hr_t, hr_v, N):
    n = N
    b = np.asarray(bucket[:n * 60], dtype=np.int16)
    m = np.zeros(n, dtype=np.int32)
    for i in range(n):
        seg = b[i * 60:(i + 1) * 60]
        m[i] = int(np.sum((seg >= 1) & (seg >= 0)))  # count non-still valid seconds
    # watch HR per minute (mean rounded); -1 missing
    hr_watch = np.full(n, -1, dtype=np.float32)
    ht = np.asarray(hr_t, dtype=np.float64); hv = np.asarray(hr_v, dtype=np.float64)
    for i in range(n):
        a = i * 60.0; e = a + 60.0
        sel = (ht >= a) & (ht < e) & np.isfinite(hv) & (hv > 20) & (hv < 250)
        if sel.any():
            hr_watch[i] = int(np.floor(hv[sel].mean() + 0.5))
    # no RR features on public datasets -> fallback exactly as Kotlin does when rr is NaN
    rr_hr = np.full(n, np.nan, dtype=np.float64)
    hr = np.where(hr_watch > 0, hr_watch.astype(np.float64), rr_hr)
    known = np.flatnonzero(~np.isnan(hr))
    if len(known) == 0:
        hr[:] = 62.0
    else:
        for i in range(n):
            if np.isnan(hr[i]):
                dist = np.abs(known - i)
                j = known[np.argmin(dist)]
                hr[i] = hr[j]
    # centered 9-minute median smoothing
    hr_s = np.zeros(n, dtype=np.float64)
    for i in range(n):
        lo = max(0, i - 4); hi = min(n - 1, i + 4)
        hr_s[i] = np.median(hr[lo:hi + 1])
    vals = hr[m < 8]
    base_hr = float(np.median(vals)) if len(vals) else float(np.median(hr))
    raw_awake = np.zeros(n, dtype=bool)
    for i in range(n):
        mv = int(m[i])
        if i < 15:
            if mv >= 6: raw_awake[i] = True
            continue
        hr_here = hr[i]
        hr_near = max([hr[i]] + [hr[k] for k in range(max(0, i - 1), min(n - 1, i + 1) + 1)])
        if mv >= 14:
            raw_awake[i] = True
        elif mv >= 9 and (hr_here >= base_hr + 4.0 or hr_near >= base_hr + 6.0):
            raw_awake[i] = True
        elif mv >= 8 and hr_s[i] >= base_hr + 4.0:
            raw_awake[i] = True
    scores = np.zeros((n, 4), dtype=np.float64)  # states [Deep, Light, REM, Awake]
    for i in range(n):
        if raw_awake[i]:
            scores[i] = [-1.5, -0.5, -1.0, 4.0]
            continue
        pos = i % 90; cycle = i // 90
        deep_decay = 1.0 if cycle == 0 else 0.62 if cycle == 1 else 0.05 if cycle == 2 else 0.0
        deep_prior = max(0.0, 1.0 - abs(pos - 36) / 28.0) * deep_decay
        rem_prior = 0.0
        if i >= 50:
            rem_decay = 0.75 if cycle == 0 else 0.55 if cycle == 1 else 1.0
            rem_prior = max(0.0, 1.0 - abs(pos - 71) / 24.0) * rem_decay
        hr_rel = hr_s[i] - base_hr
        local = hr[max(0, i - 3):min(n - 1, i + 3) + 1]
        hr_std = float(np.sqrt(np.mean((local - local.mean()) ** 2))) if len(local) > 1 else 0.0
        rm_ratio = 1.0
        quiet = max(m[max(0, i - 1)], m[i], m[min(n - 1, i + 1)]) <= 2
        small_move = 1 <= m[i] <= 9
        moving = m[i] >= 5
        deep_data = min(0.35, max(-0.25, -0.10 * hr_rel)) + (0.15 if hr_std <= 1.3 else 0.0) \
            + (0.25 if quiet else 0.0) + (0.10 if rm_ratio >= 1.0 else 0.0)
        rem_data = min(0.7, max(0.0, 0.15 * max(0.0, hr_rel))) \
            + min(0.25, max(0.0, 0.25 * (rm_ratio - 1.0))) \
            + (0.15 if quiet else 0.0) + (0.12 if hr_std >= 1.6 else 0.0)
        if moving:
            deep_data -= 0.7; rem_data -= 0.7
        scores[i, 0] = 1.35 * deep_prior + deep_data
        scores[i, 1] = 0.80 + (0.7 if small_move else 0.0) + (0.5 if moving else 0.0)
        scores[i, 2] = 1.05 * rem_prior + rem_data
        scores[i, 3] = -2.5
    # fixed Viterbi transitions exactly as Kotlin (states Deep, Light, REM, Awake)
    NEG = -1e9
    trans = np.zeros((4, 4), dtype=np.float64)
    codes = [2, 3, 4, 5]  # Deep, Light, REM, Awake
    for a in range(4):
        for c in range(4):
            if a == c: trans[a, c] = 0.0
            elif {codes[a], codes[c]} == {2, 4}: trans[a, c] = NEG
            elif codes[a] == 5 or codes[c] == 5:
                trans[a, c] = -1.6 if (codes[a] == 3 or codes[c] == 3) else -2.0
            else: trans[a, c] = -1.3
    dp = np.zeros((n, 4), dtype=np.float64); back = np.zeros((n, 4), dtype=np.int16)
    dp[0] = scores[0]
    for i in range(1, n):
        sc = dp[i - 1][:, None] + trans
        bi = sc.argmax(axis=0)
        dp[i] = sc[bi, np.arange(4)] + scores[i]
        back[i] = bi
    path = np.zeros(n, dtype=np.int64)
    cur = int(dp[-1].argmax())
    for i in range(n - 1, -1, -1):
        path[i] = cur
        cur = int(back[i, cur])
    # map [Deep,Light,REM,Awake] -> our class order [Wake=0, Light=1, Deep=2, REM=3]
    map_to_cls = np.array([2, 1, 3, 0], dtype=np.int8)
    return map_to_cls[path]


def evaluate_host(dataset, scheme, meta_path, cache_subdir):
    metas = json.load(open(meta_path))
    ys, ps, subs = [], [], []
    if dataset == 'bidsleep':
        from dataset import _night_rng
        for mi, meta in enumerate(metas):
            subj, night = meta['subject'], meta['night']
            z = np.load(ROOT / 'cache' / cache_subdir / f'{subj}_{night}.npz')
            N = int(meta['n_epochs30']) // 2
            rng = _night_rng(0, subj, night, 0) if False else None
            bucket = quantize_enmo(z['motion_enmo'], scheme)
            pred = legacy_estimate(bucket, z['hr_t'], z['hr_v'], N)
            y = pair_labels_30_to_60(z['label30_class'])
            ok = (y >= 0) & np.arange(N) >= 0
            ys.append(y); ps.append(pred); subs.extend([subj] * N)
            if (mi + 1) % 50 == 0:
                print(f'  {dataset}/{scheme} {mi+1}/{len(metas)}', flush=True)
    else:
        for meta in metas:
            subj = meta['subject']
            z = np.load(ROOT / 'cache' / cache_subdir / f'{subj}.npz')
            N = int(meta['n_epochs30']) // 2
            bucket = quantize_enmo(z['motion_enmo'], scheme)
            pred = legacy_estimate(bucket, z['hr_t'], z['hr_v'], N)
            y = pair_labels_30_to_60(z['label30_class'])
            ys.append(y); ps.append(pred); subs.extend([subj] * N)
    y = np.concatenate(ys); pred = np.concatenate(ps); subj = np.array(subs, dtype=object)
    ok = y >= 0
    met = M.basic_metrics(y[ok], pred[ok])
    ci = M.bootstrap_ci(y[ok], pred[ok], subj[ok], n_boot=500, seed=42)
    dur = {k: v for k, v in M.duration_metrics(y[ok], pred[ok], np.arange(ok.sum())).items() if isinstance(v, dict)}
    return {'metrics': met, 'ci': ci, 'duration': dur}


if __name__ == '__main__':
    out = {'note': 'Legacy hand-written SleepStageEstimator (1-min epochs, hard-coded priors/transitions). '
                  'RR unavailable on BIDSleep/Walch; uses heuristic fallback rmRatio=1. '
                  'Public data buckets mapped with the listed scheme to emulate motion-count scale.'}
    for scheme in ['fixed_enmo', 'redmi_quantile']:
        print('=== BIDSleep old heuristic scheme', scheme, flush=True)
        out[f'bidsleep_{scheme}'] = evaluate_host('bidsleep', scheme, ROOT / 'reports' / 'bidsleep_cache_meta.json', 'bidsleep')
        m = out[f'bidsleep_{scheme}']['metrics']
        print(scheme, 'BIDSleep acc/kappa/mf1', round(m['accuracy'], 4), round(m['kappa'], 4), round(m['macro_f1'], 4),
              'wakeSens', round(m['wake_sensitivity'], 4), flush=True)
        print('=== Walch old heuristic scheme', scheme, flush=True)
        out[f'walch_{scheme}'] = evaluate_host('walch', scheme, ROOT / 'reports' / 'walch_cache_meta.json', 'walch')
        m = out[f'walch_{scheme}']['metrics']
        print(scheme, 'Walch acc/kappa/mf1', round(m['accuracy'], 4), round(m['kappa'], 4), round(m['macro_f1'], 4),
              'wakeSens', round(m['wake_sensitivity'], 4), flush=True)
    json.dump(out, open(ROOT / 'reports' / 'old_heuristic_eval.json', 'w'), indent=2)
    print('wrote', ROOT / 'reports' / 'old_heuristic_eval.json')
