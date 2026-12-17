"""Common 60-second-epoch feature schema for BIDSleep, Walch and Redmi Watch 2 Lite.

Signals used in v1: canonical 1 Hz motion bucket sequence (0 still, 1 low, 2 medium,
3 high; -1 missing) + sparse timestamped heart rate (bpm) + label-independent time
context + missing-data indicators.  No RR/HRV, PPG, SpO2 or breathing features.

All features are computed identically for every dataset.  Centered multi-scale windows
(1, 2, 5, 15, 30 and 60 minutes) are used; the model sees neighboring epochs like a
sequence classifier, which is valid because watch sleep files are processed after the
night is complete.
"""
import numpy as np

SCALES = [1, 2, 5, 15, 30, 60]
WINDOW_NAMES = {w: f'{w}m' for w in SCALES}

# Quantization schemes for Apple Watch 1 Hz ENMO -> canonical 4 levels.
# Quantile levels are applied per night (label-free), optionally jittered per night
# during training.  Bucket 0 = still, 1 = low, 2 = medium, 3 = high motion.
QUANTILE_SCHEMES = {
    'redmi_quantile': (0.975, 0.983, 0.999),
    'balanced_quantile': (0.50, 0.80, 0.95),
    'mid_quantile': (0.75, 0.90, 0.97),
}
FIXED_SCHEMES = {
    'fixed_enmo': np.array([0.02, 0.06, 0.15], dtype=np.float64),
}

FEATURE_NAMES = None


def quantize_enmo(enmo, scheme='redmi_quantile', jitter=0.0, rng=None):
    """Convert 1 Hz ENMO (NaN = missing) to canonical int8 buckets -1..3.

    Per-night quantile thresholds match bucket frequencies to watch-like sparse
    motion.  jitter (e.g. 0.2 for +-20%) multiplies each threshold independently.
    """
    enmo = np.asarray(enmo, dtype=np.float64)
    valid = ~np.isnan(enmo)
    out = np.full(len(enmo), -1, dtype=np.int8)
    if not valid.any():
        return out
    vals = enmo[valid]
    if scheme in QUANTILE_SCHEMES:
        q = QUANTILE_SCHEMES[scheme]
        thr = np.quantile(vals, q).astype(np.float64)
    elif scheme in FIXED_SCHEMES:
        thr = FIXED_SCHEMES[scheme].copy()
    else:
        raise ValueError(f'unknown scheme {scheme}')
    thr = np.maximum.accumulate(thr)  # ensure monotonic
    if jitter and rng is not None:
        thr = thr * (1.0 + rng.uniform(-jitter, jitter, size=3))
    # Handle quantile ties (e.g. many exact zeros): values <= threshold stay in the
    # lower bucket, so still/zero values are never promoted to motion by a tied cutoff.
    b = np.searchsorted(thr, vals, side='left').astype(np.int8)
    out[valid] = b
    return out


def pair_labels_30_to_60(label30):
    """Aggregate 30 s labels to 60 s epochs.

    label30: mapped classes 0 Wake, 1 Light, 2 Deep, 3 REM, -1 unknown.
    A 60 s epoch is excluded (-1) if either half is unknown/unscored; on disagreement
    the first half's label is kept (documented tie-break).
    """
    n60 = len(label30) // 2
    out = np.full(n60, -1, dtype=np.int8)
    a = label30[0:2 * n60:2]
    b = label30[1:2 * n60:2]
    ok = (a >= 0) & (b >= 0)
    same = a == b
    out[ok & same] = a[ok & same]
    out[ok & ~same] = a[ok & ~same]
    return out


def _window_sum(arr, w):
    n = len(arr)
    pref = np.concatenate([[0.0], np.cumsum(arr, dtype=np.float64)])
    s0 = np.arange(n) - w // 2
    start = np.clip(s0, 0, n)
    end = np.clip(s0 + w, 0, n)
    return pref[end] - pref[start], start, end


def motion_features(bucket, N):
    """Return dict name -> array length N for all motion features (all scales)."""
    n_sec = N * 60
    b = np.zeros(n_sec, dtype=np.float64)
    valid = np.zeros(n_sec, dtype=bool)
    m = min(len(bucket), n_sec)
    bb = np.asarray(bucket[:m], dtype=np.int16)
    valid[:m] = bb >= 0
    b[:m] = np.where(valid[:m], bb, 0.0)
    B = b.reshape(N, 60)
    V = valid.reshape(N, 60)
    Vf = V.astype(np.float64)
    # per-second indicators
    b2 = b * b
    active = (b >= 1) & valid
    c1 = ((b == 1) & valid).astype(np.float64)
    c2 = ((b == 2) & valid).astype(np.float64)
    c3 = ((b == 3) & valid).astype(np.float64)
    # active burst starts / bucket transitions / abs diff across globally adjacent seconds
    prev_valid = np.r_[False, valid[:-1]]
    prev_b = np.r_[0.0, b[:-1]]
    prev_active = np.r_[False, active[:-1]]
    start_active = (active & ~(prev_valid & prev_active)).astype(np.float64)
    trans = (valid & prev_valid & (b != prev_b)).astype(np.float64)
    adiff = np.where(valid & prev_valid, np.abs(b - prev_b), 0.0)
    # longest still run inside each 60 s epoch (reset at epoch boundaries)
    still = (B == 0)
    run = np.zeros(N, dtype=np.int32)
    still_epoch = np.zeros(N, dtype=np.int32)
    for j in range(60):
        run = np.where(still[:, j], run + 1, 0)
        still_epoch = np.maximum(still_epoch, run)
    # per-epoch additive arrays
    ep = {
        'valid': Vf.sum(axis=1),
        'b': B.sum(axis=1),
        'b2': (B * B).sum(axis=1),
        'nz': active.reshape(N, 60).sum(axis=1).astype(np.float64),
        'c1': c1.reshape(N, 60).sum(axis=1),
        'c2': c2.reshape(N, 60).sum(axis=1),
        'c3': c3.reshape(N, 60).sum(axis=1),
        'starts': start_active.reshape(N, 60).sum(axis=1),
        'trans': trans.reshape(N, 60).sum(axis=1),
        'adiff': adiff.reshape(N, 60).sum(axis=1),
    }
    feats = {}
    for w in SCALES:
        wn = WINDOW_NAMES[w]
        total_sec = np.empty(N, dtype=np.float64)
        sums = {}
        for k, arr in ep.items():
            s, start, end = _window_sum(arr, w)
            sums[k] = s
            if k == 'valid':
                total_sec = (end - start) * 60.0
        vsec = sums['valid']
        has = vsec > 0
        mean = np.full(N, np.nan)
        mean[has] = sums['b'][has] / vsec[has]
        meansq = np.full(N, np.nan)
        meansq[has] = sums['b2'][has] / vsec[has]
        std = np.sqrt(np.maximum(0.0, meansq - mean * mean))
        valid_frac = np.where(total_sec > 0, vsec / total_sec, np.nan)
        nz = np.where(has, sums['nz'] / np.maximum(vsec, 1.0), np.nan)
        f1 = np.where(has, sums['c1'] / np.maximum(vsec, 1.0), np.nan)
        f2 = np.where(has, sums['c2'] / np.maximum(vsec, 1.0), np.nan)
        f3 = np.where(has, sums['c3'] / np.maximum(vsec, 1.0), np.nan)
        valid_min = np.maximum(vsec / 60.0, 1e-9)
        burst_pm = np.where(has, sums['starts'] / valid_min, np.nan)
        trans_pm = np.where(has, sums['trans'] / valid_min, np.nan)
        adiff_mean = np.divide(sums['adiff'], vsec, out=np.full(N, np.nan), where=has)
        # longest still run per epoch, rolling max over window epochs (approx; run is
        # not merged across epoch boundaries)
        still_max = np.empty(N, dtype=np.float64)
        # vectorized sliding max via prefix? use loop over N with small window; N ~ 500
        for e in range(N):
            s0 = max(0, e - w // 2)
            e0 = min(N, e - w // 2 + w)
            still_max[e] = still_epoch[s0:e0].max() if e0 > s0 else np.nan
        # entropy
        p = np.stack([np.where(has, 1.0 - nz, np.nan), f1, f2, f3], axis=1)
        p = np.clip(p, 1e-12, 1.0)
        ent = -np.nansum(p * np.log(p), axis=1)
        ent[~has] = np.nan
        pre = f'mot_{wn}_'
        feats[pre + 'valid'] = valid_frac
        feats[pre + 'mean'] = mean
        feats[pre + 'std'] = std
        feats[pre + 'nz'] = nz
        feats[pre + 'b1'] = f1
        feats[pre + 'b2'] = f2
        feats[pre + 'b3'] = f3
        feats[pre + 'burstpm'] = burst_pm
        feats[pre + 'transpm'] = trans_pm
        feats[pre + 'adiff'] = adiff_mean
        feats[pre + 'stillsec'] = still_max
        feats[pre + 'ent'] = ent
    return feats


def _hr_window_stats(t, v):
    n = len(t)
    if n == 0:
        return np.nan, np.nan, np.nan, np.nan, np.nan, 0
    mean = v.mean()
    std = v.std() if n > 1 else 0.0
    mn = v.min(); mx = v.max()
    if n >= 2:
        tm = t.mean()
        dt = t - tm
        den = np.dot(dt, dt)
        slope = (np.dot(dt, v - mean) / den * 60.0) if den > 0 else np.nan
    else:
        slope = np.nan
    return mean, std, mn, mx, slope, n


def hr_features(hr_t, hr_v, N):
    hr_t = np.asarray(hr_t, dtype=np.float64)
    hr_v = np.asarray(hr_v, dtype=np.float64)
    n_sec = N * 60
    ok = (hr_t >= 0) & (hr_t < n_sec) & np.isfinite(hr_v) & (hr_v > 20) & (hr_v < 250)
    hr_t = hr_t[ok]; hr_v = hr_v[ok]
    order = np.argsort(hr_t)
    hr_t = hr_t[order]; hr_v = hr_v[order]
    night_med = float(np.median(hr_v)) if len(hr_v) else np.nan
    night_mad = float(np.median(np.abs(hr_v - night_med))) if len(hr_v) else np.nan
    feats = {}
    # per-epoch stats
    ep_mean = np.full(N, np.nan); ep_std = np.full(N, np.nan)
    ep_min = np.full(N, np.nan); ep_max = np.full(N, np.nan)
    ep_slope = np.full(N, np.nan); ep_n = np.zeros(N, dtype=np.float64)
    ep_gap = np.full(N, np.nan)
    for e in range(N):
        a = e * 60.0; b = a + 60.0
        s = np.searchsorted(hr_t, a, side='left'); en = np.searchsorted(hr_t, b, side='left')
        mean, std, mn, mx, slope, n = _hr_window_stats(hr_t[s:en], hr_v[s:en])
        ep_mean[e] = mean; ep_std[e] = std; ep_min[e] = mn; ep_max[e] = mx
        ep_slope[e] = slope; ep_n[e] = n
        if len(hr_t):
            center = a + 30.0
            pos = np.searchsorted(hr_t, center, side='left')
            d1 = abs(hr_t[pos] - center) if pos < len(hr_t) else 1e9
            d2 = abs(hr_t[pos - 1] - center) if pos > 0 else 1e9
            ep_gap[e] = min(d1, d2)
        else:
            ep_gap[e] = np.nan
    feats['hr_epoch_missing'] = (ep_n == 0).astype(float)
    feats['hr_epoch_gap_sec'] = np.minimum(ep_gap, 3600.0)
    feats['hr_night_median'] = np.full(N, night_med)
    feats['hr_night_mad'] = np.full(N, night_mad)
    feats['hr_epoch_dev_scaled'] = (ep_mean - night_med) / max(night_mad * 1.4826, 2.0) if np.isfinite(night_med) else np.full(N, np.nan)
    for w in SCALES:
        wn = WINDOW_NAMES[w]
        pre = f'hr_{wn}_'
        n_arr = np.zeros(N); mean = np.full(N, np.nan); std = np.full(N, np.nan)
        mn = np.full(N, np.nan); mx = np.full(N, np.nan); slope = np.full(N, np.nan)
        dev = np.full(N, np.nan)
        for e in range(N):
            s0 = e - w // 2
            a = max(0, s0) * 60.0
            b = min(N, s0 + w) * 60.0
            if s0 < 0:
                b = min(N, s0 + w) * 60.0
            s = np.searchsorted(hr_t, a, side='left'); en = np.searchsorted(hr_t, b, side='left')
            m, sd, lo, hi, sl, n = _hr_window_stats(hr_t[s:en], hr_v[s:en])
            n_arr[e] = n; mean[e] = m; std[e] = sd; mn[e] = lo; mx[e] = hi; slope[e] = sl
            if np.isfinite(m) and np.isfinite(night_med):
                dev[e] = m - night_med
        feats[pre + 'n'] = n_arr
        feats[pre + 'mean'] = mean
        feats[pre + 'std'] = std
        feats[pre + 'min'] = mn
        feats[pre + 'max'] = mx
        feats[pre + 'slope'] = slope
        feats[pre + 'devnight'] = dev
    # explicit short-vs-long HR deltas
    feats['hr_delta_1m_5m'] = feats['hr_1m_mean'] - feats['hr_5m_mean']
    feats['hr_delta_5m_30m'] = feats['hr_5m_mean'] - feats['hr_30m_mean']
    return feats


def context_features(N):
    e = np.arange(N, dtype=np.float64)
    frac = (e + 0.5) / max(N, 1)
    return {
        'ctx_epoch': e,
        'ctx_min_since_start': e,
        'ctx_frac_elapsed': frac,
        'ctx_night_minutes': np.full(N, float(N)),
        'ctx_phase_sin': np.sin(2 * np.pi * frac),
        'ctx_phase_cos': np.cos(2 * np.pi * frac),
    }


def build_features(bucket, hr_t, hr_v, N):
    """Return (X float32 [N, F], feature_names list). NaN marks missing values."""
    mf = motion_features(bucket, N)
    hf = hr_features(hr_t, hr_v, N)
    cf = context_features(N)
    allf = {}
    allf.update(mf); allf.update(hf); allf.update(cf)
    names = list(allf.keys())
    X = np.stack([np.asarray(allf[k], dtype=np.float32) for k in names], axis=1)
    return X, names
